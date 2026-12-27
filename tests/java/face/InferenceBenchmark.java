package face;

import interface_.AuthService;
import java.nio.file.Path;
import java.util.*;
import org.opencv.core.Core;

/** Full model workload without early exits, no camera, DB, or access decision. */
public final class InferenceBenchmark {
    public static void main(String[] args) throws Exception {
        byte[] jpeg = Filesafe.read(Path.of("output/pad-T1.jpg"), Filesafe.LIMIT);
        if (!Filesafe.hash(jpeg).equals("f4455149f488f76205fdee5499ec5261d08ef6279a1cff7b778ea85405331e94"))
            throw new IllegalArgumentException("Unexpected benchmark image");
        NativeLibraries.loadOpenCv();
        int defaults = Core.getNumThreads();
        try (var vision = new Vision(); var model = new Landmarks()) {
            var reference = vision.reference(jpeg);
            var images = new util.AuthInput.Jpeg[AuthService.SAMPLES];
            Arrays.fill(images, new util.AuthInput.Jpeg(jpeg, 0, jpeg.length));
            for (String arg : args.length == 0 ? new String[]{"default"} : args) {
                int threads = arg.equals("default") ? defaults : Integer.parseInt(arg);
                if (threads < 1 || threads > 256) throw new IllegalArgumentException();
                Core.setNumThreads(threads);
                var totals = new double[10];
                long decode = 0, landmarks = 0, recognition = 0;
                for (int run = -1; run < totals.length; run++) {
                    long start = System.nanoTime();
                    for (int i = 0; i < AuthService.SAMPLES; i++) {
                        long a = System.nanoTime();
                        var frame = Vision.decode(jpeg);
                        try {
                            long b = System.nanoTime();
                            var points = model.detect(frame);
                            long c = System.nanoTime();
                            var result = vision.observe(frame, points, true);
                            long d = System.nanoTime();
                            if (points == null || result == null || result.live() < .8
                                    || !(Vision.dot(reference, result.vector()) > .9999))
                                throw new AssertionError("Unexpected inference");
                            if (run >= 0) {
                                decode += b - a;
                                landmarks += c - b;
                                recognition += d - c;
                            }
                        } finally { frame.release(); }
                    }
                    if (run >= 0) totals[run] = (System.nanoTime() - start) / 1e6;
                }
                Arrays.sort(totals);
                double divisor = totals.length * 1e6;
                System.out.printf(Locale.ROOT, "threads=%d samples=%d n=%d ms median=%.1f max=%.1f meanDecode=%.1f meanLandmarks=%.1f meanYuNetSFacePAD=%.1f%n",
                        threads, AuthService.SAMPLES, totals.length, (totals[4]+totals[5])/2,
                        totals[9], decode/divisor, landmarks/divisor, recognition/divisor);
                for (int run = -1; run < totals.length; run++) {
                    long start = System.nanoTime();
                    boolean ok = FramePipeline.run(vision, images, (index, frame, points) -> {
                        var result = vision.observe(frame, points, true);
                        return result != null && result.live() >= .8
                                && Vision.dot(reference, result.vector()) > .9999;
                    });
                    if (!ok) throw new AssertionError("Unexpected pipeline result");
                    if (run >= 0) totals[run] = (System.nanoTime() - start) / 1e6;
                }
                Arrays.sort(totals);
                System.out.printf(Locale.ROOT, "pipeline ms median=%.1f max=%.1f%n",
                        (totals[4]+totals[5])/2, totals[9]);
            }
        } finally { Core.setNumThreads(defaults); }
    }
}
