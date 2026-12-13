package util;

import interface_.AuthService;

import java.util.regex.Pattern;

public final class AuthInput {
    private static final Pattern EMPLOYEE_ID = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    private AuthInput() {
    }

    public static boolean isValidEmployeeId(String employeeId) {
        return employeeId != null && EMPLOYEE_ID.matcher(employeeId).matches();
    }

    public static boolean isValidImageSize(int bytes) {
        return bytes > 0 && bytes <= AuthService.MAX_IMAGE_BYTES;
    }
}
