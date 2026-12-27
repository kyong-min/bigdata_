package face;

import static org.junit.jupiter.api.Assertions.*;
import interface_.AuthService;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MotionTest {
    private static Motion.Sample sample(char step, double value) {
        return new Motion.Sample(step, 100, 100, 80, step == 'E' || step == 'e' ? value : 0,
                step == 'M' || step == 'm' ? value : 0, step == 'S' || step == 's' ? value : 0);
    }

    @Test void allChallengesHaveValidMotion() {
        for (int i = 0; i < 81; i++) {
            var challenge = new StringBuilder("N");
            for (int n = i; challenge.length() < 9; n /= 3)
                challenge.append("EMS".charAt(n % 3)).append('N');
            String steps = Motion.steps(challenge.toString());
            assertEquals(AuthService.SAMPLES, steps.length());
            Motion.Sample previous = null;
            for (char step : steps.toCharArray()) {
                var current = sample(step, switch (step) {
                    case 'e', 's' -> .4;
                    case 'm' -> .27;
                    default -> .8;
                });
                assertTrue(Vision.pose(step, Map.of("eyeBlinkLeft", (float) current.eyes(),
                        "eyeBlinkRight", (float) current.eyes(), "jawOpen", (float) current.jaw(),
                        "mouthSmileLeft", (float) current.smile(), "mouthSmileRight", (float) current.smile())));
                assertNull(current.check(previous));
                previous = current;
            }
        }
    }

    @Test void rejectsSkipsSwapsAndStalls() {
        var neutral = sample('N', 0);
        var middle = sample('e', .42);
        assertNotNull(sample('E', .8).check(neutral));
        assertNotNull(sample('S', .8).check(middle));
        assertNotNull(sample('E', .42).check(middle));
        assertNotNull(sample('E', .3).check(middle));
        assertNotNull(neutral.check(middle));
        assertNotNull(middle.check(null));
        assertThrows(IllegalArgumentException.class, () -> Motion.steps("NeENMNSNEN"));
    }

    @Test void rejectsFaceJumps() {
        var neutral = sample('N', 0);
        assertNotNull(new Motion.Sample('e', 180, 100, 80, .4, 0, 0).check(neutral));
        assertNotNull(new Motion.Sample('e', 100, 100, 110, .4, 0, 0).check(neutral));
        assertNull(new Motion.Sample('e', 110, 105, 85, .4, 0, 0).check(neutral));
    }

    @Test void peakAndNeutralAreNotAnEyeTransition() {
        for (float blink : new float[] {0, .8f, Float.NaN})
            assertFalse(Vision.pose('e', Map.of("eyeBlinkLeft", blink, "eyeBlinkRight", blink,
                    "jawOpen", 0f, "mouthSmileLeft", 0f, "mouthSmileRight", 0f)));
    }
}
