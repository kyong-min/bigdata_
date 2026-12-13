package util;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Tracks recent authentication failures and temporary locks in this server process. */
public class LockoutManager {
    public static final int DEFAULT_MAX_FAILURES = 5;
    public static final long DEFAULT_WINDOW_MS = 10 * 60 * 1000L;
    public static final long DEFAULT_LOCKOUT_MS = 5 * 60 * 1000L;

    private final int maxFailures;
    private final long windowNanos;
    private final long lockoutNanos;
    private final Map<String, Entry> entries = new HashMap<>();
    private long lastCleanup = System.nanoTime();

    public LockoutManager() {
        this(DEFAULT_MAX_FAILURES, DEFAULT_WINDOW_MS, DEFAULT_LOCKOUT_MS);
    }

    public LockoutManager(int maxFailures, long windowMs, long lockoutMs) {
        if (maxFailures < 1 || windowMs < 1 || lockoutMs < 1) {
            throw new IllegalArgumentException("Lockout thresholds and durations must be positive.");
        }
        this.maxFailures = maxFailures;
        windowNanos = TimeUnit.MILLISECONDS.toNanos(windowMs);
        lockoutNanos = TimeUnit.MILLISECONDS.toNanos(lockoutMs);
    }

    public synchronized boolean isLocked(String id) {
        return remainingNanos(entries.get(id), System.nanoTime()) > 0;
    }

    public synchronized void recordFailure(String id) {
        long now = System.nanoTime();
        if (now - lastCleanup >= windowNanos) {
            entries.values().removeIf(entry -> {
                expireFailures(entry, now);
                return entry.failures.isEmpty() && remainingNanos(entry, now) == 0;
            });
            lastCleanup = now;
        }

        Entry entry = entries.computeIfAbsent(id, ignored -> new Entry());
        if (remainingNanos(entry, now) > 0) {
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

    /** Returns remaining milliseconds rounded up or zero when the employee is unlocked. */
    public synchronized long remainingLockoutMs(String id) {
        long nanos = remainingNanos(entries.get(id), System.nanoTime());
        return nanos == 0 ? 0 : 1 + TimeUnit.NANOSECONDS.toMillis(nanos - 1);
    }

    private void expireFailures(Entry entry, long now) {
        while (!entry.failures.isEmpty() && now - entry.failures.peekFirst() >= windowNanos) {
            entry.failures.removeFirst();
        }
    }

    private long remainingNanos(Entry entry, long now) {
        if (entry == null || entry.lockedSince == null) {
            return 0;
        }
        return Math.max(0, lockoutNanos - (now - entry.lockedSince));
    }

    private static class Entry {
        final ArrayDeque<Long> failures = new ArrayDeque<>();
        Long lockedSince;
    }
}
