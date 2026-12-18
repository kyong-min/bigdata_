package ops;

import util.Events;
import util.Events.Code;

import java.io.*;
import java.util.concurrent.*;

import static java.util.concurrent.TimeUnit.*;

final class BackupDeadline {
    private static final class OverallTimeout extends TimeoutException {
        OverallTimeout() { super("Overall deadline exceeded"); }
    }

    private static final class IdleTimeout extends TimeoutException {
        IdleTimeout() { super("MySQL transfer stalled"); }
    }

    interface Transfer {
        void run(Process process) throws Exception;
    }

    private final long end;
    private final long idle;
    private final long grace;
    private volatile long lastProgress;

    BackupDeadline(boolean restore) {
        this(seconds(restore ? "RESTORE_TIMEOUT_SECONDS" : "BACKUP_TIMEOUT_SECONDS",
                        restore ? 3600 : 1800),
                seconds("BACKUP_IDLE_SECONDS", 120), seconds("BACKUP_GRACE_SECONDS", 5));
    }

    private static long seconds(String key, int fallback) {
        int value = Integer.parseInt(System.getenv().getOrDefault(key, "" + fallback));
        if (value < 1 || value > 604800) throw new IllegalArgumentException(key);
        return SECONDS.toMillis(value);
    }

    BackupDeadline(long totalMillis, long idleMillis, long graceMillis) {
        end = System.nanoTime() + MILLISECONDS.toNanos(totalMillis);
        idle = MILLISECONDS.toNanos(idleMillis);
        grace = graceMillis;
    }

    void check() throws TimeoutException {
        if (end - System.nanoTime() <= 0) throw new OverallTimeout();
    }

    void progress() {
        lastProgress = System.nanoTime();
    }

    InputStream track(InputStream source) {
        return new FilterInputStream(source) {
            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                int n = super.read(bytes, offset, length);
                if (n > 0) progress();
                return n;
            }
        };
    }

    private void stop(Process process) {
        // Process.destroy() can block closing stdin while a pipe write holds its lock.
        var handle = process.toHandle();
        handle.destroy();
        try {
            if (!process.waitFor(grace, MILLISECONDS)) {
                handle.destroyForcibly();
                if (!process.waitFor(2, SECONDS))
                    Events.error(Code.BACKUP_CHILD_STUCK, null);
            }
        } catch (InterruptedException interrupted) {
            handle.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    void execute(Process process, Transfer transfer) throws Exception {
        progress();
        var task = new FutureTask<Void>(() -> {
            transfer.run(process);
            int exit = process.waitFor();
            if (exit != 0) throw new Events.ProcessFailure(exit);
            return null;
        });
        try {
            Thread.startVirtualThread(task);
            while (true) {
                check();
                long now = System.nanoTime();
                long remaining = Math.min(end - now, idle - (now - lastProgress));
                if (remaining <= 0) {
                    check();
                    throw new IdleTimeout();
                }
                try {
                    task.get(remaining, NANOSECONDS);
                    check();
                    return;
                } catch (TimeoutException elapsed) {
                    // A transfer may have advanced since the wait began.
                    check();
                }
            }
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Exception cause) throw cause;
            throw failure;
        } finally {
            if (process.isAlive()) stop(process);
            task.cancel(true);
        }
    }
}
