package ops;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class OpsTest {
    public static void main(String[] args) throws Exception {
        var archive = new Backup();
        var bytes = new ByteArrayOutputStream();
        var data = face.Filesafe.random(2_100_000);
        archive.encrypt(new ByteArrayInputStream(data), bytes);
        Path path = Path.of(System.getenv("BACKUP_DIR"), "test");
        Files.write(path, bytes.toByteArray(), StandardOpenOption.CREATE_NEW);
        var out = new ByteArrayOutputStream();
        archive.verify(path, out);
        if (!Arrays.equals(out.toByteArray(), data)) throw new AssertionError();
        for (int n : new int[] {bytes.size() + 1, bytes.size() - 1, bytes.size()}) {
            byte[] bad = Arrays.copyOf(bytes.toByteArray(), n);
            if (n == bytes.size()) bad[100] ^= 1;
            Files.write(path, bad);
            try {
                archive.verify(path, OutputStream.nullOutputStream());
                throw new AssertionError();
            } catch (IOException | java.security.GeneralSecurityException expected) {
            }
        }
        Path oldest = path.resolveSibling("fracs-20260101T000000000000Z.enc");
        Path middle = path.resolveSibling("fracs-20260102T000000000000Z.enc");
        Path newest = path.resolveSibling("fracs-20260103T000000000000Z.enc");
        Files.write(oldest, bytes.toByteArray(), StandardOpenOption.CREATE_NEW);
        Files.copy(path, middle); // corrupted archive
        Files.write(newest, bytes.toByteArray(), StandardOpenOption.CREATE_NEW);
        try {
            archive.rotate(newest.getFileName().toString(), 2);
            throw new AssertionError("Rotated with a damaged retained archive");
        } catch (java.security.GeneralSecurityException expected) {
            archive.verify(oldest, OutputStream.nullOutputStream());
        }
        Files.write(middle, bytes.toByteArray());
        archive.rotate(newest.getFileName().toString(), 2);
        if (Files.exists(oldest) || !Files.exists(middle) || !Files.exists(newest))
            throw new AssertionError("Unexpected retention set");

        var events = new ArrayList<String>();
        var state = new Monitor.State(List.of(), null, 0, false);
        for (int days : new int[] {40, 30, 30, 14, 7, 1, 0}) {
            var s = new Monitor.Status("OK", "OK", "OK", days, 0, "a");
            state = Monitor.observe(s, state, events::add, 100);
        }
        if (events.size() != 5) throw new AssertionError();
        var fault = new Monitor.Status("DOWN", "UNKNOWN", "UNKNOWN", null, null, null);
        state =
                Monitor.observe(
                        fault,
                        state,
                        s -> {
                            throw new IOException();
                        },
                        101);
        if (!state.retry()) throw new AssertionError();
        state = Monitor.observe(fault, state, events::add, 102);
        state =
                Monitor.observe(
                        new Monitor.Status("OK", "OK", "OK", 90, 0, "b"), state, events::add, 103);
        if (!events.getLast().equals("RESTART HEALTHY") || state.retry())
            throw new AssertionError();
        System.out.println("PASS archive integrity, alert thresholds, retry and recovery");
    }
}
