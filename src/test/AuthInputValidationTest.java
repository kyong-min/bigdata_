package test;

import server.AuthServiceImpl;
import util.LockoutManager;

import java.rmi.RemoteException;

/**
 * Input validation and new-feature unit tests (no JUnit, no DB required).
 * Run: Run As → Java Application (Eclipse) or  java test.AuthInputValidationTest
 */
public class AuthInputValidationTest {

    private static int passed = 0;
    private static int failed = 0;

    @FunctionalInterface
    interface Check { boolean run() throws Exception; }

    public static void main(String[] args) throws RemoteException, InterruptedException {
        AuthServiceImpl service = new AuthServiceImpl();

        // ── 1. 직원 ID 검증 ───────────────────────────────────────────
        section("Employee ID validation");
        byte[] valid = jpegBytes();

        test("null ID → false",             () -> !service.authenticateFace(null, valid));
        test("empty ID → false",            () -> !service.authenticateFace("", valid));
        test("space in ID → false",         () -> !service.authenticateFace("id space", valid));
        test("21-char ID → false",          () -> !service.authenticateFace("a".repeat(21), valid));
        test("SQL injection → false",       () -> !service.authenticateFace("' OR 1=1--", valid));
        test("path traversal → false",      () -> !service.authenticateFace("../../etc", valid));
        test("20-char ID passes validation", () -> reachesDb(service, "a".repeat(20), valid));
        test("underscore & hyphen allowed",  () -> reachesDb(service, "id_01-A", valid));

        // ── 2. 이미지 검증 ────────────────────────────────────────────
        section("Image validation");
        test("null image → false",           () -> !service.authenticateFace("emp01", null));
        test("empty image → false",          () -> !service.authenticateFace("emp01", new byte[0]));
        test("over 5 MiB → false",           () -> !service.authenticateFace("emp01", new byte[5 * 1024 * 1024 + 1]));
        test("exactly 5 MiB passes size",    () -> reachesDb(service, "emp01", new byte[5 * 1024 * 1024]));

        // ── 3. JPEG 형식 검증 (새 기능) ──────────────────────────────
        section("JPEG format validation (new)");
        test("valid JPEG magic passes format",  () -> reachesDb(service, "emp01", jpegBytes()));
        test("PNG magic bytes → false",         () -> !service.authenticateFace("emp01", pngBytes()));
        test("random bytes → false",            () -> !service.authenticateFace("emp01", new byte[]{1, 2, 3, 4}));
        test("partial JPEG header (2 bytes) → false",
            () -> !service.authenticateFace("emp01", new byte[]{(byte)0xFF, (byte)0xD8}));
        test("JPEG magic with 0x00 third byte → false",
            () -> !service.authenticateFace("emp01", new byte[]{(byte)0xFF, (byte)0xD8, 0x00}));

        // ── 4. 연속 실패 잠금 (새 기능) ──────────────────────────────
        section("Lockout (new)");
        // 짧은 window/lockout 으로 테스트
        LockoutManager lm = new LockoutManager(3, 60_000, 60_000);

        test("not locked initially",             () -> !lm.isLocked("emp1"));
        lm.recordFailure("emp1");
        lm.recordFailure("emp1");
        test("2 failures — not locked yet",      () -> !lm.isLocked("emp1"));
        lm.recordFailure("emp1"); // 3rd → triggers lock
        test("3rd failure → locked",             () -> lm.isLocked("emp1"));
        test("remaining lockout > 0",            () -> lm.remainingLockoutMs("emp1") > 0);

        lm.recordSuccess("emp1");
        test("success clears lockout",           () -> !lm.isLocked("emp1"));
        test("remaining lockout = 0 after clear",() -> lm.remainingLockoutMs("emp1") == 0);

        // 윈도우 만료 테스트 (50ms window)
        LockoutManager lm2 = new LockoutManager(3, 50, 60_000);
        lm2.recordFailure("emp2");
        lm2.recordFailure("emp2");
        Thread.sleep(60); // window expires
        lm2.recordFailure("emp2"); // first failure in new window
        test("failures in expired window reset — not locked",
            () -> !lm2.isLocked("emp2"));

        // 잠금 만료 테스트 (50ms lockout)
        LockoutManager lm3 = new LockoutManager(3, 60_000, 50);
        lm3.recordFailure("emp3");
        lm3.recordFailure("emp3");
        lm3.recordFailure("emp3"); // locked for 50ms
        test("locked immediately after threshold", () -> lm3.isLocked("emp3"));
        Thread.sleep(60); // lockout expires
        test("lockout expires after duration",     () -> !lm3.isLocked("emp3"));

        // 여러 ID가 독립적으로 추적됨
        LockoutManager lm4 = new LockoutManager(3, 60_000, 60_000);
        lm4.recordFailure("empA");
        lm4.recordFailure("empA");
        lm4.recordFailure("empA");
        test("empA locked, empB not affected",     () -> lm4.isLocked("empA") && !lm4.isLocked("empB"));

        // ── 5. getRecentAccess 입력 검증 (새 기능) ───────────────────
        section("getRecentAccess validation (new)");
        test("null ID → RemoteException",
            () -> expectsRemoteException(() -> service.getRecentAccess(null, 10)));
        test("invalid ID format → RemoteException",
            () -> expectsRemoteException(() -> service.getRecentAccess("bad id!", 10)));
        test("21-char ID → RemoteException",
            () -> expectsRemoteException(() -> service.getRecentAccess("a".repeat(21), 10)));
        test("limit 0 → RemoteException",
            () -> expectsRemoteException(() -> service.getRecentAccess("emp01", 0)));
        test("limit -1 → RemoteException",
            () -> expectsRemoteException(() -> service.getRecentAccess("emp01", -1)));
        test("limit 101 → RemoteException",
            () -> expectsRemoteException(() -> service.getRecentAccess("emp01", 101)));
        test("limit 100 passes validation (DB error ok)",
            () -> expectsDbError(() -> service.getRecentAccess("emp01", 100)));
        test("limit 1 passes validation (DB error ok)",
            () -> expectsDbError(() -> service.getRecentAccess("emp01", 1)));

        summary();
    }

