package face;

import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

/** Local capture feedback only. Identity and replay checks remain on the server. */
public final class CaptureGuide implements AutoCloseable {
    private final Landmarks landmarks;
    private Motion.Sample previous, pending;

    public CaptureGuide() throws Exception {
        landmarks = new Landmarks();
    }

    public static String instruction(char pose) {
        return switch (pose) {
            case 'e' -> "두 눈을 천천히 반쯤 감아주세요";
            case 'm' -> "입을 천천히 조금만 벌려주세요";
            case 's' -> "입을 다물고 가볍게 미소 지어주세요";
            case 'E' -> "두 눈을 감고 소리가 나면 뜨세요";
            case 'M' -> "눈을 뜨고 입을 크게 벌리세요";
            case 'S' -> "눈을 뜨고 입을 다문 채 활짝 웃으세요";
            case 'N' -> "눈을 뜨고 입을 다문 채 무표정을 지어주세요";
            default -> throw new IllegalArgumentException();
        };
    }

    public String inspect(Mat frame, char pose) {
        pending = null;
        var face = landmarks.detect(frame);
        if (face == null) return landmarks.faceHint();
        var gray = new Mat();
        try {
            Imgproc.cvtColor(frame, gray, Imgproc.COLOR_BGR2GRAY);
            String hint = feedback(gray, face, pose);
            if (hint != null) return hint;
            var sample = Motion.Sample.from(pose, face);
            hint = sample.check(previous);
            if (hint == null) pending = sample;
            return hint;
        } finally {
            gray.release();
        }
    }

    public void commitFrame() {
        if (pending == null) throw new IllegalStateException("No accepted sample");
        previous = pending;
        pending = null;
    }

    static String feedback(Mat gray, Landmarks.Face face, char pose) {
        String hint = Vision.quality(gray, face, Vision.bounds(face));
        if (hint != null) return hint;
        if (Vision.pose(pose, face.scores())) return null;
        if (Character.isLowerCase(pose) && Vision.pose(Character.toUpperCase(pose), face.scores()))
            return "표정을 풀고 다시 천천히 움직여 주세요";
        return "위에 표시된 표정을 따라 해주세요";
    }

    @Override public void close() { landmarks.close(); }
}
