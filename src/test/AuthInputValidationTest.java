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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;

public class AuthInputValidationTest {
    private static int passed;
    private static int failed;

    private static byte[] packet(byte[] jpeg) {
        var data = java.nio.ByteBuffer.allocate((4 + jpeg.length) * AuthService.FRAMES);
        for (int i = 0; i < AuthService.FRAMES; i++) data.putInt(jpeg.length).put(jpeg);
        return data.array();
    }

    public static void main(String[] args) throws Exception {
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
                LockoutManager lockouts = new LockoutManager();
                for (int i = 0; i < LockoutManager.DEFAULT_MAX_FAILURES - 1; i++) {
                    lockouts.recordFailure("emp01");
                }
                if (lockouts.isLocked("emp01")) {
                    return false;
                }
                lockouts.recordFailure("emp01");
                return lockouts.isLocked("emp01") && !lockouts.isLocked("emp02");
            });
            check("10 a valid local request fails closed without a DB", () -> {
                try {
                    remote.verifyChallenge(remote.beginChallenge("emp01"), packet(jpeg));
                    return false;
                } catch (RemoteException e) {
                    return e.getMessage().contains("Face verification or access recording failed.");
                }
            });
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
            AtomicLong now = new AtomicLong();
            var manager = new LockoutManager(2, 100, 200, now::get);
            manager.recordFailure("emp01");

            now.set(TimeUnit.MILLISECONDS.toNanos(100));
            manager.recordFailure("emp01");
            if (manager.isLocked("emp01")) {
                return false;
            }

            now.set(TimeUnit.MILLISECONDS.toNanos(199));
            manager.recordFailure("emp01");
            now.set(TimeUnit.MILLISECONDS.toNanos(398));
            if (!manager.isLocked("emp01")) {
                return false;
            }
            manager.recordFailure("emp01");

            now.set(TimeUnit.MILLISECONDS.toNanos(399));
            if (manager.isLocked("emp01")) {
                return false;
            }
            manager.recordFailure("emp01");
            manager.recordSuccess("emp01");
            manager.recordFailure("emp01");
            return !manager.isLocked("emp01");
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
