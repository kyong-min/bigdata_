package util;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RuntimePlatformTest {
    @ParameterizedTest
    @CsvSource({
        "Mac OS X,aarch64,macos-arm64,true",
        "macOS,ARM64,macos-arm64,true",
        "Darwin,x86_64,macos-x64,false",
        "Mac OS X,amd64,macos-x64,false",
        "Windows 10,amd64,windows-x64,false",
        "Windows 11,ARM64,windows-arm64,false",
        "Windows Server 2022,x86-64,windows-x64,false",
        "Windows,x86,windows-x86,false",
        "LINUX,X64,linux-x64,false",
        "Linux,i686,linux-x86,false",
        "Linux,armv7l,linux-arm32,false",
        "Linux,aarch64,linux-arm64,false",
        "Mac OS X,unknown,macos-unknown,false",
        "other,arm64,unknown-arm64,false",
        ",,unknown-unknown,false"
    })
    void detect(String name, String arch, String id, boolean supported) {
        var platform = RuntimePlatform.detect(name, arch);
        assertEquals(id, platform.id());
        assertEquals(supported, platform.hasMediaPipeBinding());
        if (supported) assertDoesNotThrow(platform::requireMediaPipe);
        else assertThrows(UnsupportedOperationException.class, platform::requireMediaPipe);
    }

    @Test void usesRunningJvm() {
        assertEquals(RuntimePlatform.detect(System.getProperty("os.name"), System.getProperty("os.arch")),
                RuntimePlatform.current());
    }
}
