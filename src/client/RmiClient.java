package client;

import interface_.AuthService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.NotBoundException;
import java.rmi.registry.LocateRegistry;
import java.util.logging.Level;
import java.util.logging.Logger;

public class RmiClient {
    private static final Logger LOGGER = Logger.getLogger(RmiClient.class.getName());

    public static void main(String[] args) {
        System.exit(run(args));
    }

    private static int run(String[] args) {
        if (args.length != 2 || !args[0].matches("[A-Za-z0-9_-]{1,20}")) {
            System.err.println("Usage: client.RmiClient <employee_id> <image_path>");
            return 2;
        }
        try {
            Path path = Path.of(args[1]);
            if (!Files.isRegularFile(path)) {
                throw new IOException("일반 이미지 파일을 지정하세요.");
            }
            byte[] image;
            try (var input = Files.newInputStream(path)) {
                image = input.readNBytes(AuthService.MAX_IMAGE_BYTES + 1);
            }
            if (image.length == 0 || image.length > AuthService.MAX_IMAGE_BYTES) {
                throw new IOException("이미지 크기는 1바이트에서 5 MiB 사이여야 합니다.");
            }

            var registry = LocateRegistry.getRegistry(AuthService.HOST, AuthService.REGISTRY_PORT);
            var service = (AuthService) registry.lookup(AuthService.BINDING);
            boolean authenticated = service.authenticateFace(args[0], image);
            LOGGER.info(authenticated ? "얼굴 인증 성공" : "얼굴 인증 거절");
            return authenticated ? 0 : 1;
        } catch (IOException | NotBoundException | IllegalArgumentException e) {
            LOGGER.log(Level.SEVERE, "인증 요청을 완료할 수 없습니다.", e);
            return 2;
        }
    }
}
