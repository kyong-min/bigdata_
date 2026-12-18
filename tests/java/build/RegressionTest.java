package build;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Run each existing command-line check with private fixtures in its own JVM. */
final class RegressionTest {
    @TempDir Path root;

    private String key(String name) throws Exception {
        Path path = Files.createFile(root.resolve(name),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        Files.write(path, key);
        return path.toString();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "util.EventsTest", "ops.BackupTimeoutTest", "util.MySqlTlsTest", "server.ChallengesTest",
        "client.CapturePaceTest", "server.MatcherResponseTest", "face.FaceTest",
        "ops.OpsTest", "face.Vision"
    })
    void run(String main) throws Exception {
        Path files = Files.createDirectory(root.resolve("files"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        String cp = "target/test-classes:target/classes:" +
                Files.readString(Path.of("target/runtime.classpath"));
        Path log = root.resolve("process.log");
        var command = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-cp", cp, main)
                .redirectErrorStream(true).redirectOutput(log.toFile());
        var env = command.environment();
        env.keySet().removeIf(k -> k.startsWith("BACKUP_") || k.startsWith("EMPLOYEE_DB_")
                || k.startsWith("FACE_") || k.startsWith("REG_") || k.startsWith("MYSQL_"));
        env.remove("FRACS_LOG_DIR");
        if (main.equals("util.EventsTest")) env.put("FRACS_LOG_DIR", files.toString());
        env.put("BACKUP_DIR", files.toString());
        env.put("BACKUP_KEY", key("backup"));
        env.put("FACE_KEY_FILE", key("face"));
        env.put("BACKUP_CNF", key("mock-config"));
        env.put("BACKUP_SOCKET", Files.createFile(root.resolve("mock-socket")).toString());
        var process = command.start();
        try {
            assertTrue(process.waitFor(120, TimeUnit.SECONDS), main + " timed out");
            System.out.print(Files.readString(log));
            assertEquals(0, process.exitValue(), main);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }
}
