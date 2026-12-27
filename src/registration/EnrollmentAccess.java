package registration;

import util.Events;

/** Read-only operator check. No database, enrollment files or camera required. */
public final class EnrollmentAccess {
    private EnrollmentAccess() {}

    public static void main(String[] args) {
        Events.cli(Events.Code.ENROLLMENT_ACCESS, () -> {
            try {
                Transport.requireAdmin();
            } catch (SecurityException denied) {
                Events.warn(Events.Code.ENROLLMENT_ACCESS, denied);
                System.exit(3);
                return;
            }
            System.out.println("Enrollment access OK");
        });
    }
}
