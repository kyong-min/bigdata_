package face;

import util.RuntimePlatform;
import util.AuthInput.Jpeg;
import static interface_.AuthService.MAX_IMAGE_DIMENSION;

import util.Events;
import util.Events.Code;

import org.opencv.core.*;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;
import org.opencv.objdetect.*;

import java.util.*;

public final class Vision implements AutoCloseable {
    public static final double MATCH = .50, REVIEW = .40;
    private final FaceDetectorYN detector;
    private final FaceRecognizerSF recognizer;
    private final Landmarks landmarks;
    private final AntiSpoof antiSpoof;

    static byte[] model(String name, String hash) throws Exception {
        byte[] data = Filesafe.read(Filesafe.ROOT.resolve(name), 50_000_000);
        if (!Filesafe.hash(data).equals(hash))
            throw new SecurityException("Invalid model: " + name);
        return data;
    }

    public Vision() throws Exception {
        RuntimePlatform.current().requireMediaPipe();
        NativeLibraries.loadOpenCv();
        var yunet =
                new MatOfByte(
                        model(
                                "face_detection_yunet_2023mar.onnx",
                                "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"));
        model(
                "face_recognition_sface_2021dec.onnx",
                "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79");
        var empty = new MatOfByte();
        try {
            detector =
                    FaceDetectorYN.create("onnx", yunet, empty, new Size(320, 320), .85f, .3f, 500);
            recognizer =
                    FaceRecognizerSF.create(
                            Filesafe.ROOT.resolve("face_recognition_sface_2021dec.onnx").toString(),
                            "");
        } finally {
            yunet.release();
            empty.release();
        }
        antiSpoof = new AntiSpoof();
        landmarks = new Landmarks();
    }

    public void close() {
        landmarks.close();
    }

    private static float[] unit(float[] v) {
        double norm = Math.sqrt(dot(v, v));
        if (!Double.isFinite(norm) || norm < 1e-6)
            throw new IllegalArgumentException("Invalid vector");
        for (int i = 0; i < v.length; i++) v[i] /= norm;
        return v;
    }

    public static double dot(float[] a, float[] b) {
        if (a.length != b.length) throw new IllegalArgumentException();
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += (double) a[i] * b[i];
        return sum;
    }

    private float[] embedding(Mat aligned) {
        Mat feature = new Mat();
        try {
            recognizer.feature(aligned, feature);
            if (feature.total() != 128) throw new IllegalStateException();
            float[] v = new float[128];
            feature.get(0, 0, v);
            return unit(v);
        } finally {
            feature.release();
        }
    }

    record Observation(float[] vector, double live) {}

    Observation observe(Mat frame, Landmarks.Face points, boolean checkLive) {
        Mat resized = new Mat(), faces = new Mat(), aligned = new Mat();
        try {
            int w = frame.cols(), h = frame.rows();
            double scale = Math.min((double) MAX_IMAGE_DIMENSION / Math.max(w, h), Math.max(1., 256. / Math.min(w, h)));
            Mat image = frame;
            if (scale != 1.) {
                Imgproc.resize(frame, resized, new Size(), scale, scale);
                image = resized;
            }
            detector.setInputSize(image.size());
            detector.detect(image, faces);
            if (faces.rows() != 1 || !Core.checkRange(faces)) return null;
            float[] box = new float[4];
            faces.get(0, 0, box);
            if (Math.min(box[2], box[3]) < 40) return null;
            if (points != null) {
                double x = points.x()[1] * scale, y = points.y()[1] * scale;
                if (x <= box[0] || x >= box[0] + box[2] || y <= box[1] || y >= box[1] + box[3])
                    return null;
            }
            recognizer.alignCrop(image, faces, aligned);
            float[] first = embedding(aligned);
            Core.flip(aligned, aligned, 1);
            float[] second = embedding(aligned);
            for (int i = 0; i < 128; i++) first[i] += second[i];
            return new Observation(unit(first), checkLive ? antiSpoof.score(image, box) : Double.NaN);
        } finally {
            resized.release();
            faces.release();
            aligned.release();
        }
    }

    public static Mat decode(byte[] jpeg) {
        return decode(new Jpeg(jpeg, 0, jpeg.length));
    }

    static Mat decode(Jpeg jpeg) {
        var bytes = new MatOfByte(jpeg.offset(), jpeg.length(), jpeg.packet());
        try {
            return Imgcodecs.imdecode(bytes, Imgcodecs.IMREAD_COLOR);
        } finally {
            bytes.release();
        }
    }

