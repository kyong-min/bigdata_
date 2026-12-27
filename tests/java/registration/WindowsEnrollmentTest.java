package registration;

import com.sun.jna.*;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** Exercise the actual membership logic with native calls replaced by controlled replies. */
class WindowsEnrollmentTest {
    private static final String USER = "S-1-5-21-100-200-300-1001";

    private static final class Fake implements WindowsEnrollment.Kernel,
            WindowsEnrollment.Security, WindowsEnrollment.Groups, AutoCloseable {
        final WindowsEnrollment provider = new WindowsEnrollment(this, this, this);
        final Memory user = new Memory(4);
        final Memory other = new Memory(4);
        final Memory data = new Memory(2L * Native.POINTER_SIZE);
        boolean enabled = true, direct = true, replaced, tokenError, missing;
        int status, lookups, freedUsers, freedBuffers;
        String domain = "STATION";
        int type = 4;

        public boolean GetComputerNameW(char[] name, IntByReference size) {
            "STATION".getChars(0, 7, name, 0);
            return true;
        }

        public boolean LookupAccountNameW(WString system, WString name, Pointer sid,
                IntByReference bytes, char[] buffer, IntByReference chars, IntByReference kind) {
            assertNull(system);
            assertEquals("STATION\\fracs-enrollers", name.toString());
            if (missing) return false;
            domain.getChars(0, domain.length(), buffer, 0);
            kind.setValue(type);
            sid.setInt(0, ++lookups > 1 && replaced ? 8 : 7);
            return true;
        }

        public boolean CheckTokenMembership(Pointer token, Pointer sid, IntByReference member) {
            assertNull(token);
            assertEquals(7, sid.getInt(0));
            member.setValue(enabled ? 1 : 0);
            return !tokenError;
        }

        public boolean ConvertStringSidToSidW(WString value, PointerByReference sid) {
            assertEquals(USER, value.toString());
            user.setInt(0, 1);
            other.setInt(0, 2);
            sid.setValue(user);
            return true;
        }

        public boolean EqualSid(Pointer left, Pointer right) {
            return left.getInt(0) == right.getInt(0);
        }

        public int NetLocalGroupGetMembers(WString server, WString group, int level,
                PointerByReference result, int preferred, IntByReference count,
                IntByReference total, Pointer resume) {
            assertNull(server);
            assertEquals("fracs-enrollers", group.toString());
            assertEquals(0, level);
            data.setPointer(0, other);
            data.setPointer(Native.POINTER_SIZE, direct ? user : other);
            result.setValue(data);
            count.setValue(2);
            total.setValue(2);
            return status;
        }

        public Pointer LocalFree(Pointer p) { assertEquals(user, p); freedUsers++; return null; }
        public int NetApiBufferFree(Pointer p) { assertEquals(data, p); freedBuffers++; return 0; }
        public void close() { user.close(); other.close(); data.close(); }
    }

    @Test void revocationImmediatelyInvalidatesPreviouslyApprovedToken() throws Exception {
        try (var f = new Fake()) {
            f.provider.verify(USER);
            f.direct = false;
            assertThrows(SecurityException.class, () -> f.provider.verify(USER));
            assertEquals(2, f.freedUsers);
            assertEquals(2, f.freedBuffers);
        }
    }

    @Test void disabledOrStaleTokenFailsEvenWhenListed() {
        try (var f = new Fake()) {
            f.enabled = false;
            assertThrows(SecurityException.class, () -> f.provider.verify(USER));
            assertEquals(0, f.freedUsers);
        }
    }

    @Test void recreatedGroupIsRejected() {
        try (var f = new Fake()) {
            f.replaced = true;
            assertThrows(SecurityException.class, () -> f.provider.verify(USER));
        }
    }

    @Test void rejectDomainLookalikeWrongAccountTypeAndMissingGroup() {
        try (var f = new Fake()) {
            f.domain = "DOMAIN";
            assertThrows(IOException.class, () -> f.provider.verify(USER));
            f.domain = "STATION";
            f.type = 1;
            assertThrows(IOException.class, () -> f.provider.verify(USER));
            f.missing = true;
            assertThrows(IOException.class, () -> f.provider.verify(USER));
        }
    }

    @ParameterizedTest @ValueSource(ints = {5, 234, 2220})
    void apiErrorOrPartialListNeverGrantsAccess(int error) {
        try (var f = new Fake()) {
            f.status = error;
            assertThrows(IOException.class, () -> f.provider.verify(USER));
            assertEquals(1, f.freedUsers);
            assertEquals(1, f.freedBuffers);
        }
    }

    @Test void tokenLookupFailureAndMissingSidFailClosed() {
        try (var f = new Fake()) {
            f.tokenError = true;
            assertThrows(IOException.class, () -> f.provider.verify(USER));
            assertThrows(IOException.class, () -> f.provider.verify(null));
        }
    }
}
