package client;

import interface_.AuthService;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.videoio.VideoCapture;

import javax.swing.JOptionPane;
import java.rmi.registry.LocateRegistry;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ClientMain {
    private static final Logger LOGGER = Logger.getLogger(ClientMain.class.getName());

    public static void main(String[] args) {
        try {
            System.loadLibrary(Core.NATIVE_LIBRARY_NAME);
        } catch (UnsatisfiedLinkError e) {
            LOGGER.log(Level.SEVERE, "OpenCV 로드 실패", e);
            JOptionPane.showMessageDialog(null, "OpenCV 네이티브 라이브러리를 로드할 수 없습니다.");
            return;
        }

        try {
            AuthService authService = (AuthService) LocateRegistry.getRegistry(AuthService.HOST, AuthService.REGISTRY_PORT)
                    .lookup(AuthService.BINDING);

            String employeeId = JOptionPane.showInputDialog("사원번호를 입력하세요:");
            if (employeeId == null || employeeId.isBlank()) {
                return;
            }

            employeeId = employeeId.trim();
            if (!employeeId.matches("[A-Za-z0-9_-]{1,20}")) {
                JOptionPane.showMessageDialog(null, "올바른 사원번호를 입력하세요.");
                return;
            }
            byte[] image = captureImage();
            if (image.length > AuthService.MAX_IMAGE_BYTES) {
                JOptionPane.showMessageDialog(null, "촬영 이미지가 5 MiB를 초과합니다.");
                return;
            }
            boolean authenticated = authService.authenticateFace(employeeId, image);
            JOptionPane.showMessageDialog(null, authenticated
                    ? "인증 성공! 출입이 허용되었습니다."
                    : "인증 실패! 출입이 거부되었습니다.");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "클라이언트 오류", e);
            JOptionPane.showMessageDialog(null, "인증을 완료할 수 없습니다. 서버와 웹캠 상태를 확인하세요.");
        }
    }

    private static byte[] captureImage() {
        VideoCapture camera = new VideoCapture(0);
        Mat frame = new Mat();
        MatOfByte image = new MatOfByte();
        try {
            if (!camera.isOpened()) {
                throw new IllegalStateException("웹캠을 열 수 없습니다.");
            }
            // 웹캠 노출·화이트밸런스 안정화를 위해 워밍업 프레임 소비
            for (int i = 0; i < 5; i++) {
                camera.read(frame);
            }
            if (!camera.read(frame) || frame.empty()) {
                throw new IllegalStateException("웹캠 촬영에 실패했습니다.");
            }
            if (!Imgcodecs.imencode(".jpg", frame, image)) {
                throw new IllegalStateException("촬영 이미지 변환에 실패했습니다.");
            }
            return image.toArray();
        } finally {
            image.release();
            frame.release();
            camera.release();
        }
    }
}
