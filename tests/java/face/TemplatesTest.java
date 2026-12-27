package face;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class TemplatesTest {
    private static final byte[] JPEG = {-1, -40, -1, 1};

    private static float[] vector(double degrees) {
        float[] v = new float[128];
        v[0] = (float) Math.cos(Math.toRadians(degrees));
        v[1] = (float) Math.sin(Math.toRadians(degrees));
        return v;
    }

    @Test void legacyAndConsensus() {
        var legacy = Templates.read(JPEG, vector(0));
        assertTrue(legacy.matches(vector(-50)));
        assertFalse(legacy.matches(vector(63)));
        var multi = Templates.triple(vector(0), vector(30), vector(40));
        assertFalse(multi.matches(vector(-50))); // one vote
        assertTrue(multi.matches(vector(63))); // two votes and primary support
        assertFalse(multi.matches(vector(75))); // insufficient primary support
        assertTrue(multi.matches(vector(0)));
    }

    @Test void duplicateUsesStrongestPair() {
        var a = Templates.triple(vector(0), vector(20), vector(40));
        var b = Templates.triple(vector(100), vector(80), vector(60));
        assertTrue(a.duplicateScore(b) > Vision.MATCH);
        assertEquals(a.duplicateScore(b), b.duplicateScore(a));
        assertTrue(Templates.single(a.primary()).duplicateScore(Templates.single(b.primary()))
                < Vision.REVIEW);
    }

    @Test void encryptedRoundTripAndCorruption() throws Exception {
        var data = Templates.triple(vector(0), vector(30), vector(40)).encode(JPEG);
        var key = Filesafe.random(32);
        var aad = "FRACS01A".getBytes();
        var blob = Filesafe.crypt(true, key, aad, data);
        var restored = Filesafe.crypt(false, key, aad, blob);
        assertArrayEquals(JPEG, Templates.portrait(restored));
        assertTrue(Templates.read(restored, vector(0)).matches(vector(63)));
        blob[30] ^= 1;
        assertThrows(java.security.GeneralSecurityException.class,
                () -> Filesafe.crypt(false, key, aad, blob));
        assertThrows(IllegalArgumentException.class,
                () -> Templates.read(Arrays.copyOf(data, data.length - 1), vector(0)));
        data[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> Templates.read(data, vector(0)));
    }

    @Test void invalidVectorsFailClosed() {
        assertThrows(IllegalArgumentException.class, () -> Templates.single(new float[128]));
        assertThrows(IllegalArgumentException.class, () -> Templates.single(vector(Double.NaN)));
        assertThrows(IllegalArgumentException.class,
                () -> Templates.triple(vector(0), vector(-40), vector(40)));
        var data = Templates.triple(vector(0), vector(10), vector(20)).encode(JPEG);
        java.nio.ByteBuffer.wrap(data).putFloat(8, Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> Templates.read(data, vector(0)));
    }

    @Test void externalMutationCannotInvalidateCachedNorms() {
        var input = vector(0);
        var profile = Templates.single(input);
        Arrays.fill(input, 0);
        Arrays.fill(profile.primary(), 0);
        assertEquals(1, profile.duplicateScore(Templates.single(vector(0))), 1e-6);
        assertTrue(profile.matches(vector(0)));
    }
}
