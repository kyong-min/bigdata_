package server;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ServerMain {
    private static final Logger LOGGER = Logger.getLogger(ServerMain.class.getName());
    private static final int PORT = 1099;
    
    public static void main(String[] args) {
        try {
            // RMI 보안 매니저 설정 (필요시만 사용)
            // if (System.getSecurityManager() == null) {
            //     System.setSecurityManager(new SecurityManager());
            // }
            
            // RMI 서비스 객체 생성 및 등록
            AuthServiceImpl authService = new AuthServiceImpl();
            Registry registry = LocateRegistry.createRegistry(PORT);
            registry.rebind("AuthService", authService);
            
            LOGGER.info("Server is ready");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Server exception", e);
        }
    }
}
   