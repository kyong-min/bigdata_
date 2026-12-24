package face;

import java.nio.file.*;

/** Maven preflight for shared artifacts and the current JVM's native bundle. */
public final class VerifyAssets {
    public static void main(String[] args) throws Exception {
        for (String entry : Files.readAllLines(Path.of("dependencies.sha256"))) {
            String[] parts = entry.split("  ", 2);
            if (parts.length != 2 || !parts[0].matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Malformed dependency checksum");
            if (!Filesafe.hashFile(Path.of(parts[1]), 256_000_000).equals(parts[0]))
                throw new SecurityException("Incorrect checksum for " + parts[1]);
            System.out.println(parts[1] + " OK");
        }
        NativeLibraries.main(new String[0]);
    }
}