    // ── Helpers ──────────────────────────────────────────────────────

    static byte[] jpegBytes() {
        return new byte[]{(byte)0xFF, (byte)0xD8, (byte)0xFF, (byte)0xE0, 0x00, 0x10};
    }

    static byte[] pngBytes() {
        return new byte[]{(byte)0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A};
    }

    /** True when input passes validation and reaches the DB (throws DB-related RemoteException). */
    static boolean reachesDb(AuthServiceImpl svc, String id, byte[] img) {
        try {
            svc.authenticateFace(id, img);
            return true;
        } catch (RemoteException e) {
            String msg = e.getMessage();
            return msg != null && !msg.contains("busy");
        }
    }

    static boolean expectsRemoteException(ThrowingRunnable r) {
        try { r.run(); return false; }
        catch (RemoteException e) { return true; }
        catch (Exception e) { return false; }
    }

    static boolean expectsDbError(ThrowingRunnable r) {
        try { r.run(); return true; }
        catch (RemoteException e) {
            String msg = e.getMessage();
            return msg != null && (msg.contains("query failed") || msg.contains("EMPLOYEE_DB_PASSWORD"));
        }
        catch (Exception e) { return false; }
    }

    @FunctionalInterface interface ThrowingRunnable { void run() throws Exception; }

    static void section(String name) {
        System.out.println("\n── " + name + " ──");
    }

    static void test(String name, Check check) {
        try {
            if (check.run()) {
                System.out.println("  ✅ PASS: " + name);
                passed++;
            } else {
                System.out.println("  ❌ FAIL: " + name);
                failed++;
            }
        } catch (Exception e) {
            System.out.println("  ❌ FAIL (exception): " + name + " — " + e.getMessage());
            failed++;
        }
    }

    static void summary() {
        System.out.printf("%n══ Result: %d passed / %d failed ══%n", passed, failed);
        System.exit(failed > 0 ? 1 : 0);
    }
}
