package server;

import interface_.AuthService;
import util.AuthInput;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

final class Challenges {
    record Attempt(String employee, String poses, long issued) {}
    private final HashMap<String, Attempt> pending = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier clock;

    Challenges(LongSupplier clock) {
        this.clock = clock;
    }

    private boolean expired(Attempt attempt, long now) {
        return now - attempt.issued() >= TimeUnit.SECONDS.toNanos(35);
    }

    synchronized String issue(String employee) {
        if (!AuthInput.isValidEmployeeId(employee)) return null;
        long now = clock.getAsLong();
        pending.values().removeIf(a -> expired(a, now));
        if (pending.size() >= 128) return null;
        StringBuilder poses = new StringBuilder("N");
        while (poses.length() < AuthService.FRAMES) {
            poses.append("EMS".charAt(random.nextInt(3))).append('N');
        }
        String token = UUID.randomUUID() + ":" + poses;
        pending.put(token, new Attempt(employee, poses.toString(), now));
        return token;
    }

    synchronized Attempt take(String token) {
        if (token == null || token.length() != 37 + AuthService.FRAMES) return null;
        Attempt attempt = pending.remove(token);
        return attempt == null || expired(attempt, clock.getAsLong()) ? null : attempt;
    }
}
