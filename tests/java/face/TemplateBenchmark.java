package face;

import java.util.zip.ZipFile;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

/** Paired ORL comparison. No probe image is used to select enrollment templates. */
public final class TemplateBenchmark {
    public static void main(String[] args) throws Exception {
        try (var vision = new Vision(); var zip = new ZipFile("output/att_faces.zip")) {
            var single = new Templates[40];
            var multi = new Templates[40];
            int unavailable = 0, genuine = 0, impostors = 0, recovered = 0, lost = 0;
            int[] rejects = new int[2], accepts = new int[2], missed = new int[2], reviews = new int[2];
            for (int i = 0; i < 40; i++) {
                float[][] refs = new float[3][];
                for (int j = 0; j < 3; j++)
                    refs[j] = vision.reference(image(zip, i, j + 1));
                single[i] = Templates.single(refs[0]);
                try {
                    multi[i] = Templates.triple(refs[0], refs[1], refs[2]);
                } catch (IllegalArgumentException inconsistent) {
                    unavailable++;
                }
            }
            for (int i = 0; i < 40; i++) {
                if (multi[i] == null) continue;
                for (int j = 4; j <= 10; j++) {
                    var probe = vision.candidate(image(zip, i, j));
                    genuine++;
                    boolean before = probe != null && single[i].matches(probe);
                    boolean after = probe != null && multi[i].matches(probe);
                    if (before && !after) lost++;
                    if (!before && after) recovered++;
                    var candidate = probe == null ? null : Templates.single(probe);
                    for (int k = 0; k < 40; k++) {
                        if (multi[k] == null) continue;
                        if (k != i) impostors++;
                        for (int t = 0; t < 2; t++) {
                            var ref = t == 0 ? single[k] : multi[k];
                            boolean ok = probe != null && ref.matches(probe);
                            boolean review = candidate != null && ref.duplicateScore(candidate) >= Vision.REVIEW;
                            if (k == i && !ok) rejects[t]++;
                            if (k != i && ok) accepts[t]++;
                            if (k == i && !review) missed[t]++;
                            if (k != i && review) reviews[t]++;
                        }
                    }
                }
            }
            System.out.printf("inconsistent=%d genuine=%d impostors=%d recovered=%d lost=%d%n",
                    unavailable, genuine, impostors, recovered, lost);
            for (int t = 0; t < 2; t++)
                System.out.printf("%s rejects=%d accepts=%d missed=%d otherReviewOrBlock=%d%n",
                        t == 0 ? "single" : "multi", rejects[t], accepts[t], missed[t], reviews[t]);
            if (impostors == 0 || accepts[1] > accepts[0] || missed[1] > missed[0]
                    || rejects[1] > rejects[0]) throw new AssertionError("Template regression");
        }
    }

    private static byte[] image(ZipFile zip, int id, int index) throws Exception {
        try (var in = zip.getInputStream(zip.getEntry("s" + (id + 1) + "/" + index + ".pgm"))) {
            var mat = Vision.decode(in.readAllBytes());
            try {
                if (index <= 3) Imgproc.resize(mat, mat, new Size(200, 200));
                return Benchmark.jpeg(mat);
            } finally { mat.release(); }
        }
    }
}