    public float[] candidate(byte[] jpeg) {
        Mat photo = decode(jpeg);
        try {
            var result = photo.empty() ? null : observe(photo, null, false);
            return result == null ? null : result.vector();
        } finally {
            photo.release();
        }
    }

    public float[] reference(byte[] jpeg) {
        var v = candidate(jpeg);
        if (v == null) throw new IllegalArgumentException("Invalid reference");
        return v;
    }

    public Templates templates(byte[] data) {
        return Templates.read(data, reference(Templates.portrait(data)));
    }

    static boolean pose(char pose, Map<String, Float> scores) {
        float left = scores.getOrDefault("eyeBlinkLeft", -1f),
                right = scores.getOrDefault("eyeBlinkRight", -1f);
        float jaw = scores.getOrDefault("jawOpen", -1f),
                l = scores.getOrDefault("mouthSmileLeft", -1f),
                r = scores.getOrDefault("mouthSmileRight", -1f);
        for (float v : new float[] {left, right, jaw, l, r}) if (!(v >= 0 && v <= 1)) return false;
        if (pose == 'e') return Math.min(left, right) >= .31 && Math.max(left, right) <= .55 && jaw < .2;
        if (pose == 'E') return Math.min(left, right) >= .6 && jaw < .2;
        if (Math.max(left, right) > .3) return false;
        return switch (pose) {
            case 'm' -> jaw >= .20 && jaw <= .35;
            case 's' -> Math.min(l, r) >= .30 && Math.max(l, r) <= .46 && jaw < .2;
            case 'M' -> jaw >= .4;
            case 'S' -> Math.min(l, r) >= .5 && jaw < .2;
            case 'N' -> jaw < .2 && Math.max(l, r) < .35;
            default -> false;
        };
    }

    private static float[] signature(Mat gray) {
        Mat small = new Mat();
        try {
            Imgproc.resize(gray, small, new Size(48, 48), 0, 0, Imgproc.INTER_AREA);
            byte[] data = new byte[48 * 48];
            small.get(0, 0, data);
            float[] v = new float[data.length];
            float mean = (float) Core.mean(small).val[0];
            for (int i = 0; i < data.length; i++) v[i] = (data[i] & 255) - mean;
            return unit(v);
        } finally {
            small.release();
        }
    }

    static Rect bounds(Landmarks.Face f) {
        float x = Float.MAX_VALUE, y = x, right = 0, bottom = 0;
        for (int i = 0; i < f.x().length; i++) {
            x = Math.min(x, f.x()[i]);
            y = Math.min(y, f.y()[i]);
            right = Math.max(right, f.x()[i]);
            bottom = Math.max(bottom, f.y()[i]);
        }
        return new Rect((int) x, (int) y, (int) right - (int) x, (int) bottom - (int) y);
    }

    static String quality(Mat gray, Landmarks.Face f, Rect b) {
        if (b.x < 4
                || b.y < 4
                || b.x + b.width >= gray.cols() - 4
                || b.y + b.height >= gray.rows() - 4) return "얼굴 전체를 화면 중앙에 맞춰주세요";
        if (Math.min(b.width, b.height) < 120) return "얼굴이 작게 보여요. 카메라에 조금 더 가까이 오세요";
        float[] x = f.x(), y = f.y();
        double span = Math.abs(x[263] - x[33]), dy = y[1] - (y[33] + y[263]) / 2;
        if (span < 50
                || Math.abs(y[263] - y[33]) > .18 * span
                || Math.abs(x[1] - (x[33] + x[263]) / 2) > .23 * span
                || dy <= .12 * span
                || dy >= .8 * span) return "고개를 바로 세우고 카메라 정면을 보세요";
        Mat crop = gray.submat(b), mask = new Mat(), small = new Mat(), lap = new Mat();
        var mean = new MatOfDouble();
        var std = new MatOfDouble();
        try {
            double level = Core.mean(crop).val[0];
            Core.inRange(crop, new Scalar(10), new Scalar(245), mask);
            if (level < 55) return "얼굴이 어두워요. 앞쪽 조명을 밝혀주세요";
            if (level > 205) return "얼굴이 너무 밝아요. 직접 닿는 빛을 줄여주세요";
            if (Core.countNonZero(mask) < crop.total() * .82)
                return "빛과 그림자가 강해요. 창문이나 강한 조명을 피하세요";
            Imgproc.resize(crop, small, new Size(160, 160));
            Imgproc.Laplacian(small, lap, CvType.CV_64F);
            Core.meanStdDev(lap, mean, std);
            return Math.pow(std.toArray()[0], 2) < 35 ? "화면이 흐려요. 잠시 멈추고 렌즈를 확인하세요" : null;
        } finally {
            crop.release();
            mask.release();
            small.release();
            lap.release();
            mean.release();
            std.release();
        }
    }

