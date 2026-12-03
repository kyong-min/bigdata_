package client;

import interface_.AuthService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.Naming;
import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.util.logging.Level;
import java.util.logging.Logger;

public class RmiClient {
    private static final Logger LOGGER = Logger.getLogger(RmiClient.class.getName());

    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: client.RmiClient <employee_id> <image_path>");
            return;
        }
        String empId = args[0];
        Path imagePath = Path.of(args[1]);

        try {
            AuthService authService = (AuthService) Naming.lookup("rmi://localhost:1099/AuthService");
            LOGGER.info("RMI 서비스에 연결되었습니다.");

            if (!Files.exists(imagePath)) {
                LOGGER.severe("이미지 파일이 존재하지 않습니다: " + imagePath.toAbsolutePath());
                return;
            }

            byte[] imageData = Files.readAllBytes(imagePath);
            LOGGER.info("이미지 파일 로드 완료: " + imagePath.toAbsolutePath());

            boolean isAuthenticated = authService.authenticateFace(empId, imageData);
            LOGGER.info(isAuthenticated ? "✅ 얼굴 인증 성공!" : "❌ 얼굴 인증 실패!");

        } catch (NotBoundException e) {
            LOGGER.log(Level.SEVERE, "RMI 바인딩 실패 - 서비스 이름 확인 필요", e);
        } catch (RemoteException e) {
            LOGGER.log(Level.SEVERE, "RMI 통신 오류 발생", e);
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, "파일 입출력 오류 발생", e);
        }
    }
}

