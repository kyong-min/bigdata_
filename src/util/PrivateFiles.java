package util;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.List;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Private data files only. Public models and certificate chains use separate integrity checks. */
public final class PrivateFiles {
    private PrivateFiles() {}

    // Use the filesystem provider, not overridable os.name, to choose the permission model.
    private static final boolean WINDOWS = FileSystems.getDefault().getSeparator().equals("\\");

    static void validateAcl(UserPrincipal account, UserPrincipal owner,
                            List<AclEntry> entries, boolean directory) throws IOException {
        if (account == null || !account.equals(owner) || entries == null || entries.isEmpty())
            throw new IOException("Missing private ACL or wrong owner");
        boolean readable = false;
        boolean inherits = false;
        for (var entry : entries) {
            if (entry.type() != AclEntryType.ALLOW || !account.equals(entry.principal()))
                throw new IOException("Unexpected private ACL entry");
            var flags = entry.flags();
            if (entry.permissions().contains(AclEntryPermission.READ_DATA)
                    && !flags.contains(AclEntryFlag.INHERIT_ONLY)) readable = true;
            if (flags.contains(AclEntryFlag.FILE_INHERIT)
                    && flags.contains(AclEntryFlag.DIRECTORY_INHERIT)
                    && !flags.contains(AclEntryFlag.NO_PROPAGATE_INHERIT)) inherits = true;
        }
        if (!readable || directory && !inherits) throw new IOException("Incomplete private ACL");
    }

    public static void check(Path path) throws IOException {
        if (path.getFileSystem() != FileSystems.getDefault() || Files.isSymbolicLink(path))
            throw new IOException("Unsafe path");
        if (WINDOWS) {
            WindowsPrivateFiles.check(path.toAbsolutePath());
            return;
        }
        var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, NOFOLLOW_LINKS);
        if (posix == null || posix.readAttributes().permissions().stream()
                .anyMatch(p -> !p.name().startsWith("OWNER_")))
            throw new IOException("Owner-only permissions required");
    }

    public static void checkWindows(Path path) throws IOException {
        if (WINDOWS) check(path);
    }

    public static Path createFile(Path path) throws IOException {
        if (WINDOWS) WindowsPrivateFiles.create(path.toAbsolutePath(), false);
        else Files.createFile(path, PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rw-------")));
        check(path);
        return path;
    }

    public static Path directories(Path directory) throws IOException {
        Path path = directory.toAbsolutePath().normalize();
        if (WINDOWS) {
            if (Files.notExists(path, NOFOLLOW_LINKS)) {
                if (path.getParent() == null) throw new IOException("Invalid directory");
                if (Files.notExists(path.getParent(), NOFOLLOW_LINKS)) directories(path.getParent());
                try {
                    WindowsPrivateFiles.create(path, true);
                } catch (FileAlreadyExistsException concurrent) {
                    // Check the actual object below before use.
                }
            }
            check(path);
        } else {
            Files.createDirectories(path, PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        }
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw new IOException("Not a directory");
        return path;
    }

    public static Path temporary(Path directory, String prefix, String suffix) throws IOException {
        return createFile(directory.resolve(prefix + UUID.randomUUID() + suffix));
    }

    public static FileChannel lockFile(Path path) throws IOException {
        try {
            createFile(path);
        } catch (FileAlreadyExistsException exists) {
            checkWindows(path);
        }
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw new IOException("Invalid lock file");
        return FileChannel.open(path, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
    }

    public static void main(String[] args) {
        Events.cli(Events.Code.FILE_PERMISSIONS, () -> {
            if (args.length != 2) throw new IllegalArgumentException();
            Path path = Path.of(args[1]);
            if (!path.isAbsolute()) throw new IllegalArgumentException();
            switch (args[0]) {
                case "--init-dir" -> directories(path);
                case "--check" -> { }
                default -> throw new IllegalArgumentException();
            }
            check(path);
            System.out.println(WINDOWS ? "Windows ACL OK" : "POSIX permissions OK");
        });
    }
}
