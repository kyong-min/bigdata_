package face;

import util.Events;
import util.MediaPipeBundle;
import util.OpenCvBundle;
import java.io.InputStream;
import util.RuntimePlatform;
import java.io.IOException;
import java.nio.file.*;
import java.security.GeneralSecurityException;

/** Select from fixed deployment paths only. Never search other platform directories. */
public final class NativeLibraries {
    private NativeLibraries() {}

    record Fileset(Path library, Path dxCompiler) {}

    private static boolean openCvLoaded;

    public static synchronized void loadOpenCv() {
        if (openCvLoaded) return;
        if (!RuntimePlatform.current().hasOpenCvBinding())
            throw new UnsatisfiedLinkError("Unsupported OpenCV JVM platform");
        try {
            verifyOpenCv(RuntimePlatform.current());
        } catch (IOException | GeneralSecurityException | SecurityException failure) {
            var error = new UnsatisfiedLinkError("OpenCV integrity check failed");
            error.initCause(failure);
            throw error;
        }
        nu.pattern.OpenCV.loadLocally();
        openCvLoaded = true;
    }

    static void verifyOpenCv(RuntimePlatform platform) throws IOException, GeneralSecurityException {
        var bundle = OpenCvBundle.forPlatform(platform);
        if (bundle == null) throw new UnsupportedOperationException(platform.id());
        // Resolve through the same class and class loader as OpenCV.loadLocally().
        try (var input = nu.pattern.OpenCV.class.getResourceAsStream(bundle.resource())) {
            checkOpenCvBytes(bundle, input);
        }
    }

    static void checkOpenCvBytes(OpenCvBundle bundle, InputStream input)
            throws IOException, GeneralSecurityException {
        if (input == null) throw new IOException("Missing OpenCV resource");
        if (!bundle.sha256().equals(Filesafe.hashStream(input, 128_000_000)))
            throw new SecurityException("OpenCV digest mismatch");
    }

    static Fileset select(Path root, RuntimePlatform platform) throws IOException {
        platform.requireMediaPipe();
        var bundle = MediaPipeBundle.forPlatform(platform);
        Path base = root.toAbsolutePath().normalize();
        Path dir = base.resolve("native").resolve(platform.id());
        if (Files.isSymbolicLink(dir.getParent()) || Files.isSymbolicLink(dir))
            throw new IOException("Unsafe native directory");
        // Preserve existing Apple Silicon installations until the new directory is provisioned.
        if (platform.os() == RuntimePlatform.Os.MACOS
                && Files.notExists(dir, LinkOption.NOFOLLOW_LINKS))
            dir = base.resolve("lib");
        return new Fileset(dir.resolve(bundle.filename()),
                bundle.dxCompilerSha256() == null ? null : dir.resolve("dxcompiler.dll"));
    }

    static Fileset verified() throws IOException, GeneralSecurityException {
        return verify(Path.of(""), RuntimePlatform.current());
    }

    static Fileset verify(Path root, RuntimePlatform platform) throws IOException, GeneralSecurityException {
        var files = select(root, platform);
        var bundle = MediaPipeBundle.forPlatform(platform);
        if (!Filesafe.hashFile(files.library(), 128_000_000).equals(bundle.sha256()))
            throw new SecurityException("MediaPipe digest mismatch");
        if (files.dxCompiler() != null
                && !Filesafe.hashFile(files.dxCompiler(), 32_000_000).equals(bundle.dxCompilerSha256()))
            throw new SecurityException("DX compiler digest mismatch");
        return files;
    }

    /** Check installed files without loading any foreign code. */
    public static void main(String[] args) {
        Events.cli(Events.Code.NATIVE_CHECK, () -> check(args));
    }

    private static void audit(RuntimePlatform platform) throws Exception {
        String component = "OpenCV";
        try {
            if (platform.hasOpenCvBinding()) {
                verifyOpenCv(platform);
                System.out.println(platform.id() + " OpenCV SHA-256 OK");
            }
            if (platform.hasMediaPipeBinding()) {
                component = "MediaPipe";
                var files = verify(Path.of(""), platform);
                System.out.println(platform.id() + " " + files.library().getFileName() + " SHA-256 OK");
                if (files.dxCompiler() != null)
                    System.out.println(platform.id() + " dxcompiler.dll SHA-256 OK");
            }
        } catch (Exception failure) {
            System.err.println(platform.id() + " " + component + " bundle verification failed");
            throw failure;
        }
    }

    private static void check(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--verify-all")) {
            for (var os : RuntimePlatform.Os.values())
                for (var cpu : RuntimePlatform.Cpu.values())
                    audit(new RuntimePlatform(os, cpu));
            return;
        }
        var platform = RuntimePlatform.current();
        if (!platform.hasVisionBindings()) throw new UnsupportedOperationException(platform.id());
        if (args.length == 0) {
            audit(platform);
        } else if (args.length == 1 && args[0].equals("--path")) {
            verifyOpenCv(platform);
            System.out.println(verified().library());
        } else {
            throw new IllegalArgumentException();
        }
    }
}
