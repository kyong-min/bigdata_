package ops;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public final class BackupTimeoutTest {
    private static void stalled(Path folder, String... args) throws Exception {
        var child = new AtomicReference<Process>();
        var job = new Backup(new BackupDeadline(5000, 500, 150), command -> {
            Process p = new ProcessBuilder("/bin/sh", "-c", "trap '' TERM; exec sleep 30").start();
            child.set(p);
            return p;
        });
        long start = System.nanoTime();
        try {
            job.execute(args);
            throw new AssertionError("Stalled command succeeded");
        } catch (TimeoutException expected) {
            if (!expected.getMessage().contains("stalled")) throw expected;
        }
        if (child.get().isAlive() || System.nanoTime() - start > TimeUnit.SECONDS.toNanos(4))
            throw new AssertionError("Stalled child survived deadline");
        try (var files = Files.list(folder)) {
            if (files.anyMatch(p -> p.toString().endsWith(".tmp") || p.toString().endsWith(".enc")))
                throw new AssertionError("Incomplete backup retained");
        }
        try (var channel = FileChannel.open(folder.resolve(".backup.lock"), StandardOpenOption.WRITE);
                var lock = channel.tryLock()) {
            if (lock == null) throw new AssertionError("Lock leaked");
        }
    }

    public static void main(String[] args) throws Exception {
        Path folder = Path.of(System.getenv("BACKUP_DIR"));
        Path archive = folder.resolve("input");
        try (var out = Files.newOutputStream(archive, StandardOpenOption.CREATE_NEW)) {
            new Backup().encrypt(new ByteArrayInputStream(new byte[3 * 1024 * 1024]), out);
        }
        stalled(folder, "backup");
        stalled(folder, "restore", "input", "fracs_recovery_timeout");
        new Backup().execute("verify", "input");

        var deadline = new BackupDeadline(600, 300, 100);
        var process = new ProcessBuilder("/bin/sleep", "30").start();
        try {
            deadline.execute(process, p -> {
                while (p.isAlive()) {
                    deadline.progress();
                    Thread.sleep(30);
                }
            });
            throw new AssertionError("Progress bypassed total deadline");
        } catch (TimeoutException expected) {
            if (!expected.getMessage().contains("Overall") || process.isAlive()) throw expected;
        }
        var exit = new BackupDeadline(3000, 300, 100);
        var hung = new ProcessBuilder("/bin/sleep", "30").start();
        try {
            exit.execute(hung, p -> {});
            throw new AssertionError("Exit wait unbounded");
        } catch (TimeoutException expected) {
            if (hung.isAlive()) throw expected;
        }
        System.out.println("PASS stalled dump, blocked restore, forced exit, deadlines, cleanup and retry");
    }
}
