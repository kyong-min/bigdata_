package face;

import util.Events;
import util.MediaPipeBundle;
import util.RuntimePlatform;
import java.io.IOException;
import java.nio.file.*;
import java.security.GeneralSecurityException;

/** Select from fixed deployment paths only. Never search other platform directories. */
public final class NativeLibraries {
    private NativeLibraries() {}

    record Fileset(Path library, Path dxCompiler) {}

    public static void loadOpenCv() {
        if (!RuntimePlatform.current().hasOpenCvBinding())
            throw new UnsatisfiedLinkError("Unsupported OpenCV JVM platform");
        nu.pattern.OpenCV.loadLocally();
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

    private static void check(String[] args) throws Exception {
        var platform = RuntimePlatform.current();
        if (!platform.hasVisionBindings()) throw new UnsupportedOperationException(platform.id());
        var selected = verified();
        if (args.length == 1 && args[0].equals("--path")) {
            System.out.println(selected.library());
            return;
        }
        System.out.println(platform.id() + " " + selected.library().getFileName() + " OK");
    }
}
