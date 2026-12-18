package face;

import java.nio.file.*;
import java.util.*;

public final class FaceTest {
    static void check(boolean test) {
        if (!test) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        // Even an immediate rejection must let the sender finish writing the request.
        int limit = interface_.AuthService.MAX_IMAGE_BYTES;
        var request = new java.io.ByteArrayInputStream(new byte[limit]);
        check(!Matcher.verify(null, "A", "invalid", request));
        check(request.available() == 0);
        var oversized = new java.io.ByteArrayInputStream(new byte[limit + 2]);
        check(!Matcher.verify(null, "A", "NENMNSNEN", oversized));
        check(oversized.available() == 1);

        var scores =
                new HashMap<>(
                        Map.of(
                                "eyeBlinkLeft",
                                0f,
                                "eyeBlinkRight",
                                0f,
                                "jawOpen",
                                0f,
                                "mouthSmileLeft",
                                0f,
                                "mouthSmileRight",
                                0f));
        check(Vision.pose('N', scores));
        scores.put("jawOpen", .6f);
        check(Vision.pose('M', scores) && !Vision.pose('N', scores));
        scores.put("jawOpen", 0f);
        scores.put("mouthSmileLeft", .6f);
        scores.put("mouthSmileRight", .6f);
        check(Vision.pose('S', scores));
        scores.put("eyeBlinkLeft", .8f);
        check(!Vision.pose('E', scores));
        scores.put("eyeBlinkRight", .8f);
        check(Vision.pose('E', scores));
        scores.put("jawOpen", Float.NaN);
        check(!Vision.pose('E', scores));
        Path root = Path.of(System.getenv("BACKUP_DIR"));
        var key = Filesafe.key(Filesafe.localKey());
        byte[] jpeg = Filesafe.random(8000);
        var sealed = Filesafe.crypt(true, key, "FRACS01A".getBytes(), jpeg);
        Path test = root.resolve("A.face");
        try (var out = Files.newOutputStream(test, StandardOpenOption.CREATE_NEW)) {
            out.write("FRACS01".getBytes());
            out.write(sealed);
        }
        check(Filesafe.hashFile(test, Files.size(test)).equals(Filesafe.hash(Files.readAllBytes(test))));
        try {
            Filesafe.hashFile(test, Files.size(test) - 1);
            throw new AssertionError("Hash exceeded input limit");
        } catch (java.io.IOException expected) {
        }
        check(Arrays.equals(jpeg, Filesafe.decrypt(test, "A")));
        try {
            Filesafe.decrypt(test, "B");
            throw new AssertionError();
        } catch (javax.crypto.AEADBadTagException expected) {
        }
        System.out.println("PASS poses and AES-GCM identity binding");
    }
}
