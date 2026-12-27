package client;

import util.Events;
import util.Events.Code;

import interface_.AuthService;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.videoio.VideoCapture;
import util.AuthInput;
import face.NativeLibraries;
import face.CaptureGuide;

import javax.swing.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import org.opencv.imgproc.Imgproc;
import org.opencv.core.Size;
import java.awt.EventQueue;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

public class ClientMain {

    public static void main(String[] args) {
        Events.cli(Code.CLIENT_START, () -> run(args));
    }

    public static void run(String[] args) throws Exception {
        if (args.length != 0) throw new IllegalArgumentException("파일 인증은 지원하지 않습니다.");
        try {
            runAuthentication();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record Request(String employeeId, CapturePace pace) {}

    private static Request request() {
        var id = new JTextField(18);
        var relaxed = new JCheckBox("천천히 촬영 (최소 15초)");
        Object[] form = {"사원번호", id, "표정을 천천히 바꿔 주세요. 중간 소리 후 동작을 끝까지 해주세요.",
                "눈을 감고 3초가 지나도 소리가 없으면 눈을 뜨고 안내를 확인하세요.",
                "동작 후에는 눈을 뜨고 무표정으로 돌아오세요.", relaxed};
        id.addAncestorListener(new javax.swing.event.AncestorListener() {
            public void ancestorAdded(javax.swing.event.AncestorEvent event) {
                EventQueue.invokeLater(id::requestFocusInWindow);
            }
            public void ancestorRemoved(javax.swing.event.AncestorEvent event) {}
            public void ancestorMoved(javax.swing.event.AncestorEvent event) {}
        });
        int result = JOptionPane.showOptionDialog(null, form, "얼굴 인증 · 동작을 따라 하면 자동 촬영 · 13장",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null,
                new String[]{"촬영 시작", "취소"}, "촬영 시작");
        if (result != 0) return null;
        return new Request(id.getText().trim(), relaxed.isSelected() ? CapturePace.RELAXED : CapturePace.STANDARD);
    }

    private static void runAuthentication() throws Exception {
        Request request = onEventThread(ClientMain::request);
        if (request == null) return;
        String employeeId = request.employeeId();
        if (!AuthInput.isValidEmployeeId(employeeId)) {
            showMessage("올바른 사원번호를 입력하세요.");
            return;
        }

        AuthService authService;
        try {
            authService = AuthClientConnection.connect();
        } catch (RemoteException | NotBoundException e) {
            Events.warn(Code.CLIENT_CONNECT, e);
            showMessage("인증 서버에 연결할 수 없습니다.");
            return;
        }

        long started = System.nanoTime();
        String token;
        byte[] image;
        try {
            NativeLibraries.loadOpenCv();
            CaptureGuide guide;
            try {
                guide = new CaptureGuide();
            } catch (Exception | LinkageError failure) {
                Events.error(Code.CLIENT_NATIVE, failure);
                showMessage("얼굴 검사 모델을 준비하지 못했습니다. 관리자에게 문의하세요.");
                return;
            }
            try (guide) {
                long start = System.nanoTime();
                token = authService.beginChallenge(employeeId);
                if (token == null || !token.matches("[a-f0-9-]{36}:N([EMS]N){4}")) {
                    showMessage("인증을 시작할 수 없습니다. 잠시 후 다시 시도하세요.");
                    return;
                }
                image = captureSequence(face.Motion.steps(token.substring(37)), request.pace(), guide, start);
            }
        } catch (CaptureTimeout timeout) {
            showMessage("촬영 시간이 끝났습니다. 조명과 위치를 확인하고 다시 시작하세요.");
            return;
        } catch (CancellationException cancelled) {
            return;
        } catch (RemoteException e) {
            Events.warn(Code.CLIENT_CONNECT, e);
            showMessage("인증 서버에 연결할 수 없습니다.");
            return;
        } catch (UnsatisfiedLinkError e) {
            Events.error(Code.CLIENT_NATIVE, e);
            showMessage("OpenCV 네이티브 라이브러리를 로드할 수 없습니다.");
            return;
        } catch (RuntimeException e) {
            Events.warn(Code.CLIENT_CAPTURE, e);
            showMessage("웹캠 촬영에 실패했습니다. 카메라 연결과 해상도 설정을 확인하세요.");
            return;
        }

        if (!AuthInput.isValidImageSize(image.length)) {
            showMessage("촬영 이미지가 비어 있거나 5 MiB를 초과합니다.");
            return;
        }
        try {
            long submitted = System.nanoTime();
            boolean authenticated = authService.verifyChallenge(token, image);
            long finished = System.nanoTime();
            Events.timing(request.pace() == CapturePace.RELAXED,
                    (submitted - started) / 1_000_000, (finished - submitted) / 1_000_000);
            showMessage(authenticated ? "인증 성공! 출입이 허용되었습니다." : "인증 실패! 출입이 거부되었습니다.");
        } catch (RemoteException e) {
            String trace = Events.clientFailure(e);
            showMessage("인증 요청을 완료할 수 없습니다. 잠시 후 다시 시도하세요.\n문의 번호 " + trace);
        }
    }

    private static void showMessage(String message) throws Exception {
        onEventThread(() -> {
            JOptionPane.showMessageDialog(null, message);
            return null;
        });
    }

    private static <T> T onEventThread(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        EventQueue.invokeAndWait(task);
        return task.get();
    }

    static final class CaptureTimeout extends RuntimeException {}

    static int remaining(long elapsed) {
        long left = 30_000_000_000L - elapsed;
        if (left <= 0) throw new CaptureTimeout();
        return (int) ((left + 999_999_999L) / 1_000_000_000L);
    }

    static java.awt.image.BufferedImage previewImage(Mat frame) {
        Mat small = new Mat();
        try {
            if (frame.rows() > 510) {
                double ratio = 510.0 / frame.rows();
                Imgproc.resize(frame, small, new Size(), ratio, ratio, Imgproc.INTER_AREA);
                frame = small;
            }
            // Swing owns a snapshot. Never share the camera's mutable native buffer.
            var snapshot = new java.awt.image.BufferedImage(frame.cols(), frame.rows(),
                    java.awt.image.BufferedImage.TYPE_3BYTE_BGR);
            byte[] data = ((java.awt.image.DataBufferByte) snapshot.getRaster().getDataBuffer()).getData();
            if (frame.get(0, 0, data) != data.length) throw new IllegalStateException("미리보기 변환 실패");
            return snapshot;
        } finally {
            small.release();
        }
    }

    private static byte[] captureSequence(String poses, CapturePace pace, CaptureGuide guide,
            long start) throws Exception {
        VideoCapture camera = new VideoCapture(0);
        Mat frame = new Mat();
        Mat scaled = new Mat();
        MatOfByte image = new MatOfByte();
        JDialog dialog = onEventThread(() -> new JDialog());
        JLabel label = onEventThread(() -> new JLabel("", JLabel.CENTER));
        JLabel preview = onEventThread(() -> new JLabel("", JLabel.CENTER));
        JLabel hint = onEventThread(() -> new JLabel("", JLabel.CENTER));
        var cancelled = new AtomicBoolean();
        var previewPending = new AtomicBoolean();
        var packet = new ByteArrayOutputStream();
        var output = new DataOutputStream(packet);
        try {
            if (!camera.isOpened()) throw new IllegalStateException("웹캠 연결 실패");
            onEventThread(() -> {
                dialog.addWindowListener(new WindowAdapter() {
                    @Override public void windowClosing(WindowEvent e) { cancelled.set(true); }
                });
                dialog.setTitle("얼굴 인증");
                dialog.add(label, "North");
                label.setFont(label.getFont().deriveFont(21f));
                dialog.add(preview);
                var controls = new JPanel(new java.awt.BorderLayout());
                hint.setFont(hint.getFont().deriveFont(17f));
                controls.add(hint);
                var stop = new JButton("촬영 취소");
                stop.addActionListener(e -> { cancelled.set(true); dialog.dispose(); });
                controls.add(stop, "South");
                dialog.add(controls, "South");
                dialog.setSize(760, 650);
                dialog.setLocationRelativeTo(null);
                dialog.setVisible(true);
                return null;
            });
            for (int i = 0; i < poses.length(); i++) {
                char pose = poses.charAt(i);
                String prompt = (i + 1) + " / " + poses.length() + "   " + CaptureGuide.instruction(pose);
                onEventThread(() -> {
                    label.setText(prompt);
                    hint.setText("표정을 확인하고 있습니다");
                    return null;
                });
                pace.capture(i, pose, eligible -> {
                    if (cancelled.get()) throw new CancellationException();
                    remaining(System.nanoTime() - start);
                    if (!camera.read(frame) || frame.empty()) throw new IllegalStateException("촬영 실패");
                    double scale = Math.min(1.0, (double) AuthService.MAX_IMAGE_DIMENSION / Math.max(frame.cols(), frame.rows()));
                    Mat current = frame;
                    if (scale < 1.0) {
                        Imgproc.resize(frame, scaled, new Size(), scale, scale, Imgproc.INTER_AREA);
                        current = scaled;
                    }
                    String advice;
                    if (eligible) {
                        if (!Imgcodecs.imencode(".jpg", current, image))
                            throw new IllegalStateException("JPEG 변환 실패");
                        Mat decoded = Imgcodecs.imdecode(image, Imgcodecs.IMREAD_COLOR);
                        try {
                            advice = guide.inspect(decoded, pose);
                        } finally {
                            decoded.release();
                        }
                    } else {
                        // Feedback only. The selected frame must pass again as the actual JPEG.
                        advice = guide.inspect(current, pose);
                    }
                    int seconds = remaining(System.nanoTime() - start);
                    // Keep at most one preview queued if the Swing thread falls behind.
                    if (!previewPending.compareAndSet(false, true)) return advice == null;
                    var snapshot = previewImage(current);
                    EventQueue.invokeLater(() -> {
                        previewPending.set(false);
                        if (cancelled.get()) return;
                        preview.setIcon(new ImageIcon(snapshot));
                        hint.setForeground(advice == null ? new java.awt.Color(0, 120, 75)
                                : new java.awt.Color(175, 70, 0));
                        hint.setText((advice == null ? "좋아요. 그대로 유지하세요" : advice)
                                + "    ·    남은 시간 " + seconds + "초");
                    });
                    return advice == null;
                });
                byte[] jpeg = image.toArray();
                if (packet.size() + 4 + jpeg.length > AuthService.MAX_IMAGE_BYTES)
                    throw new IllegalStateException("촬영 용량 초과");
                guide.commitFrame();
                output.writeInt(jpeg.length);
                output.write(jpeg);
                java.awt.Toolkit.getDefaultToolkit().beep();
            }
            if (cancelled.get()) throw new CancellationException();
            remaining(System.nanoTime() - start);
            return packet.toByteArray();
        } finally {
            image.release();
            scaled.release();
            frame.release();
            camera.release();
            EventQueue.invokeLater(dialog::dispose);
        }
    }
}
