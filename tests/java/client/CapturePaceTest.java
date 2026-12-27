package client;

import interface_.AuthService;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.LockSupport;

public class CapturePaceTest {
    public static void main(String[] args) {
        for (int order = 0; order < 81; order++) {
            StringBuilder poses = new StringBuilder("N");
            for (int n = order, j = 0; j < 4; j++, n /= 3)
                poses.append("EMS".charAt(n % 3)).append('N');
            if (poses.length() != AuthService.FRAMES) throw new AssertionError();
            String steps = face.Motion.steps(poses.toString());
            for (var pace : CapturePace.values()) {
                int sum = 0;
                for (int i = 0; i < steps.length(); i++) sum += pace.millis(i, steps.charAt(i));
                if (sum != (pace == CapturePace.STANDARD ? 3400 : 15300)) throw new AssertionError();
            }
        }
        try {
            CapturePace.STANDARD.capture(0,'N', eligible -> { throw new CancellationException(); });
            throw new AssertionError("Cancellation ignored");
        } catch (CancellationException expected) {
            System.out.println("PASS 81 sequences and cancellation");
        }
        String poses = face.Motion.steps("NENMNSNEN");
        for (var pace : CapturePace.values()) {
            long start = System.nanoTime();
            for (int i = 0; i < poses.length(); i++)
                pace.capture(i, poses.charAt(i), eligible -> { LockSupport.parkNanos(33_333_333); return true; });
            long elapsed = (System.nanoTime() - start) / 1_000_000;
            if (elapsed < (pace == CapturePace.STANDARD ? 3400 : 15300)) throw new AssertionError();
            System.out.println(pace + " simulated camera ms " + elapsed);
        }
    }
}
