package util;

import java.util.concurrent.TimeUnit;

/** One employee's persisted state, newest failure first. Times are DB epoch microseconds. */
public record LockoutManager(long lockedUntil, long first, long second, long third, long fourth) {
    public static final LockoutManager EMPTY = new LockoutManager(0, 0, 0, 0, 0);
    public static final long WINDOW = TimeUnit.MINUTES.toMicros(10);
    public static final long DURATION = TimeUnit.MINUTES.toMicros(5);

    public boolean isLocked(long now) {
        return now < lockedUntil;
    }

    public LockoutManager afterAttempt(long now, boolean matched) {
        if (isLocked(now)) return this;
        if (matched) return EMPTY;
        long cutoff = now - WINDOW;
        if (fourth != 0 && fourth > cutoff) {
            return new LockoutManager(now + DURATION, 0, 0, 0, 0);
        }
        return new LockoutManager(0, now, first > cutoff ? first : 0,
                second > cutoff ? second : 0, third > cutoff ? third : 0);
    }
}
