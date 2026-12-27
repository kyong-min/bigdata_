package face;

import org.opencv.core.*;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.util.zip.ZipFile;

public final class Benchmark {
    static byte[] jpeg(Mat frame) {
        var out = new MatOfByte();
        try {
            Imgcodecs.imencode(".jpg", frame, out);
            return out.toArray();
        } finally {
            out.release();
        }
    }

    public static void main(String[] args) throws Exception {
        run(new Baseline());
    }

    static void run(Baseline run) throws Exception {
        try (var v = new Vision();
                var archive = new ZipFile("output/att_faces.zip")) {
            float[][] gallery = new float[40][];
            int genuine = 0,
                    wrong = 0,
                    blocked = 0,
                    review = 0,
                    otherBlocked = 0,
                    otherReview = 0,
                    landmarks = 0;
            try (var model = new Landmarks()) {
                for (int i = 1; i <= 10; i++)
                    for (int owner = 0; owner < 40; owner++) {
                        Mat image =
                                Vision.decode(
                                        archive.getInputStream(
                                                        archive.getEntry(
                                                                "s" + (owner + 1) + "/" + i
                                                                        + ".pgm"))
                                                .readAllBytes());
                        try {
                            byte[] input = jpeg(image);
                            long start = System.nanoTime();
                            float[] probe = v.candidate(input);
                            if (i > 1 && probe != null) {
                                double own = Vision.dot(probe, gallery[owner]);
                                run.millis.add((System.nanoTime() - start) / 1e6);
                                if (own > Vision.MATCH) genuine++;
                                run.score(own, true);
                            }
                            Imgproc.resize(image, image, new Size(200, 200));
                            float[] resized = v.reference(jpeg(image));
                            if (i == 1) {
                                gallery[owner] = resized;
                                var result = model.detect(image);
                                if (result != null && result.scores().containsKey("eyeBlinkLeft"))
                                    landmarks++;
                                continue;
                            }
                            double max = -1;
                            for (int k = 0; k < 40; k++) {
                                if (probe != null && k != owner) {
                                    double other = Vision.dot(probe, gallery[k]);
                                    run.score(other, false);
                                    if (other > Vision.MATCH) wrong++;
                                }
                                double s = Vision.dot(resized, gallery[k]);
                                if (k != owner) max = Math.max(max, s);
                                else if (s >= Vision.MATCH) blocked++;
                                else if (s >= Vision.REVIEW) review++;
                            }
                            if (max >= Vision.MATCH) otherBlocked++;
                            else if (max >= Vision.REVIEW) otherReview++;
                        } finally {
                            image.release();
                        }
                    }
            }
            System.out.printf(
                    "ORL genuine %d/360 impostor %d/14040 blocked %d review %d absentBlocked %d"
                        + " absentReview %d landmarks %d/40%n",
                    genuine, wrong, blocked, review, otherBlocked, otherReview, landmarks);
            run.comparisons.put("orl", new Baseline.Result(360, 360 - genuine, 14040, wrong));
            if (landmarks == 0) throw new AssertionError("No landmark scores");
        }
    }
}
