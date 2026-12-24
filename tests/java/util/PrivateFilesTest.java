package util;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import static org.junit.jupiter.api.Assertions.*;

class PrivateFilesTest {
    @TempDir Path root;
    private final UserPrincipal owner = () -> "service";
    private final UserPrincipal other = () -> "Everyone";

    private AclEntry allow(UserPrincipal principal, AclEntryFlag... flags) {
        return AclEntry.newBuilder().setPrincipal(principal).setType(AclEntryType.ALLOW)
                .setPermissions(AclEntryPermission.READ_DATA).setFlags(flags).build();
    }

    @Test void acceptsOnlyOwner() throws Exception {
        PrivateFiles.validateAcl(owner, owner, List.of(allow(owner)), false);
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(
                owner, other, List.of(allow(owner)), false));
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(
                owner, owner, List.of(allow(owner), allow(other)), false));
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(
                owner, owner, List.of(allow(owner), allow(other, AclEntryFlag.INHERIT_ONLY)), true));
    }

    @Test void rejectsAbsentAndUnreadableAcls() {
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(owner, owner, null, false));
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(owner, owner, List.of(), false));
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(owner, owner,
                List.of(allow(owner, AclEntryFlag.INHERIT_ONLY)), false));
        var denied = AclEntry.newBuilder(allow(owner)).setType(AclEntryType.DENY).build();
        assertThrows(IOException.class, () -> PrivateFiles.validateAcl(owner, owner,
                List.of(allow(owner), denied), false));
    }

    @Test void directoryMustProtectDescendants() throws Exception {
        var file = AclEntryFlag.FILE_INHERIT;
        var dir = AclEntryFlag.DIRECTORY_INHERIT;
        PrivateFiles.validateAcl(owner, owner, List.of(allow(owner, file, dir)), true);
        for (var incomplete : List.of(allow(owner), allow(owner, file), allow(owner, dir),
                allow(owner, file, dir, AclEntryFlag.NO_PROPAGATE_INHERIT))) {
            assertThrows(IOException.class, () -> PrivateFiles.validateAcl(
                    owner, owner, List.of(incomplete), true));
        }
    }

    @Test void createsAndChecksWithoutOverwriting() throws Exception {
        var directory = PrivateFiles.directories(root.resolve("private/nested"));
        PrivateFiles.check(directory);
        var path = PrivateFiles.createFile(directory.resolve("key"));
        Files.writeString(path, "synthetic");
        PrivateFiles.check(path);
        assertThrows(FileAlreadyExistsException.class, () -> PrivateFiles.createFile(path));
        assertEquals("synthetic", Files.readString(path));
        PrivateFiles.check(PrivateFiles.temporary(directory, "test", ".tmp"));
        for (int i = 0; i < 2; i++) {
            try (var channel = PrivateFiles.lockFile(directory.resolve("lock"));
                    var lock = channel.tryLock()) {
                assertNotNull(lock);
            }
        }
    }

    @Test @DisabledOnOs(OS.WINDOWS)
    void posixRejectsBroadPermissionsAndLinks() throws Exception {
        var path = PrivateFiles.createFile(root.resolve("key"));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r-----"));
        assertThrows(IOException.class, () -> PrivateFiles.check(path));
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("r--------"));
        PrivateFiles.check(path);
        Path link = Files.createSymbolicLink(root.resolve("link"), path);
        assertThrows(IOException.class, () -> PrivateFiles.check(link));
    }
}
