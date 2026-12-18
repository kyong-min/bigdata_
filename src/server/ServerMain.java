package server;

import interface_.AuthService;
import interface_.RmiClientSockets;
import util.DBUtil;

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
        return start(new DBUtil());
    }

    private static RunningServer start(DBUtil database) throws RemoteException {
        try {
            StartupCheck.verify(database);
            return bind(database);
        } catch (RemoteException | RuntimeException e) {
            database.close();
            throw e;
        }
    }

    private static RunningServer bind(DBUtil database) throws RemoteException {
        System.setProperty("java.rmi.server.hostname", AuthService.HOST);
        var clientSockets = new RmiClientSockets();
        Registry registry = LocateRegistry.createRegistry(
                AuthService.REGISTRY_PORT, clientSockets, LOOPBACK_SOCKETS);
        AuthServiceImpl authService = new AuthServiceImpl(new AccessRepository(database));
        RunningServer server = new RunningServer(registry, authService, database);
        try {
            try {
                authService.matchers.warmUp();
            } catch (IOException e) {
                throw new RemoteException("Cannot start face matcher", e);
            }
            var stub = UnicastRemoteObject.exportObject(
                    authService, 0, clientSockets, LOOPBACK_SOCKETS, AuthServiceImpl::filterInput);
            registry.rebind(AuthService.BINDING, stub);
            server.cleanup.start(database);
            LOGGER.info("Server is ready");
            return server;
        } catch (RemoteException | RuntimeException e) {
            server.close();
            throw e;
        }
    }

    public static final class RunningServer implements AutoCloseable {
        private final Registry registry;
        private final AuthServiceImpl service;
        private final DBUtil database;
        private final RetiredFaces cleanup = new RetiredFaces();

        private RunningServer(Registry registry, AuthServiceImpl service, DBUtil database) {
            this.registry = registry;
            this.service = service;
            this.database = database;
        }

        @Override
        public void close() {
            cleanup.close();
            unexport(registry);
            unexport(service);
            service.matchers.close();
            database.close();
        }

        private static void unexport(Remote remote) {
            try {
                UnicastRemoteObject.unexportObject(remote, true);
            } catch (NoSuchObjectException ignored) {
                // Already unexported or startup stopped before export.
            }
        }
    }

    private static DBUtil promptDatabase() throws Exception {
        var result = new java.util.concurrent.FutureTask<DBUtil>(() -> {
            var input = new javax.swing.JPasswordField(24);
            String user = System.getenv().getOrDefault("EMPLOYEE_DB_USER", "project_user");
            int choice = javax.swing.JOptionPane.showConfirmDialog(null, input,
                    "MySQL " + user + " 비밀번호 (저장하지 않음)", javax.swing.JOptionPane.OK_CANCEL_OPTION);
            char[] secret = input.getPassword();
            input.setText("");
            try {
                if (choice != javax.swing.JOptionPane.OK_OPTION || secret.length == 0)
                    throw new IllegalStateException("DB 로그인 취소");
                return new DBUtil(new String(secret));
            } finally {
                java.util.Arrays.fill(secret, '\0');
            }
        });
        java.awt.EventQueue.invokeAndWait(result);
        return result.get();
    }

    public static void main(String[] args) {
        try {
            var flags = java.util.Arrays.asList(args);
            if (!java.util.Set.of("--check", "--prompt").containsAll(flags))
                throw new IllegalArgumentException("Usage: server.ServerMain [--check] [--prompt]");
            DBUtil database = flags.contains("--prompt") ? promptDatabase() : new DBUtil();
            if (flags.contains("--check")) {
                try (database) {
                    StartupCheck.verify(database);
                    LOGGER.info("시작 전 점검 완료. RMI 서버는 실행하지 않았습니다.");
                }
                return;
            }
            RunningServer server = start(database);
            Runtime.getRuntime().addShutdownHook(new Thread(server::close, "auth-server-shutdown"));
        } catch (IllegalStateException e) {
            LOGGER.severe("서버 시작 중단");
            System.exit(1);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Server exception", e);
            System.exit(1);
        }
    }
}
