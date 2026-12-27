package util;

import interface_.AuthService;

import java.nio.ByteBuffer;
import java.util.regex.Pattern;

public final class AuthInput {
    private static final Pattern EMPLOYEE_ID = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    private AuthInput() {
    }

    public static boolean isValidEmployeeId(String employeeId) {
        return employeeId != null && EMPLOYEE_ID.matcher(employeeId).matches();
    }

    /** Borrow the immutable request bytes for the duration of one authentication. */
    public record Jpeg(byte[] packet, int offset, int length) {}

    public static Jpeg[] frames(byte[] packet) {
        if (packet == null || !isValidImageSize(packet.length)) return null;
        var input = ByteBuffer.wrap(packet);
        var frames = new Jpeg[AuthService.SAMPLES];
        for (int i = 0; i < frames.length; i++) {
            if (input.remaining() < Integer.BYTES) return null;
            int length = input.getInt();
            int start = input.position();
            if (length < 3 || length > input.remaining()
                    || packet[start] != -1 || packet[start + 1] != (byte) 0xd8 || packet[start + 2] != -1)
                return null;
            frames[i] = new Jpeg(packet, start, length);
            input.position(start + length);
        }
        return input.hasRemaining() ? null : frames;
    }

    public static boolean isValidImageSize(int bytes) {
        return bytes > 0 && bytes <= AuthService.MAX_IMAGE_BYTES;
    }
}
