package server;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

public class ChallengesTest {
    public static void main(String[] args) {
        var clock = new AtomicLong();
        var challenges = new Challenges(clock::get);
        String token = challenges.issue("emp01");
        if (!token.matches("[a-f0-9-]{36}:N([EMS]N){4}")
                || challenges.take(token + "X") != null
                || !"emp01".equals(challenges.take(token).employee())
                || challenges.take(token) != null) throw new AssertionError("Token binding");
        String old = challenges.issue("emp02");
        clock.set(TimeUnit.SECONDS.toNanos(35));
        if (challenges.take(old) != null) throw new AssertionError("Expired token");
        for (int i = 0; i < 128; i++) {
            if (challenges.issue("emp01") == null) throw new AssertionError("Capacity");
        }
        if (challenges.issue("emp01") != null) throw new AssertionError("Overflow");
        clock.addAndGet(TimeUnit.SECONDS.toNanos(35));
        if (challenges.issue("emp01") == null) throw new AssertionError("Cleanup");
        System.out.println("Challenge tests passed");
    }
}
