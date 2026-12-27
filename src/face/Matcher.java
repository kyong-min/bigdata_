package face;

import util.PrivateFiles;

import util.Events;
import util.Events.Code;

import interface_.AuthService;

import util.AuthInput;

import java.io.*;
import java.nio.file.*;

public final class Matcher {
    static boolean verify(Vision vision, String id, String poses, InputStream source)
            throws Exception {
        // Consume the bounded request before an early rejection can break the server's pipe.
        byte[] packet = source.readNBytes(AuthService.MAX_IMAGE_BYTES + 1);
        if (packet.length > AuthService.MAX_IMAGE_BYTES) return false;
        return verifyPacket(vision, id, poses, packet);
    }

    private static final class ReferenceFailure extends IOException {
        ReferenceFailure(Exception failure) { super(failure); }
    }

    private static boolean verifyPacket(Vision vision, String id, String poses, byte[] packet)
            throws Exception {
        var input = new DataInputStream(new ByteArrayInputStream(packet));
        if (!AuthInput.isValidEmployeeId(id) || !poses.matches("N([EMS]N){4}")) return false;
        Templates reference;
        try {
            reference = vision.templates(Filesafe.decrypt(id));
        } catch (Exception failure) {
            throw new ReferenceFailure(failure);
        }
        var sequence = vision.new Sequence(reference);
        int remaining = AuthService.MAX_IMAGE_BYTES;
        String steps = Motion.steps(poses);
        var images = new byte[steps.length()][];
        for (int i = 0; i < images.length; i++) {
            if (input.available() < 4) return false;
            int n = input.readInt();
            if (n < 3 || n > remaining - 4 || n > input.available()) return false;
            remaining -= n + 4;
            var jpeg = input.readNBytes(n);
            if (jpeg.length != n || jpeg[0] != -1 || jpeg[1] != (byte) 0xd8 || jpeg[2] != -1)
                return false;
            images[i] = jpeg;
        }
        if (input.read() != -1) return false;
        return FramePipeline.run(vision, images,
                (index, frame, face) -> sequence.accept(frame, steps.charAt(index), face) == null);
    }

    private static void serve() throws Exception {
        var in = new DataInputStream(System.in);
        var out = new DataOutputStream(System.out);
        try (var vision = new Vision()) {
            while (true) {
                long request;
                try {
                    request = in.readLong();
                } catch (EOFException closed) {
                    return;
                }
                String id = in.readUTF();
                String poses = in.readUTF();
                int length = in.readInt();
                if (!AuthInput.isValidImageSize(length)) throw new IOException("Bad packet size");
                byte[] packet = new byte[length];
                in.readFully(packet);
                // Only models persist. Reload the encrypted reference for every request.
                int result;
                try {
                    result = verifyPacket(vision, id, poses, packet) ? 1 : 0;
                } catch (ReferenceFailure failure) {
                    // Return a fixed diagnostic code, never an employee ID, filename or key.
                    result = failure.getCause() instanceof java.security.GeneralSecurityException ? 3 : 2;
                }
                out.writeLong(request);
                out.writeByte(result);
                out.flush();
                if (System.out.checkError()) return;
            }
        }
    }

    private static int startup() {
        try {
            Filesafe.key(Filesafe.localKey());
        } catch (Exception e) {
            return 11;
        }
        try (var vision = new Vision()) {
            vision.check();
            if (Files.isSymbolicLink(Filesafe.DATA)) return 13;
            boolean empty = true;
            if (Files.exists(Filesafe.DATA))
                try (var files = Files.newDirectoryStream(Filesafe.DATA, "*.face")) {
                    PrivateFiles.checkWindows(Filesafe.DATA);
                    for (var file : files) {
                        String name = file.getFileName().toString();
                        vision.templates(Filesafe.decrypt(name.substring(0, name.length() - 5)));
                        empty = false;
                    }
                } catch (Exception e) {
                    return 13;
                }
            System.out.print("READY\n");
            return empty ? 14 : 0;
        } catch (Exception | LinkageError e) {
            return 12;
        }
    }

    public static void main(String[] args) {
        Events.cli(Code.MATCHER, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--check")) System.exit(startup());
        if (args.length == 1 && args[0].equals("--worker")) {
            serve();
            return;
        }
        if (args.length != 2) System.exit(2);
        boolean matched;
        try (var vision = new Vision()) {
            matched = verify(vision, args[0], args[1], System.in);
        }
        System.out.print(matched ? "True\n" : "False\n");
        System.exit(matched ? 0 : 3);
    }
}