    Landmarks.Face detect(Mat frame) {
        if (frame.empty() || Math.max(frame.cols(), frame.rows()) > MAX_IMAGE_DIMENSION) return null;
        return landmarks.detect(frame);
    }

    public final class Sequence {
        private final List<float[]> signatures = new ArrayList<>();
        private final boolean enroll;
        private Templates reference;
        private float[] middle, last;
        private byte[] jpeg;
        private Size size;
        private Motion.Sample previous;
        private final AntiSpoof.Gate gate = new AntiSpoof.Gate();

        public Sequence(Templates reference) {
            enroll = reference == null;
            this.reference = reference;
        }

        public static boolean terminal(String hint) {
            return AntiSpoof.REJECT.equals(hint) || "동일인 확인 실패".equals(hint) || "반복 영상 감지".equals(hint);
        }

        public byte[] portrait() {
            if (signatures.size() != interface_.AuthService.SAMPLES || jpeg == null) throw new IllegalStateException();
            return Templates.triple(reference.primary(), middle, last).encode(jpeg);
        }

        public String accept(Mat frame, char expected) {
            return accept(frame, expected, detect(frame));
        }

        String accept(Mat frame, char expected, Landmarks.Face points) {
            if (frame.empty()
                    || Math.max(frame.cols(), frame.rows()) > MAX_IMAGE_DIMENSION
                    || signatures.size() >= interface_.AuthService.SAMPLES
                    || size != null && !size.equals(frame.size())) return "화면 크기 오류";
            if (points == null) return landmarks.faceHint();
            if (!enroll && !pose(expected, points.scores())) return "요청한 표정을 따라 해주세요";
            Mat gray = new Mat();
            try {
                Imgproc.cvtColor(frame, gray, Imgproc.COLOR_BGR2GRAY);
                if (enroll) {
                    String hint = CaptureGuide.feedback(gray, points, expected);
                    if (hint != null) return hint;
                }
                var motion = Motion.Sample.from(expected, points);
                String problem = motion.check(previous);
                if (problem != null) return problem;
                float[] sig = signature(gray);
                for (var old : signatures) if (dot(sig, old) > .9999) return "반복 영상 감지";
                var observation = observe(frame, points, true);
                if (observation == null) return "얼굴을 확인하세요";
                var v = observation.vector();
                if (reference == null) {
                    Rect box = bounds(points);
                    int x = Math.max(0, box.x - 12), y = Math.max(0, box.y - 12);
                    var crop =
                            frame.submat(
                                    y,
                                    Math.min(frame.rows(), box.y + box.height + 12),
                                    x,
                                    Math.min(frame.cols(), box.x + box.width + 12));
                    var bytes = new MatOfByte();
                    try {
                        if (!Imgcodecs.imencode(".jpg", crop, bytes))
                            throw new IllegalStateException();
                        jpeg = bytes.toArray();
                        reference = Templates.single(reference(jpeg));
                    } finally {
                        crop.release();
                        bytes.release();
                    }
                }
                if (!reference.matches(v)) return "동일인 확인 실패";
                if (enroll && signatures.size() == 6) middle = v;
                if (enroll && signatures.size() == 12) {
                    if (!(dot(middle, v) > MATCH)) return "동일인 확인 실패";
                    last = v;
                }
                if (!gate.accept(observation.live())) return AntiSpoof.REJECT;
                size = frame.size();
                previous = motion;
                signatures.add(sig);
                return null;
            } finally {
                gray.release();
            }
        }
    }

    public void check() {
        Mat blank = Mat.zeros(320, 320, CvType.CV_8UC3),
                aligned = Mat.zeros(112, 112, CvType.CV_8UC3);
        try {
            observe(blank, null, false);
            embedding(aligned);
            landmarks.detect(blank);
        } finally {
            blank.release();
            aligned.release();
        }
    }

    public static void main(String[] args) {
        Events.cli(Code.FACE_VISION, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        Events.platformCheck();
        try (var engine = new Vision()) {
            engine.check();
            System.out.println("AI ready");
        }
    }
}
