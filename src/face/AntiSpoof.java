package face;

import org.opencv.core.*;
import org.opencv.dnn.Dnn;
import org.opencv.dnn.Net;

/** MiniFASNetV2 2.7_80x80. One inference engine per Vision worker. */
final class AntiSpoof {
    static final String FILE = "minifasnet_v2.onnx";
    static final String SHA256 = "d7b3cd9ba8a7ceb13baa8c4720902e27ca3112eff52f926c08804af6b6eecc7b";
    private final Net net;
    static final String REJECT = "생체 확인 실패";

    /** Pilot thresholds. A rejected frame invalidates this entire challenge. */
    static final class Gate {
        private int count;
        private double sum;
        private boolean rejected;

        boolean accept(double score) {
            if (rejected || count >= interface_.AuthService.SAMPLES) return false;
            boolean neutral = count % 3 == 0;
            if (!(score >= (neutral ? .50 : .20) && score <= 1)) rejected = true;
            sum += score;
            if (++count == interface_.AuthService.SAMPLES && sum / count < .80) rejected = true;
            return !rejected;
        }
    }

    AntiSpoof() throws Exception {
        var model = new MatOfByte(Vision.model(FILE, SHA256));
        try {
            net = Dnn.readNetFromONNX(model);
            if (net.empty()) throw new IllegalStateException("Empty PAD network");
        } finally {
            model.release();
        }
        var blank = Mat.zeros(80, 80, CvType.CV_8UC3);
        try {
            score(blank, new float[]{20, 20, 40, 40});
        } finally {
            blank.release();
        }
    }

    static Rect context(int width, int height, float[] box) {
        double w = box[2], h = box[3];
        if (!(w > 0 && h > 0 && Double.isFinite(w + h + box[0] + box[1])))
            throw new IllegalArgumentException("Invalid face box");
        double scale = Math.min(2.7, Math.min((width - 1) / w, (height - 1) / h));
        int cols = (int) (w * scale) + 1, rows = (int) (h * scale) + 1;
        int x = (int) (box[0] + (w - w * scale) / 2);
        int y = (int) (box[1] + (h - h * scale) / 2);
        return new Rect(Math.clamp(x, 0, width - cols), Math.clamp(y, 0, height - rows), cols, rows);
    }

    static double live(float[] logits) {
        if (logits.length != 3) throw new IllegalStateException("Invalid PAD classes");
        double max = Math.max(logits[0], Math.max(logits[1], logits[2]));
        double genuine = Math.exp(logits[1] - max);
        double score = genuine / (Math.exp(logits[0] - max) + genuine + Math.exp(logits[2] - max));
        if (!Double.isFinite(score)) throw new IllegalStateException("Invalid PAD score");
        return score;
    }

    double score(Mat image, float[] box) {
        Mat crop = image.submat(context(image.cols(), image.rows(), box));
        Mat input = null, output = null;
        try {
            // Upstream ToTensor casts raw BGR bytes to floats without dividing by 255.
            input = Dnn.blobFromImage(crop, 1.0, new Size(80, 80), Scalar.all(0), false, false);
            net.setInput(input);
            output = net.forward();
            if (output.rows() != 1 || output.cols() != 3 || output.type() != CvType.CV_32FC1)
                throw new IllegalStateException("Invalid PAD output");
            var logits = new float[3];
            if (output.get(0, 0, logits) != 12) throw new IllegalStateException("Incomplete PAD result");
            return live(logits);
        } finally {
            if (output != null) output.release();
            if (input != null) input.release();
            crop.release();
        }
    }
}
