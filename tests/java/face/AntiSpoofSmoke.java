package face;

import java.nio.file.Path;
import java.util.List;

public final class AntiSpoofSmoke {
    public static void main(String[] args) throws Exception {
        try (var vision = new Vision()) {
            var frames = new byte[interface_.AuthService.SAMPLES][];
            java.util.Arrays.fill(frames, Filesafe.read(Path.of("output/pad-T1.jpg"), Filesafe.LIMIT));
            int[] seen = {0};
            if (FramePipeline.run(vision, frames, (i, f, face) -> ++seen[0] < 2) || seen[0] != 2)
                throw new AssertionError("Rejection did not stop the sequence");
            seen[0] = 0;
            if (!FramePipeline.run(vision, frames, (i, f, face) -> i == seen[0]++)
                    || seen[0] != frames.length) throw new AssertionError("Out of order after rejection");
            System.out.println("PASS early rejection and ordered worker reuse");
            for (String id : List.of("T1", "F1", "F2")) {
                var image = Vision.decode(Filesafe.read(Path.of("output/pad-" + id + ".jpg"), Filesafe.LIMIT));
                try {
                    var result = vision.observe(image, null, true);
                    if (result == null) throw new AssertionError("Detection failed " + id);
                    System.out.println(id + " live score " + result.live());
                    var gate = new AntiSpoof.Gate();
                    boolean accepted = true;
                    for (int i = 0; i < interface_.AuthService.SAMPLES; i++)
                        accepted &= gate.accept(result.live());
                    if (accepted != id.equals("T1")) throw new AssertionError("PAD mismatch " + id);
                } finally { image.release(); }
            }
        }
    }
}
