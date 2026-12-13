package interface_;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface AuthService extends Remote {
    /**
     * Verifies the submitted image and records the result for a known employee.
     * Infrastructure and audit-write failures are reported as remote errors.
     */
    boolean authenticateFace(String employeeId, byte[] faceImage) throws RemoteException;

}
