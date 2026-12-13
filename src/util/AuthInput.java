package util;

import java.util.regex.Pattern;

public final class AuthInput {
    private static final Pattern EMPLOYEE_ID = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    private AuthInput() {
    }

    public static boolean isValidEmployeeId(String employeeId) {
        return employeeId != null && EMPLOYEE_ID.matcher(employeeId).matches();
    }
}
