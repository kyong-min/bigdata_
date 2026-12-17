package util;

import java.nio.file.Path;
import java.util.*;

public final class JavaProcess {
    private JavaProcess() {}

    public static List<String> command(String main, String... args) {
        var cmd =
                new ArrayList<>(
                        List.of(
                                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                "--enable-native-access=ALL-UNNAMED",
                                "-cp",
                                System.getProperty("java.class.path"),
                                main));
        cmd.addAll(List.of(args));
        return cmd;
    }

    public static ProcessBuilder matcher(String... args) {
        var process =
                new ProcessBuilder(command("face.Matcher", args))
                        .redirectError(ProcessBuilder.Redirect.DISCARD);
        process.environment()
                .keySet()
                .removeIf(
                        k ->
                                k.startsWith("EMPLOYEE_DB_")
                                        || k.startsWith("FACE_REGISTRY_")
                                        || k.startsWith("REG_")
                                        || k.startsWith("MYSQL_")
                                        || k.startsWith("BACKUP_"));
        process.environment().put("OPENCV_IO_MAX_IMAGE_WIDTH", "4096");
        process.environment().put("OPENCV_IO_MAX_IMAGE_HEIGHT", "4096");
        return process;
    }
}
