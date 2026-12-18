package registration;

import util.Events;
import util.Events.Code;

public final class DbProbe {
    public static void main(String[] args) {
        Events.cli(Code.DB_PROBE, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        for (var account : Registry.accounts().values()) {
            try (var registry = new Registry(account);
                    var q = registry.db.createStatement()) {
                for (String table : new String[] {"face_review_history", "face_enrollment_history"})
                    q.executeQuery("SELECT enrollment_id FROM " + table + " LIMIT 0").close();
                q.executeQuery("SELECT encrypted_photo FROM face_registry LIMIT 0").close();
                q.executeQuery(
                                "SELECT e.emp_id,e.name,e.department,a.employment_status FROM"
                                    + " employinfo e JOIN employee_access a ON a.emp_id=e.emp_id"
                                    + " LIMIT 0")
                        .close();
                if (!registry.rows.isEmpty())
                    registry.vector(registry.rows.keySet().iterator().next());
            }
        }
    }
}
