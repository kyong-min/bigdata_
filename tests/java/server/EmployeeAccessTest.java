package server;

import util.DBUtil;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** Disposable schema only. Service and policy manager use different MySQL accounts. */
public class EmployeeAccessTest {
    private static void change(Connection admin, String action) throws SQLException {
        try (var call = admin.prepareStatement("CALL manage_employee_access('policy01', ?, 'integration test')")) {
            call.setString(1, action);
            call.execute();
        }
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Employee policy check failed");
    }

    private static void rejected(Connection admin, String action) throws SQLException {
        try {
            change(admin, action);
            throw new AssertionError("Invalid transition accepted");
        } catch (SQLException expected) {
            if (!"45000".equals(expected.getSQLState())) throw expected;
        }
    }

    public static void main(String[] args) throws Exception {
        String url = System.getenv("EMPLOYEE_DB_URL");
        if (url == null || !url.matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/auth_lockout_test"))
            throw new IllegalArgumentException("Disposable test DB required");
        try (var service = new DBUtil();
             var admin = DriverManager.getConnection(url, "policy_test", System.getenv("POLICY_TEST_PASSWORD"))) {
            var repo = new AccessRepository(service);
            String id = "policy01";
            check(repo.findUnlockedEmployee(id) == null);
            rejected(admin, "ALLOW");
            change(admin, "ACTIVE");
            check(repo.findUnlockedEmployee(id) == null);
            try (var c = service.getConnection()) {
                change(c, "ALLOW");
                throw new AssertionError("Service changed access");
            } catch (SQLException e) {
                if (e.getErrorCode() != 1370) throw e;
            }
            change(admin, "ALLOW");
            check(id.equals(repo.findUnlockedEmployee(id)));
            change(admin, "LEAVE");
            check(!repo.recordAccess(id, true) && repo.findUnlockedEmployee(id) == null);
            rejected(admin, "ALLOW");
            change(admin, "ACTIVE");
            check(repo.findUnlockedEmployee(id) == null);
            change(admin, "ALLOW");
            check(repo.recordAccess(id, true));
            change(admin, "DENY");
            check(!repo.recordAccess(id, true) && repo.findUnlockedEmployee(id) == null);
            change(admin, "ALLOW");
            change(admin, "RESIGNED");
            check(!repo.recordAccess(id, true) && repo.findUnlockedEmployee(id) == null);
            rejected(admin, "ALLOW");
            rejected(admin, "ACTIVE");
            try (var query = admin.createStatement();
                 var rows = query.executeQuery("SELECT COUNT(*) FROM employee_access_history "
                         + "WHERE emp_id='policy01' AND changed_by LIKE 'policy_test@%'")) {
                check(rows.next() && rows.getInt(1) == 8);
            }
        }
        System.out.println("PASS employment, revocation, reinstatement, permissions and audit");
    }
}
