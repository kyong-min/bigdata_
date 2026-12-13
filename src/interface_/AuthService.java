package interface_;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface AuthService extends Remote {
    String HOST = "127.0.0.1";
    int REGISTRY_PORT = 1099;
    String BINDING = "AuthService";
    int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    /**
     * Verifies the submitted image and records the result of a completed match attempt.
     * Returns false for rejected requests. Overlapping verification and infrastructure
     * or audit-write failures are reported as remote errors.
     */
    boolean authenticateFace(String employeeId, byte[] faceImage) throws RemoteException;
}
