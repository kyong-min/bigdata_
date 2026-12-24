package util;

import com.sun.jna.*;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.security.auth.module.NTSystem;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.AclFileAttributeView;

/** Windows-only creation with a protected DACL before the first byte is written. */
final class WindowsPrivateFiles {
    private WindowsPrivateFiles() {}

    interface Advapi extends StdCallLibrary {
        boolean ConvertStringSecurityDescriptorToSecurityDescriptorW(
                WString text, int revision, PointerByReference descriptor, Pointer size);
    }

    interface Kernel extends StdCallLibrary {
        boolean CreateDirectoryW(WString path, Attributes attributes);
        Pointer CreateFileW(WString path, int access, int sharing, Attributes attributes,
                            int disposition, int flags, Pointer template);
        int GetFileAttributesW(WString path);
        boolean CloseHandle(Pointer handle);
        Pointer LocalFree(Pointer memory);
    }

    @Structure.FieldOrder({"length", "descriptor", "inheritHandle"})
    public static final class Attributes extends Structure {
        public int length;
        public Pointer descriptor;
        public int inheritHandle;
    }

    private static final Kernel KERNEL = Native.load("kernel32", Kernel.class);
    private static final Advapi ADVAPI = Native.load("advapi32", Advapi.class);

    private static void validatePath(Path path) throws IOException {
        if (!path.isAbsolute() || !path.equals(path.normalize())
                || !path.getRoot().toString().matches("[A-Za-z]:\\\\"))
            throw new IOException("Local Windows drive required");
        Path part = path.getRoot();
        for (Path name : path) {
            if (name.toString().contains(":")) throw new IOException("Invalid Windows path");
            part = part.resolve(name);
            int flags = KERNEL.GetFileAttributesW(new WString(part.toString()));
            if (flags == -1 || (flags & 0x400) != 0)
                throw new IOException("Unavailable path or reparse point");
        }
        if (!Files.getFileStore(path).supportsFileAttributeView(AclFileAttributeView.class))
            throw new IOException("Windows ACL support required");
    }

    static void check(Path path) throws IOException {
        validatePath(path);
        var view = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (view == null) throw new IOException("ACL unavailable");
        var account = new NTSystem();
        String name = account.getDomain() + "\\" + account.getName();
        var principal = path.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(name);
        PrivateFiles.validateAcl(principal, view.getOwner(), view.getAcl(),
                Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS));
    }

    static void create(Path path, boolean directory) throws IOException {
        if (path.getParent() == null || !path.equals(path.normalize()))
            throw new IOException("Invalid destination");
        validatePath(path.getParent());
        String sid = new NTSystem().getUserSID();
        if (sid == null || !sid.matches("S-1-[0-9]+(-[0-9]+)+")) throw new IOException("Invalid SID");
        // P blocks inheritance from the parent. OI/CI propagate this private rule to children.
        var sddl = new WString("O:" + sid + "D:P(A;" + (directory ? "OICI" : "") + ";FA;;;" + sid + ")");
        var descriptor = new PointerByReference();
        if (!ADVAPI.ConvertStringSecurityDescriptorToSecurityDescriptorW(sddl, 1, descriptor, null))
            throw new IOException("Cannot build Windows ACL");
        try {
            var attributes = new Attributes();
            attributes.length = attributes.size();
            attributes.descriptor = descriptor.getValue();
            var name = new WString(path.toString());
            if (directory) {
                if (!KERNEL.CreateDirectoryW(name, attributes)) throw failure(Native.getLastError());
            } else {
                // CREATE_NEW, FILE_ATTRIBUTE_NORMAL. Never truncate or change an existing object.
                Pointer handle = KERNEL.CreateFileW(name, 0, 0, attributes, 1, 0x80, null);
                if (handle == null || Pointer.nativeValue(handle) == -1L)
                    throw failure(Native.getLastError());
                if (!KERNEL.CloseHandle(handle)) throw new IOException("Cannot close new file");
            }
        } finally {
            KERNEL.LocalFree(descriptor.getValue());
        }
    }

    private static IOException failure(int code) {
        if (code == 80 || code == 183) return new FileAlreadyExistsException("Private path exists");
        return new IOException("Windows private file creation failed");
    }
}
