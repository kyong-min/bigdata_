package server;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.UnicastRemoteObject;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ServerMain {
    private static final Logger LOGGER = Logger.getLogger(ServerMain.class.getName());
    private static final int PORT = 1099;
    private static final RMIServerSocketFactory LOOPBACK_SOCKETS = ServerMain::listenLocally;

    private static ServerSocket listenLocally(int port) throws IOException {
        return new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
    }

    public static void start() throws RemoteException {
        System.setProperty("java.rmi.server.hostname", "127.0.0.1");
        Registry registry = LocateRegistry.createRegistry(PORT, null, LOOPBACK_SOCKETS);
        AuthServiceImpl authService = new AuthServiceImpl();
        boolean exported = false;
        try {
            var stub = UnicastRemoteObject.exportObject(
                    authService, 0, null, LOOPBACK_SOCKETS, AuthServiceImpl::filterInput);
            exported = true;
            registry.rebind("AuthService", stub);
            LOGGER.info("Server is ready");
        } catch (RemoteException | RuntimeException e) {
            if (exported) {
                UnicastRemoteObject.unexportObject(authService, true);
            }
            UnicastRemoteObject.unexportObject(registry, true);
            throw e;
        }
    }

    public static void main(String[] args) {
        try {
            start();
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Server exception", e);
        }
    }
}
