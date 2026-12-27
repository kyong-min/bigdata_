package test;

import interface_.AuthService;
import interface_.RmiClientSockets;
import server.ServerMain;
import util.LockoutManager;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.rmi.MarshalException;
import java.rmi.RemoteException;
import java.rmi.UnmarshalException;
import java.rmi.registry.LocateRegistry;
import java.util.Collections;
import javax.imageio.ImageIO;

public class AuthInputValidationTest {
    private static int passed;
    private static int failed;

    private static byte[] packet(byte[] jpeg) {
        var data = java.nio.ByteBuffer.allocate((4 + jpeg.length) * AuthService.SAMPLES);
        for (int i = 0; i < AuthService.SAMPLES; i++) data.putInt(jpeg.length).put(jpeg);
        return data.array();
    }

    public static void main(String[] args) throws Exception {
        if (System.getenv("EMPLOYEE_DB_PASSWORD") == null && System.getenv("EMPLOYEE_DB_PASSWORD_FILE") == null) {
            try (var unexpected = ServerMain.start()) {
                throw new AssertionError("Started without DB configuration");
            } catch (IllegalStateException expected) {
                if (!expected.getMessage().contains("DB 비밀번호")) throw expected;
                System.out.println("PASS startup refused without DB credentials");
                return;
            }
        }
        if (!System.getenv().getOrDefault("EMPLOYEE_DB_URL", "").matches(
                "jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/auth_lockout_test")) {
            throw new IllegalArgumentException("Use isolated auth_lockout_test database.");
        }
        var server = ServerMain.start();
        try (server) {
            AuthService remote = (AuthService) LocateRegistry.getRegistry(
                    AuthService.HOST, AuthService.REGISTRY_PORT, new RmiClientSockets())
                    .lookup(AuthService.BINDING);
            byte[] jpeg = jpeg(32);
            check("01 invalid employee IDs", () -> remote.beginChallenge(null) == null
                    && remote.beginChallenge("id space") == null
                    && remote.beginChallenge("a".repeat(21)) == null);
            String used = remote.beginChallenge("emp01");
            check("single photo and spent token rejected", () ->
                    !remote.verifyChallenge(used, jpeg) && !remote.verifyChallenge(used, packet(jpeg)));
            check("02 null and empty images", () -> !remote.verifyChallenge(remote.beginChallenge("emp01"), null)
                    && !remote.verifyChallenge(remote.beginChallenge("emp01"), new byte[0]));
            check("03 non-JPEG images", () -> !remote.verifyChallenge(remote.beginChallenge("emp01"), new byte[]{1, 2, 3}));
            check("04 incomplete JPEG header", () -> !remote.verifyChallenge(remote.beginChallenge("emp01"),
                    new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff}));
            check("05 JPEG exceeds dimension limit", () -> !remote.verifyChallenge(remote.beginChallenge("emp01"), packet(jpeg(AuthService.MAX_IMAGE_DIMENSION + 1))));
            check("06 oversized RMI array refused during unmarshalling", () -> {
                int limit = AuthService.MAX_IMAGE_BYTES;
                if (remote.verifyChallenge(remote.beginChallenge("emp01"), new byte[limit])) {
                    return false;
                }
                try {
                    remote.verifyChallenge(remote.beginChallenge("emp01"), new byte[limit + 1]);
                    return false;
                } catch (RemoteException e) {
                    boolean rejected = e instanceof UnmarshalException
                            || e.getCause() instanceof UnmarshalException
                            || (e instanceof MarshalException && e.getCause() instanceof SocketException);
                    return rejected && !remote.verifyChallenge(remote.beginChallenge("emp01"), null);
                }
            });
            check("07 access history absent from remote API", () ->
                    java.util.Arrays.stream(AuthService.class.getMethods()).noneMatch(method -> method.getName().equals("getRecentAccess")));
            check("08 registry listens on loopback and client sockets have a read timeout", () -> {
                try (Socket listener = new RmiClientSockets().createSocket(AuthService.HOST, AuthService.REGISTRY_PORT)) {
                    if (!listener.isConnected() || listener.getSoTimeout() <= 0) {
                        return false;
                    }
                }
                for (var network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    for (InetAddress address : Collections.list(network.getInetAddresses())) {
                        if (address.isLoopbackAddress() || !(address instanceof Inet4Address)) {
                            continue;
                        }
                        try (Socket peer = new Socket()) {
                            peer.connect(new InetSocketAddress(address, AuthService.REGISTRY_PORT), 500);
                            return false;
                        } catch (java.net.ConnectException expected) {
                            // The registry has no listener on this address.
                        }
                    }
                }
                return true;
            });
            check("09 failed attempts lock only the affected employee", () -> {
                var state = LockoutManager.EMPTY;
                for (int i = 1; i <= 4; i++) state = state.afterAttempt(i, false);
                return !state.isLocked(5) && state.afterAttempt(5, false).isLocked(5)
                        && !LockoutManager.EMPTY.isLocked(5)
                        && state.afterAttempt(5, true).equals(LockoutManager.EMPTY);
            });
            check("missing enrollment returns only a traceable service error", () -> {
                try {
                    remote.verifyChallenge(remote.beginChallenge("demo02"), packet(jpeg));
                    return false;
                } catch (RemoteException failure) {
                    String trace = util.Events.clientFailure(failure);
                    return failure.getMessage().contains("FRACS incident " + trace)
                            && !failure.getMessage().contains("demo02")
                            && !failure.getMessage().contains("ReferenceUnavailable");
                }
            });
            check("10 valid packet for unknown employee is rejected", () ->
                    !remote.verifyChallenge(remote.beginChallenge("unknownProbe"), packet(jpeg)));
        }
        check("11 server can stop and restart on the same port", () -> {
            var restarted = ServerMain.start();
            try (restarted) {
                var registry = LocateRegistry.getRegistry(
                    AuthService.HOST, AuthService.REGISTRY_PORT, new RmiClientSockets());
                return registry.lookup(AuthService.BINDING) instanceof AuthService;
            }
        });
        check("12 rolling lockout expires at its deadline", () -> {
            var state = LockoutManager.EMPTY;
            for (int i = 1; i <= 4; i++) state = state.afterAttempt(i, false);
            long now = 1 + LockoutManager.WINDOW;
            state = state.afterAttempt(now, false);
            if (state.isLocked(now)) return false;
            state = state.afterAttempt(now, false);
            long end = now + LockoutManager.DURATION;
            return state.isLocked(end - 1) && !state.isLocked(end)
                    && state.afterAttempt(end - 1, true).equals(state)
                    && state.afterAttempt(end, false).second() == 0;
        });
        System.out.printf("%d passed / %d failed%n", passed, failed);
        if (failed != 0) {
            System.exit(1);
        }
    }

    private static byte[] jpeg(int width) throws Exception {
        var image = new BufferedImage(width, 32, BufferedImage.TYPE_INT_RGB);
        var bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "jpeg", bytes)) {
            throw new IllegalStateException("JPEG writer unavailable");
        }
        return bytes.toByteArray();
    }

    private static void check(String name, Check check) {
        try {
            if (check.run()) {
                passed++;
                System.out.println("PASS " + name);
                return;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        failed++;
        System.out.println("FAIL " + name);
    }

    @FunctionalInterface
    private interface Check {
        boolean run() throws Exception;
    }
}
