package face;

import static org.junit.jupiter.api.Assertions.*;
import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import util.RuntimePlatform;
import util.RuntimePlatform.Cpu;
import util.RuntimePlatform.Os;

class NativeLibrariesTest {
    @TempDir Path root;

    @ParameterizedTest
    @CsvSource({
        "MACOS,ARM64,libmediapipe.dylib,true",
        "WINDOWS,X64,libmediapipe.dll,true",
        "WINDOWS,ARM64,libmediapipe.dll,false",
        "LINUX,ARM64,libmediapipe.so,true",
        "LINUX,X64,libmediapipe.so,true"
    })
    void selectsOnlyMatchingBundle(Os os, Cpu cpu, String filename, boolean vision) throws Exception {
        var platform = new RuntimePlatform(os, cpu);
        Path dir = Files.createDirectories(root.resolve("native").resolve(platform.id()));
        var paths = NativeLibraries.select(root, platform);
        assertEquals(dir.resolve(filename), paths.library());
        assertEquals(os == Os.WINDOWS ? dir.resolve("dxcompiler.dll") : null, paths.dxCompiler());
        assertEquals(vision, platform.hasVisionBindings());
        assertThrows(IOException.class, () -> NativeLibraries.verify(root, platform));
        Files.writeString(paths.library(), "wrong binary");
        assertThrows(SecurityException.class, () -> NativeLibraries.verify(root, platform));
    }

    @Test void installedBundlesMatchPins() throws Exception {
        for (Os os : Os.values()) for (Cpu cpu : Cpu.values()) {
            var platform = new RuntimePlatform(os, cpu);
            if (!platform.hasMediaPipeBinding()) continue;
            if (Files.exists(Path.of("native", platform.id())) || platform.equals(RuntimePlatform.current()))
                NativeLibraries.verify(Path.of(""), platform);
        }
    }

    @Test void macLegacyPathIsNeverSelectedForOtherPlatforms() throws Exception {
        var apple = new RuntimePlatform(Os.MACOS, Cpu.ARM64);
        var legacy = Files.createDirectories(root.resolve("lib")).resolve("libmediapipe.dylib");
        Files.writeString(legacy, "legacy");
        assertEquals(legacy, NativeLibraries.select(root, apple).library());
        assertThrows(UnsupportedOperationException.class,
                () -> NativeLibraries.select(root, new RuntimePlatform(Os.MACOS, Cpu.X64)));
        assertThrows(IOException.class,
                () -> NativeLibraries.verify(root, new RuntimePlatform(Os.WINDOWS, Cpu.X64)));
        Files.createDirectories(root.resolve("native/macos-arm64"));
        assertThrows(IOException.class, () -> NativeLibraries.verify(root, apple));
    }

    @Test void rejectsLinkedDirectory() throws Exception {
        Files.createSymbolicLink(root.resolve("native"), root);
        assertThrows(IOException.class,
                () -> NativeLibraries.select(root, new RuntimePlatform(Os.LINUX, Cpu.X64)));
    }
}
