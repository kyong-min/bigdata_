package server;

import interface_.AuthService;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.rmi.NoSuchObjectException;
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.RMIServerSocketFactory;
import java.rmi.server.UnicastRemoteObject;
import java.util.logging.Level;
import java.util.logging.Logger;

public class ServerMain {
    private static final Logger LOGGER = Logger.getLogger(ServerMain.class.getName());
    private static final RMIServerSocketFactory LOOPBACK_SOCKETS = ServerMain::listenLocally;

    private static ServerSocket listenLocally(int port) throws IOException {
        return new ServerSocket(port, 50, InetAddress.getByName(AuthService.HOST));
    }

    public static RunningServer start() throws RemoteException {
        System.setProperty("java.rmi.server.hostname", AuthService.HOST);
        AuthServiceImpl authService = new AuthServiceImpl();
        Registry registry = LocateRegistry.createRegistry(AuthService.REGISTRY_PORT, null, LOOPBACK_SOCKETS);
        RunningServer server = new RunningServer(registry, authService);
        try {
            var stub = UnicastRemoteObject.exportObject(
                    authService, 0, null, LOOPBACK_SOCKETS, AuthServiceImpl::filterInput);
            registry.rebind(AuthService.BINDING, stub);
            LOGGER.info("Server is ready");
            return server;
        } catch (RemoteException | RuntimeException e) {
            server.close();
            throw e;
        }
    }

    public static final class RunningServer implements AutoCloseable {
        private final Registry registry;
        private final AuthService service;

        private RunningServer(Registry registry, AuthService service) {
            this.registry = registry;
            this.service = service;
        }

        @Override
        public void close() {
            unexport(registry);
            unexport(service);
        }

        private static void unexport(Remote remote) {
            try {
                UnicastRemoteObject.unexportObject(remote, true);
            } catch (NoSuchObjectException ignored) {
                // Already unexported or startup stopped before export.
            }
        }
    }

    public static void main(String[] args) {
        try {
            start();
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Server exception", e);
            System.exit(1);
        }
    }
}
