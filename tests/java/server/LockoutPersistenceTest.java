package server;

import util.DBUtil;
import java.sql.SQLException;
import java.util.concurrent.Executors;

/** Only run against an empty, disposable auth_lockout_test database. */
public class LockoutPersistenceTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Unexpected persistent lockout state");
    }

    public static void main(String[] args) throws Exception {
        if (!System.getenv().getOrDefault("EMPLOYEE_DB_URL", "").matches(
                "jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/auth_lockout_test")) {
            throw new IllegalArgumentException("Use isolated test schema.");
        }
        try (var db = new DBUtil()) {
            var repo = new AccessRepository(db);
            for (int i = 0; i < 4; i++) check(!repo.recordAccess("demo01", false));
        }
        try (var db = new DBUtil()) {
            var repo = new AccessRepository(db);
            check("demo01".equals(repo.findUnlockedEmployee("DEMO01")));
            check(!repo.recordAccess("demo01", false));
        }
        try (var db = new DBUtil()) {
            var repo = new AccessRepository(db);
            check(repo.findUnlockedEmployee("demo01") == null);
            check(!repo.recordAccess("demo01", true));
            check(repo.findUnlockedEmployee("demo02") != null);
            for (int i = 0; i < 4; i++) repo.recordAccess("demo02", false);
            check(repo.recordAccess("demo02", true));
            repo.recordAccess("demo02", false);
            check(repo.findUnlockedEmployee("demo02") != null);
            try (var pool = Executors.newFixedThreadPool(4)) {
                var jobs = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
                for (int i = 0; i < 5; i++) jobs.add(pool.submit(() -> repo.recordAccess("demo03", false)));
                for (var job : jobs) check(!job.get());
            }
            check(repo.findUnlockedEmployee("demo03") == null);
            try {
                repo.recordAccess("rollback", false);
                throw new AssertionError("Expected test audit rejection");
            } catch (SQLException expected) {
                if (expected.getErrorCode() != 3819) throw expected;
            }
            try (var c = db.getConnection(); var s = c.createStatement();
                 var rows = s.executeQuery("SELECT COUNT(*) FROM auth_lockout WHERE emp_id='rollback'")) {
                check(rows.next() && rows.getInt(1) == 0);
            }
        }
        System.out.println("PASS restart, lock, isolation, success reset, concurrency and audit rollback");
    }
}
