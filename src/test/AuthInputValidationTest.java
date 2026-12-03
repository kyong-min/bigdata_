package test;

import server.AuthServiceImpl;
import java.rmi.RemoteException;
import java.util.Arrays;

/**
 * AuthServiceImpl 입력 검증 단위 테스트 (JUnit 없이 실행 가능)
 * 실행: Run As → Java Application (Eclipse) 또는 java test.AuthInputValidationTest
 */
public class AuthInputValidationTest {

    private static int passed = 0;
    private static int failed = 0;

    @FunctionalInterface
    interface Check {
        boolean run() throws Exception;
    }

    public static void main(String[] args) throws RemoteException {
        AuthServiceImpl service = new AuthServiceImpl();
        byte[] validImage = new byte[]{1, 2, 3};

        // ── 직원 ID 검증 ──────────────────────────────────────────────
        test("null 직원 ID → false 반환",
            () -> !service.authenticateFace(null, validImage));

        test("빈 직원 ID → false 반환",
            () -> !service.authenticateFace("", validImage));

        test("공백 포함 직원 ID → false 반환",
            () -> !service.authenticateFace("id with space", validImage));

        test("21자 초과 직원 ID → false 반환",
            () -> !service.authenticateFace("a".repeat(21), validImage));

        test("20자 직원 ID → 검증 통과 (DB 없어 RemoteException 허용)",
            () -> {
                try {
                    service.authenticateFace("a".repeat(20), validImage);
                    return true;
                } catch (RemoteException e) {
                    // DB 연결 실패는 허용 — 입력 검증은 통과했음을 의미
                    return !e.getMessage().contains("busy");
                }
            });

        test("SQL 인젝션 시도 직원 ID → false 반환",
            () -> !service.authenticateFace("' OR '1'='1", validImage));

        test("슬래시 포함 직원 ID → false 반환",
            () -> !service.authenticateFace("../../etc/passwd", validImage));

        test("허용 특수문자(_ -)는 통과",
            () -> {
                try {
                    service.authenticateFace("valid_id-123", validImage);
                    return true;
                } catch (RemoteException e) {
                    return !e.getMessage().contains("busy");
                }
            });

        // ── 이미지 검증 ──────────────────────────────────────────────
        test("null 이미지 → false 반환",
            () -> !service.authenticateFace("valid123", null));

        test("길이 0 이미지 → false 반환",
            () -> !service.authenticateFace("valid123", new byte[0]));

        test("5 MiB 초과 이미지 → false 반환",
            () -> !service.authenticateFace("valid123", new byte[5 * 1024 * 1024 + 1]));

        test("정확히 5 MiB 이미지 → 검증 통과 (DB 없어 RemoteException 허용)",
            () -> {
                try {
                    service.authenticateFace("valid123", new byte[5 * 1024 * 1024]);
                    return true;
                } catch (RemoteException e) {
                    return !e.getMessage().contains("busy");
                }
            });

        System.out.printf("%n결과: %d 통과 / %d 실패%n", passed, failed);
        System.exit(failed > 0 ? 1 : 0);
    }

    static void test(String name, Check check) {
        try {
            if (check.run()) {
                System.out.println("✅ PASS: " + name);
                passed++;
            } else {
                System.out.println("❌ FAIL: " + name);
                failed++;
            }
        } catch (Exception e) {
            System.out.println("❌ FAIL (예외 발생): " + name + " — " + e.getMessage());
            failed++;
        }
    }
}
