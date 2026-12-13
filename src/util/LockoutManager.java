package util;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Tracks recent authentication failures and temporary locks in this server process. */
public class LockoutManager {
    public static final int DEFAULT_MAX_FAILURES = 5;
    public static final long DEFAULT_WINDOW_MS = 10 * 60 * 1000L;
    public static final long DEFAULT_LOCKOUT_MS = 5 * 60 * 1000L;

    private final int maxFailures;
    private final long windowNanos;
    private final long lockoutNanos;
    private final Map<String, Entry> entries = new HashMap<>();
    private final LongSupplier nanoTime;
    private long lastCleanup;

    public LockoutManager() {
        this(DEFAULT_MAX_FAILURES, DEFAULT_WINDOW_MS, DEFAULT_LOCKOUT_MS, System::nanoTime);
    }

    /** Uses the supplied monotonic nanosecond clock. */
    public LockoutManager(int maxFailures, long windowMs, long lockoutMs, LongSupplier nanoTime) {
        if (maxFailures < 1 || windowMs < 1 || lockoutMs < 1) {
            throw new IllegalArgumentException("Lockout thresholds and durations must be positive.");
        }
        this.maxFailures = maxFailures;
        windowNanos = TimeUnit.MILLISECONDS.toNanos(windowMs);
        lockoutNanos = TimeUnit.MILLISECONDS.toNanos(lockoutMs);
        this.nanoTime = Objects.requireNonNull(nanoTime);
        lastCleanup = nanoTime.getAsLong();
    }

    public synchronized boolean isLocked(String id) {
        return isLocked(entries.get(id), nanoTime.getAsLong());
    }

    public synchronized void recordFailure(String id) {
        long now = nanoTime.getAsLong();
        if (now - lastCleanup >= windowNanos) {
            entries.values().removeIf(entry -> {
                expireFailures(entry, now);
                return entry.failures.isEmpty() && !isLocked(entry, now);
            });
            lastCleanup = now;
        }

        Entry entry = entries.computeIfAbsent(id, ignored -> new Entry());
        if (isLocked(entry, now)) {
            return;
        }
        entry.lockedSince = null;
        expireFailures(entry, now);
        entry.failures.addLast(now);
        if (entry.failures.size() >= maxFailures) {
            entry.lockedSince = now;
            entry.failures.clear();
        }
    }

    public synchronized void recordSuccess(String id) {
        entries.remove(id);
    }

    private void expireFailures(Entry entry, long now) {
        while (!entry.failures.isEmpty() && now - entry.failures.peekFirst() >= windowNanos) {
            entry.failures.removeFirst();
        }
    }

    private boolean isLocked(Entry entry, long now) {
        return entry != null && entry.lockedSince != null && now - entry.lockedSince < lockoutNanos;
    }

    private static class Entry {
        final ArrayDeque<Long> failures = new ArrayDeque<>();
        Long lockedSince;
    }
}
