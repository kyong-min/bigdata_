package face;

import org.opencv.core.*;

import java.util.*;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

/** Optional public-data lighting, eyewear and replay smoke tests. */
public final class Conditions {
    static byte[] image(ZipFile zip, int id, String kind) throws Exception {
        boolean expose = kind.equals("dark") || kind.equals("bright");
        String name =
                String.format(
                        "Face_Recognition-HEAD/data/yalefaces/yalefaces/subject%02d.%s",
                        id, expose ? "sad" : kind);
        var entry = zip.getEntry(name);
        if (entry == null) return null;
        try (var input = zip.getInputStream(entry)) {
            var img = ImageIO.read(input);
            int w = img.getWidth(), h = img.getHeight();
            var mat = new Mat(h, w, CvType.CV_8UC3);
            byte[] data = new byte[w * h * 3];
            try {
                for (int y = 0, i = 0; y < h; y++)
                    for (int x = 0; x < w; x++) {
                        int pixel = img.getRGB(x, y);
                        data[i++] = (byte) pixel;
                        data[i++] = (byte) (pixel >>> 8);
                        data[i++] = (byte) (pixel >>> 16);
                    }
                mat.put(0, 0, data);
                if (expose) Core.convertScaleAbs(mat, mat, kind.equals("dark") ? .22 : 1.65, 0);
                return Benchmark.jpeg(mat);
            } finally {
                mat.release();
            }
        }
    }

    static boolean pass(Vision v, float[] ref, String poses, List<byte[]> frames) {
        var seq = v.new Sequence(Templates.single(ref));
        poses = Motion.steps(poses);
        if (frames.size() != poses.length()) throw new IllegalArgumentException();
        for (int i = 0; i < poses.length(); i++) {
            Mat frame = Vision.decode(frames.get(i));
            try {
                if (seq.accept(frame, poses.charAt(i)) != null) return false;
            } finally {
                frame.release();
            }
        }
        return true;
    }

    public static void main(String[] args) throws Exception {
        run(new Baseline());
    }

    static void run(Baseline run) throws Exception {
        try (var v = new Vision();
                var zip = new ZipFile("output/pilot/yale.zip")) {
            float[][] refs = new float[15][];
            int repeated = 0, mixed = 0;
            for (int i = 0; i < 15; i++) {
                refs[i] = v.reference(image(zip, i + 1, "normal"));
                if (pass(
                        v,
                        refs[i],
                        "NENMNSNEN",
                        Collections.nCopies(13, image(zip, i + 1, "happy")))) repeated++;
                List<byte[]> frames = new ArrayList<>();
                for (String k :
                        "noglasses sleepy sad surprised leftlight happy rightlight wink glasses"
                                .split(" ")) frames.add(image(zip, i + 1, k));
                // Try simulated transitions between still images as well as the original poses.
                for (int j = 7; j >= 1; j -= 2) {
                    Mat a = Vision.decode(frames.get(j - 1));
                    Mat b = Vision.decode(frames.get(j));
                    try {
                        Core.addWeighted(a, .5, b, .5, 0, a);
                        frames.add(j, Benchmark.jpeg(a));
                    } finally {
                        a.release();
                        b.release();
                    }
                }
                if (pass(v, refs[i], "NENMNSNEN", frames)) mixed++;
            }
            run.attacks.put("repeated", new Baseline.Attack(15, repeated));
            run.attacks.put("mixed", new Baseline.Attack(15, mixed));
            System.out.println("Repeated " + repeated + "/15 mixed " + mixed + "/15");
            for (String kind :
                    "glasses noglasses centerlight leftlight rightlight happy sleepy surprised sad wink dark bright"
                            .split(" ")) {
                int total = 0, correct = 0, wrong = 0;
                for (int i = 0; i < 15; i++) {
                    byte[] data = image(zip, i + 1, kind);
                    if (data == null
                            || Arrays.equals(
                                    image(zip, i + 1, "normal"),
                                    kind.equals("dark") || kind.equals("bright")
                                            ? image(zip, i + 1, "sad")
                                            : data)) continue;
                    total++;
                    var probe = v.candidate(data);
                    if (probe != null)
                        for (int j = 0; j < 15; j++)
                            if (Vision.dot(probe, refs[j]) > Vision.MATCH) {
                                if (i == j) correct++;
                                else wrong++;
                            }
                }
                run.comparisons.put("yale_" + kind,
                        new Baseline.Result(total, total - correct, total * 14, wrong));
                System.out.printf("%s %d/%d false accepts %d%n", kind, correct, total, wrong);
            }
            // The bundled macOS OpenCV backend does not decode this MP4. Decode only this offline
            // fixture.
            var clip =
                    new ProcessBuilder(
                                    "ffmpeg",
                                    "-nostdin",
                                    "-loglevel",
                                    "error",
                                    "-i",
                                    "output/pilot/avatar.mp4",
                                    "-vf",
                                    "scale=512:512",
                                    "-pix_fmt",
                                    "bgr24",
                                    "-f",
                                    "rawvideo",
                                    "pipe:1")
                            .redirectError(ProcessBuilder.Redirect.INHERIT)
                            .start();
            Mat frame = new Mat(512, 512, CvType.CV_8UC3);
            var video = new ArrayList<byte[]>();
            try (var frames = clip.getInputStream()) {
                byte[] buf = new byte[512 * 512 * 3];
                while (frames.readNBytes(buf, 0, buf.length) == buf.length) {
                    frame.put(0, 0, buf);
                    video.add(Benchmark.jpeg(frame));
                }
                if (clip.waitFor() != 0) throw new IllegalStateException("FFmpeg failed");
            } finally {
                frame.release();
                if (clip.isAlive()) clip.destroyForcibly();
            }
            if (video.size() < 14) throw new IllegalStateException("Video decoding unavailable");
            List<byte[]> samples = new ArrayList<>();
            for (int i = 0; i < 13; i++) samples.add(video.get(1 + (video.size() - 2) * i / 12));
            float[] ref = v.reference(video.getFirst());
            int accepted = 0;
            for (int i = 0; i < 81; i++) {
                var poses = new StringBuilder("N");
                for (int j = i; poses.length() < 9; j /= 3)
                    poses.append("EMS".charAt(j % 3)).append('N');
                if (pass(v, ref, poses.toString(), samples)) accepted++;
            }
            run.attacks.put("single_clip", new Baseline.Attack(81, accepted));
            System.out.printf("Single clip replay %d/81%n", accepted);
        }
    }
}
