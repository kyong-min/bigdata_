package test;

import interface_.AuthService;
import server.ServerMain;
import util.LockoutManager;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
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

    public static void main(String[] args) throws Exception {
        var server = ServerMain.start();
        try (server) {
            AuthService remote = (AuthService) LocateRegistry.getRegistry(AuthService.HOST, AuthService.REGISTRY_PORT)
                    .lookup(AuthService.BINDING);
            byte[] jpeg = jpeg(32);
            check("01 invalid employee IDs", () -> !remote.authenticateFace(null, jpeg)
                    && !remote.authenticateFace("id space", jpeg)
                    && !remote.authenticateFace("a".repeat(21), jpeg));
            check("02 null and empty images", () -> !remote.authenticateFace("emp01", null)
                    && !remote.authenticateFace("emp01", new byte[0]));
            check("03 non-JPEG images", () -> !remote.authenticateFace("emp01", new byte[]{1, 2, 3}));
            check("04 incomplete JPEG header", () -> !remote.authenticateFace("emp01",
                    new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff}));
            check("05 JPEG exceeds dimension limit", () -> !remote.authenticateFace("emp01", jpeg(4097)));
            check("06 oversized RMI array refused during unmarshalling", () -> {
                int limit = AuthService.MAX_IMAGE_BYTES;
                if (remote.authenticateFace("emp01", new byte[limit])) {
                    return false;
                }
                try {
                    remote.authenticateFace("emp01", new byte[limit + 1]);
                    return false;
                } catch (RemoteException e) {
                    boolean rejected = e instanceof UnmarshalException
                            || e.getCause() instanceof UnmarshalException
                            || (e instanceof MarshalException && e.getCause() instanceof SocketException);
                    return rejected && !remote.authenticateFace("emp01", null);
                }
            });
            check("07 access history absent from remote API", () ->
                    java.util.Arrays.stream(AuthService.class.getMethods()).noneMatch(method -> method.getName().equals("getRecentAccess")));
            check("08 registry and service are loopback-only", () -> {
                try (Socket listener = new Socket("127.0.0.1", 1099)) {
                    if (!listener.isConnected()) {
                        return false;
                    }
                }
                for (var network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    for (InetAddress address : Collections.list(network.getInetAddresses())) {
                        if (address.isLoopbackAddress() || !(address instanceof java.net.Inet4Address)) {
                            continue;
                        }
                        try (Socket peer = new Socket()) {
                            peer.connect(new java.net.InetSocketAddress(address, 1099), 500);
                            return false;
                        } catch (java.net.ConnectException expected) {
                            // The registry has no listener on this address.
                        }
                    }
                }
                return remote.toString().contains("endpoint:[127.0.0.1:");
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
                    remote.authenticateFace("emp01", jpeg);
                    return false;
                } catch (RemoteException e) {
                    return e.getMessage().contains("Face verification or access recording failed.");
                }
            });
        }
        check("11 server can stop and restart on the same port", () -> {
            var restarted = ServerMain.start();
            try (restarted) {
                var registry = LocateRegistry.getRegistry(AuthService.HOST, AuthService.REGISTRY_PORT);
                return registry.lookup(AuthService.BINDING) instanceof AuthService;
            }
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
