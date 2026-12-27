package registration;

import com.sun.jna.*;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.security.auth.module.NTSystem;
import java.io.IOException;

/** A current token and a fresh direct membership are both required. Never cache an approval. */
final class WindowsEnrollment {
    private static final int SID_TYPE_ALIAS = 4;
    private static final int SECURITY_MAX_SID_SIZE = 68;
    private static final int MAX_PREFERRED_LENGTH = -1;

    interface Kernel extends StdCallLibrary {
        boolean GetComputerNameW(char[] name, IntByReference size);
        Pointer LocalFree(Pointer memory);
    }

    interface Security extends StdCallLibrary {
        boolean LookupAccountNameW(WString system, WString name, Pointer sid,
                IntByReference sidBytes, char[] domain, IntByReference domainChars, IntByReference type);
        boolean CheckTokenMembership(Pointer token, Pointer sid, IntByReference enabled);
        boolean ConvertStringSidToSidW(WString value, PointerByReference sid);
        boolean EqualSid(Pointer left, Pointer right);
    }

    interface Groups extends StdCallLibrary {
        int NetLocalGroupGetMembers(WString server, WString group, int level,
                PointerByReference data, int preferred, IntByReference count,
                IntByReference total, Pointer resume);
        int NetApiBufferFree(Pointer data);
    }

    // Resolve Windows libraries only when the Windows provider is selected.
    private static class NativeApi {
        private static final java.util.Map<String, Integer> SYSTEM32 =
                java.util.Map.of(Library.OPTION_OPEN_FLAGS, 0x800); // LOAD_LIBRARY_SEARCH_SYSTEM32
        static final WindowsEnrollment INSTANCE = new WindowsEnrollment(
                Native.load("kernel32", Kernel.class, SYSTEM32),
                Native.load("advapi32", Security.class, SYSTEM32),
                Native.load("netapi32", Groups.class, SYSTEM32));
    }

    private final Kernel kernel;
    private final Security security;
    private final Groups groups;

    WindowsEnrollment(Kernel kernel, Security security, Groups groups) {
        this.kernel = kernel;
        this.security = security;
        this.groups = groups;
    }

    static void requireAdmin() throws IOException {
        try {
            NativeApi.INSTANCE.verify(new NTSystem().getUserSID());
        } catch (LinkageError failure) {
            throw new IOException("Windows enrollment API unavailable", failure);
        }
    }

    private void resolveLocalAlias(String computer, Pointer result) throws IOException {
        var domain = new char[256];
        var type = new IntByReference();
        var name = new WString(computer + "\\" + Transport.ENROLLERS);
        if (!security.LookupAccountNameW(null, name, result, new IntByReference(SECURITY_MAX_SID_SIZE),
                domain, new IntByReference(domain.length), type)
                || type.getValue() != SID_TYPE_ALIAS
                || !computer.equalsIgnoreCase(Native.toString(domain)))
            throw new IOException("Local enrollment group unavailable");
    }

    void verify(String userSid) throws IOException {
        if (userSid == null || !userSid.matches("S-1-[0-9]+(-[0-9]+)+"))
            throw new IOException("Windows account SID unavailable");
        var host = new char[256];
        if (!kernel.GetComputerNameW(host, new IntByReference(host.length)))
            throw new IOException("Computer identity unavailable");
        String computer = Native.toString(host);
        if (computer.isBlank()) throw new IOException("Empty computer identity");

        try (var group = new Memory(SECURITY_MAX_SID_SIZE);
                var current = new Memory(SECURITY_MAX_SID_SIZE)) {
            resolveLocalAlias(computer, group);
            var enabled = new IntByReference();
            // NULL checks the effective token and excludes disabled and deny-only groups.
            if (!security.CheckTokenMembership(null, group, enabled))
                throw new IOException("Cannot inspect effective token");
            if (enabled.getValue() == 0) throw new SecurityException("Enrollment token required");

            var user = new PointerByReference();
            if (!security.ConvertStringSidToSidW(new WString(userSid), user) || user.getValue() == null)
                throw new IOException("Cannot resolve account SID");
            try {
                if (!directMember(user.getValue()))
                    throw new SecurityException("Current direct enrollment membership required");
            } finally {
                kernel.LocalFree(user.getValue());
            }
            // A deleted and recreated alias with the same name has a different SID.
            resolveLocalAlias(computer, current);
            if (!security.EqualSid(group, current))
                throw new SecurityException("Enrollment group changed during verification");
        }
    }

    private boolean directMember(Pointer user) throws IOException {
        var result = new PointerByReference();
        var count = new IntByReference();
        var total = new IntByReference();
        int status = groups.NetLocalGroupGetMembers(null, new WString(Transport.ENROLLERS),
                0, result, MAX_PREFERRED_LENGTH, count, total, null);
        Pointer data = result.getValue();
        try {
            if (status != 0 || count.getValue() < 0 || count.getValue() != total.getValue()
                    || (count.getValue() != 0 && data == null))
                throw new IOException("Incomplete enrollment membership lookup");
            // LOCALGROUP_MEMBERS_INFO_0 contains one PSID per entry.
            for (int i = 0; i < count.getValue(); i++) {
                Pointer member = data.getPointer((long) i * Native.POINTER_SIZE);
                if (member != null && security.EqualSid(member, user)) return true;
            }
            return false;
        } finally {
            if (data != null) groups.NetApiBufferFree(data);
        }
    }
}
