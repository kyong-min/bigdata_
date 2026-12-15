package client;

/** Legacy entry point. Still images cannot complete a live challenge. */
public class RmiClient {
    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            System.err.println("파일 인증은 지원하지 않습니다. 인자 없이 웹캠 인증을 실행하세요.");
            System.exit(2);
        }
        ClientMain.main(args);
    }
}
