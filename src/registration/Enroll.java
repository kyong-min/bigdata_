package registration;

import util.Events;
import util.Events.Code;

import static registration.Transport.JSON;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.*;

import face.*;

import org.opencv.core.*;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;
import org.opencv.videoio.VideoCapture;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.*;

public final class Enroll {
    private static <T> T ui(Callable<T> call) throws Exception {
        var task = new FutureTask<>(call);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static JsonObject call(String action, byte[] body, String ticket) throws Exception {
        Transport.requireAdmin();
        if (System.getenv().keySet().stream().anyMatch(k -> k.startsWith("FACE_REGISTRY_")))
            throw new SecurityException();
        var resp = Transport.call(action, Filesafe.secret("REG_API_TOKEN_FILE"), ticket, body);
        if (resp.statusCode() != 200)
            throw new Events.ApiFailure(resp.headers().firstValue("X-Request-ID").orElse(null),
                    resp.statusCode());
        return JsonParser.parseString(resp.body()).getAsJsonObject();
    }

    private static byte[] capture(Vision engine, String poses, String id) throws Exception {
        if (!poses.matches("N([ESM]N){4}")) throw new SecurityException();
        var cancelled = new AtomicBoolean();
        var label = ui(() -> new JLabel("", SwingConstants.CENTER));
        var hint = ui(JLabel::new);
        var dialog =
                ui(
                        () -> {
                            var window = new JDialog((java.awt.Frame) null, "사원 등록 · " + id, false);
                            var stop = new JButton("취소");
                            stop.addActionListener(e -> window.dispose());
                            window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
                            window.addWindowListener(
                                    new java.awt.event.WindowAdapter() {
                                        public void windowClosed(java.awt.event.WindowEvent e) {
                                            cancelled.set(true);
                                        }
                                    });
                            window.add(hint, "North");
                            window.add(label);
                            window.add(stop, "South");
                            window.setSize(760, 630);
                            window.setLocationRelativeTo(null);
                            window.setVisible(true);
                            return window;
                        });
        var camera = new VideoCapture(0);
        var raw = new Mat();
        var frame = new Mat();
        var preview = new MatOfByte();
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        var sequence = engine.new Sequence(null);
        long deadline = System.nanoTime() + 45_000_000_000L,
                ready = System.nanoTime() + 1_000_000_000L;
        String advise = "";
        try {
            for (int i = 0; i < 9; ) {
                if (cancelled.get() || System.nanoTime() >= deadline)
                    throw new CancellationException();
                if (!camera.read(raw) || raw.empty()) throw new IOException("Camera failure");
                double scale = Math.min(1., 720. / Math.max(raw.rows(), raw.cols()));
                Imgproc.resize(raw, frame, new Size(), scale, scale);
                char pose = poses.charAt(i);
                String text =
                        (i + 1)
                                + " / 9   "
                                + switch (pose) {
                                    case 'E' -> "두 눈을 감고 소리가 나면 뜨세요";
                                    case 'M' -> "입을 벌리세요";
                                    case 'S' -> "입을 다물고 웃으세요";
                                    default -> "눈을 뜨고 무표정으로 정면을 보세요";
                                }
                                + "    "
                                + advise;
                Imgcodecs.imencode(".jpg", frame, preview);
                var icon = new ImageIcon(preview.toArray());
                ui(
                        () -> {
                            label.setIcon(icon);
                            hint.setText(text);
                            return null;
                        });
                if (System.nanoTime() < ready) continue;
                advise = sequence.accept(frame, pose);
                if (advise != null) {
                    if (advise.equals("동일인 확인 실패") || advise.equals("반복 영상 감지"))
                        throw new SecurityException();
                    continue;
                }
                if (i++ == 0) {
                    out.writeShort(frame.rows());
                    out.writeShort(frame.cols());
                }
                byte[] data = new byte[(int) frame.total() * 3];
                frame.get(0, 0, data);
                out.write(data);
                java.awt.Toolkit.getDefaultToolkit().beep();
                ready = System.nanoTime() + 650_000_000L;
                advise = "";
            }
            if (cancelled.get() || System.nanoTime() >= deadline) throw new CancellationException();
            return bytes.toByteArray();
        } finally {
            camera.release();
            raw.release();
            frame.release();
            preview.release();
            SwingUtilities.invokeLater(dialog::dispose);
        }
    }

    static Map<String, String> local() throws Exception {
        var result = new TreeMap<String, String>();
        try (var files = Files.newDirectoryStream(Filesafe.DATA)) {
            for (var file : files) {
                String name = file.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).endsWith(".jpg"))
                    throw new IOException("Legacy photo");
                if (!name.toLowerCase(Locale.ROOT).endsWith(".face")) continue;
                String id = name.substring(0, name.length() - 5);
                result.put(id, Filesafe.hash(Filesafe.decrypt(id)));
            }
        }
        return result;
    }

    static boolean review(
            String emp,
            byte[] jpeg,
            String other,
            String branch,
            double score,
            byte[] photo,
            int i,
            int n)
            throws Exception {
        String[] fields = {
            emp,
            other,
            String.format(Locale.ROOT, "%.4f", score),
            "" + i,
            "" + n,
            score >= Vision.MATCH ? "1" : "0",
            branch
        };
        return ui(() -> DuplicateReview.show(fields, jpeg, photo));
    }

    static void publish(String id, JsonObject result, byte[] jpeg) throws Exception {
        var reviewed = new ArrayList<String>();
        var reviews = result.getAsJsonArray("reviews");
        for (var item : reviews) {
            var r = item.getAsJsonObject();
            String other = r.get("employee").getAsString();
            if (!review(
                    id,
                    jpeg,
                    other,
                    r.get("branch").getAsString(),
                    r.get("score").getAsDouble(),
                    Base64.getDecoder().decode(r.get("photo").getAsString()),
                    reviewed.size() + 1,
                    reviews.size())) throw new CancellationException();
            reviewed.add(other);
        }
        try (var channel = lockFile();
                var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Registration busy");
            var local = local();
            byte[] request =
                    JSON.toJson(
                                    Map.of(
                                            "local",
                                            local,
                                            "badge",
                                            true,
                                            "clear",
                                            true,
                                            "reviewed",
                                            reviewed))
                            .getBytes(UTF_8);
            Filesafe.publish(
                    id,
                    jpeg,
                    () -> {
                        if (!local.equals(local())
                                || !new JsonPrimitive(true)
                                        .equals(
                                                call(
                                                                "commit",
                                                                request,
                                                                result.get("token").getAsString())
                                                        .get("saved")))
                            throw new SecurityException();
                        Transport.requireAdmin();
                    });
        }
    }

    static FileChannel lockFile() throws IOException {
        if (Files.isSymbolicLink(Filesafe.DATA)) throw new IOException();
        return FileChannel.open(
                Filesafe.DATA.resolve(".enrollment.lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS);
    }

    public static void main(String[] args) {
        Events.cli(Code.ENROLL, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Enroll EMPLOYEE_ID");
        String id = args[0];
        Transport.requireAdmin();
        Filesafe.key(Filesafe.localKey());
        if (Files.exists(Filesafe.photo(id), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("기존 등록 사번");
        Files.createDirectories(Filesafe.DATA);
        try (var engine = new Vision()) {
            var start = call("start", id.getBytes(UTF_8), "");
            String[] employee = JSON.fromJson(start.get("employee"), String[].class);
            if (!id.equals(employee[0])) throw new SecurityException();
            byte[] frames = capture(engine, start.get("poses").getAsString(), id);
            var result = call("review", frames, start.get("token").getAsString());
            byte[] jpeg = Base64.getDecoder().decode(result.get("jpeg").getAsString());
            if (!ui(() -> EnrollmentReview.show(employee, jpeg))) throw new CancellationException();
            publish(id, result, jpeg);
            ui(
                    () -> {
                        JOptionPane.showMessageDialog(null, "등록 완료");
                        return null;
                    });
        } catch (CancellationException cancelled) {
            System.out.println("등록 취소");
        }
    }
}
