package client;

import interface_.AuthService;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.videoio.VideoCapture;
import util.AuthInput;

import javax.swing.*;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import org.opencv.imgproc.Imgproc;
import org.opencv.core.Size;
import java.awt.EventQueue;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ClientMain {
    private static final Logger LOGGER = Logger.getLogger(ClientMain.class.getName());

    public static void main(String[] args) throws Exception {
        try {
            runAuthentication();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void runAuthentication() throws Exception {
        String employeeId = onEventThread(() -> JOptionPane.showInputDialog("사원번호를 입력하세요:"));
        if (employeeId == null) {
            return;
        }
        employeeId = employeeId.trim();
        if (!AuthInput.isValidEmployeeId(employeeId)) {
            showMessage("올바른 사원번호를 입력하세요.");
            return;
        }

        AuthService authService;
        try {
            authService = AuthClientConnection.connect();
        } catch (RemoteException | NotBoundException e) {
            LOGGER.log(Level.WARNING, "인증 서버에 연결하지 못했습니다.", e);
            showMessage("인증 서버에 연결할 수 없습니다.");
            return;
        }

        showMessage("정면을 보고 안내에 따라 표정을 유지하세요. 안내가 바뀔 때마다 자동 촬영합니다.");
        long started = System.nanoTime();
        String token;
        byte[] image;
        try {
            System.loadLibrary(Core.NATIVE_LIBRARY_NAME);
            token = authService.beginChallenge(employeeId);
            if (token == null || !token.matches("[a-f0-9-]{36}:N([EMS]N){4}")) {
                showMessage("인증을 시작할 수 없습니다. 잠시 후 다시 시도하세요.");
                return;
            }
            image = captureSequence(token.substring(37));
        } catch (RemoteException e) {
            showMessage("인증 서버에 연결할 수 없습니다.");
            return;
        } catch (UnsatisfiedLinkError e) {
            LOGGER.log(Level.SEVERE, "OpenCV 로드 실패", e);
            showMessage("OpenCV 네이티브 라이브러리를 로드할 수 없습니다.");
            return;
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "웹캠 촬영 실패", e);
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
            LOGGER.info("Authentication timing (ms) captureAndSetup=" + (submitted - started) / 1_000_000
                    + " serverRoundTrip=" + (finished - submitted) / 1_000_000
                    + " total=" + (finished - started) / 1_000_000);
            showMessage(authenticated ? "인증 성공! 출입이 허용되었습니다." : "인증 실패! 출입이 거부되었습니다.");
        } catch (RemoteException e) {
            LOGGER.log(Level.WARNING, "인증 서버가 요청을 완료하지 못했습니다.", e);
            showMessage("인증 요청을 완료할 수 없습니다. 잠시 후 다시 시도하세요.");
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

    private static byte[] captureSequence(String poses) throws Exception {
        VideoCapture camera = new VideoCapture(0);
        Mat frame = new Mat();
        Mat scaled = new Mat();
        MatOfByte image = new MatOfByte();
        JDialog dialog = onEventThread(() -> new JDialog());
        JLabel label = onEventThread(() -> new JLabel("", JLabel.CENTER));
        var packet = new ByteArrayOutputStream();
        var output = new DataOutputStream(packet);
        try {
            if (!camera.isOpened()) throw new IllegalStateException("웹캠 연결 실패");
            onEventThread(() -> {
                dialog.add(label);
                label.setFont(label.getFont().deriveFont(22f));
                dialog.setSize(560, 160);
                dialog.setLocationRelativeTo(null);
                dialog.setVisible(true);
                return null;
            });
            for (int i = 0; i < poses.length(); i++) {
                String instruction = switch (poses.charAt(i)) {
                    case 'E' -> "두 눈을 감고 소리가 나면 뜨세요";
                    case 'M' -> "눈을 뜨고 입을 크게 벌리세요";
                    case 'S' -> "눈을 뜨고 입을 다문 채 활짝 웃으세요";
                    default -> "눈을 뜨고 입을 다문 무표정";
                };
                String prompt = (i + 1) + " / " + poses.length() + "   " + instruction;
                onEventThread(() -> { label.setText(prompt); return null; });
                long start = System.nanoTime();
                do {
                    if (!onEventThread(dialog::isShowing)) throw new IllegalStateException("촬영 취소");
                    if (!camera.read(frame) || frame.empty()) throw new IllegalStateException("촬영 실패");
                } while (System.nanoTime() - start < 1_700_000_000L);
                double scale = Math.min(1.0, 720.0 / Math.max(frame.cols(), frame.rows()));
                Imgproc.resize(frame, scaled, new Size(), scale, scale, Imgproc.INTER_AREA);
                if (!Imgcodecs.imencode(".jpg", scaled, image)) throw new IllegalStateException("JPEG 변환 실패");
                byte[] jpeg = image.toArray();
                if (packet.size() + 4 + jpeg.length > AuthService.MAX_IMAGE_BYTES)
                    throw new IllegalStateException("촬영 용량 초과");
                output.writeInt(jpeg.length);
                output.write(jpeg);
                java.awt.Toolkit.getDefaultToolkit().beep();
            }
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
