package util;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe brute-force lockout tracker.
 * Records per-ID failure counts within a rolling time window.
 * Once failures reach the threshold the ID is locked for a fixed duration.
 */
public class LockoutManager {

    public static final int DEFAULT_MAX_FAILURES = 5;
    public static final long DEFAULT_WINDOW_MS   = 10 * 60 * 1000L;
    public static final long DEFAULT_LOCKOUT_MS  =  5 * 60 * 1000L;

    private final int  maxFailures;
    private final long windowMs;
    private final long lockoutMs;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    public LockoutManager() {
        this(DEFAULT_MAX_FAILURES, DEFAULT_WINDOW_MS, DEFAULT_LOCKOUT_MS);
    }

    public LockoutManager(int maxFailures, long windowMs, long lockoutMs) {
        this.maxFailures = maxFailures;
        this.windowMs    = windowMs;
        this.lockoutMs   = lockoutMs;
    }

    public boolean isLocked(String id) {
        Entry e = entries.get(id);
        return e != null && System.currentTimeMillis() < e.lockedUntil;
    }

    public void recordFailure(String id) {
        entries.compute(id, (k, e) -> {
            if (e == null) e = new Entry();
            long now = System.currentTimeMillis();
            if (now - e.windowStart > windowMs) {
                e.failures    = 0;
                e.windowStart = now;
            }
            if (++e.failures >= maxFailures) {
                e.lockedUntil = now + lockoutMs;
                e.failures    = 0;
                e.windowStart = now;
            }
            return e;
        });
    }

    public void recordSuccess(String id) {
        entries.remove(id);
    }

    /** Returns remaining lockout millis (0 if not locked). */
    public long remainingLockoutMs(String id) {
        Entry e = entries.get(id);
        if (e == null) return 0;
        long remaining = e.lockedUntil - System.currentTimeMillis();
        return Math.max(0, remaining);
    }

    private static class Entry {
        int  failures    = 0;
        long windowStart = System.currentTimeMillis();
        long lockedUntil = 0;
    }
}
