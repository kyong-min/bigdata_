package client;

import interface_.AuthService;
import util.AuthInput;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.videoio.VideoCapture;

import javax.swing.JOptionPane;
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

        byte[] image;
        try {
            System.loadLibrary(Core.NATIVE_LIBRARY_NAME);
            image = captureImage();
        } catch (UnsatisfiedLinkError e) {
            LOGGER.log(Level.SEVERE, "OpenCV 로드 실패", e);
            showMessage("OpenCV 네이티브 라이브러리를 로드할 수 없습니다.");
            return;
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, "웹캠 촬영 실패", e);
            showMessage("웹캠 촬영에 실패했습니다. 카메라 연결과 해상도 설정을 확인하세요.");
            return;
        }

        if (image.length == 0 || image.length > AuthService.MAX_IMAGE_BYTES) {
            showMessage("촬영 이미지가 비어 있거나 5 MiB를 초과합니다.");
            return;
        }
        try {
            boolean authenticated = authService.authenticateFace(employeeId, image);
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
            if (frame.cols() > AuthService.MAX_IMAGE_DIMENSION || frame.rows() > AuthService.MAX_IMAGE_DIMENSION) {
                throw new IllegalStateException("촬영 이미지 해상도 제한을 초과했습니다.");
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
