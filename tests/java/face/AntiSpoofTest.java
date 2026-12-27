package face;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class AntiSpoofTest {
    @Test void classOneAndStableSoftmax() {
        assertEquals(1.0 / 3, AntiSpoof.live(new float[]{0, 0, 0}), 1e-10);
        assertEquals(1, AntiSpoof.live(new float[]{0, 1000, 0}));
        assertEquals(0, AntiSpoof.live(new float[]{0, 0, 1000}));
        assertThrows(IllegalStateException.class, () -> AntiSpoof.live(new float[]{0, Float.NaN, 0}));
        assertThrows(IllegalStateException.class, () -> AntiSpoof.live(new float[2]));
    }

    @Test void gateRequiresBothPerFrameAndSequenceEvidence() {
        var valid = new AntiSpoof.Gate();
        var weak = new AntiSpoof.Gate();
        for (int i = 0; i < 13; i++) {
            assertTrue(valid.accept(.95));
            assertEquals(i < 12, weak.accept(.7));
        }
        assertFalse(valid.accept(1));
        assertFalse(weak.accept(1));
        assertTrue(Vision.Sequence.terminal(AntiSpoof.REJECT));
    }

    @Test void rejectedSampleCannotBeReplaced() {
        for (double score : new double[]{.49, -1, Double.NaN, Double.POSITIVE_INFINITY, 1.1}) {
            var gate = new AntiSpoof.Gate();
            assertTrue(gate.accept(.99));
            assertTrue(gate.accept(.21));
            assertTrue(gate.accept(.99));
            assertFalse(gate.accept(score));
            assertFalse(gate.accept(1));
        }
        var gate = new AntiSpoof.Gate();
        assertTrue(gate.accept(1));
        assertFalse(gate.accept(.19));
    }

    @Test void cropStaysInsideImage() {
        var crop = AntiSpoof.context(640, 480, new float[]{590, 410, 50, 70});
        assertEquals(640, crop.x + crop.width);
        assertEquals(480, crop.y + crop.height);
        assertThrows(IllegalArgumentException.class,
                () -> AntiSpoof.context(640, 480, new float[]{0, 0, 0, 80}));
    }
}
