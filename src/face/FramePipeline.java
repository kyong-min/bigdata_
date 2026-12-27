package face;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.opencv.core.Mat;
import util.AuthInput.Jpeg;

/** A single producer owns MediaPipe. Only the caller runs the OpenCV face networks. */
final class FramePipeline {
    private FramePipeline() {}

    interface Check {
        boolean accept(int index, Mat frame, Landmarks.Face face);
    }

    private record Prepared(Mat frame, Landmarks.Face face) implements AutoCloseable {
        public void close() { frame.release(); }
    }

    private static Prepared prepare(Vision vision, Jpeg jpeg) {
        Mat frame = Vision.decode(jpeg);
        try {
            return new Prepared(frame, vision.detect(frame));
        } catch (RuntimeException | Error failure) {
            frame.release();
            throw failure;
        }
    }

    static boolean run(Vision vision, Jpeg[] images, Check check) {
        if (images.length != interface_.AuthService.SAMPLES) return false;
        try (var producer = Executors.newSingleThreadExecutor()) {
            CompletableFuture<Prepared> pending =
                    CompletableFuture.supplyAsync(() -> prepare(vision, images[0]), producer);
            try {
                for (int i = 0; i < images.length; i++) {
                    var task = pending;
                    pending = null;
                    try (var current = task.join()) {
                        if (current.face == null) return false;
                        if (i + 1 < images.length) {
                            Jpeg jpeg = images[i + 1];
                            pending = CompletableFuture.supplyAsync(() -> prepare(vision, jpeg), producer);
                        }
                        if (!check.accept(i, current.frame, current.face)) return false;
                    }
                }
                return true;
            } finally {
                // Drain the one outstanding native operation even when a check rejects early.
                if (pending != null) pending.join().close();
            }
        }
    }
}
