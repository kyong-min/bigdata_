package interface_;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

public interface AuthService extends Remote {
    /**
     * Verifies the submitted image and records the result for a known employee.
     * Infrastructure and audit-write failures are reported as remote errors.
     */
    boolean authenticateFace(String employeeId, byte[] faceImage) throws RemoteException;

    /**
     * Returns the most recent access records for the given employee, newest first.
     * Each entry is formatted as "YYYY-MM-DD HH:MM:SS  success|fail".
     * limit must be between 1 and 100 inclusive.
     */
    List<String> getRecentAccess(String employeeId, int limit) throws RemoteException;
}
