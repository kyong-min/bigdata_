package interface_;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface AuthService extends Remote {
    String HOST = "127.0.0.1";
    int REGISTRY_PORT = 1099;
    String BINDING = "AuthService";
    int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    int MAX_IMAGE_DIMENSION = 4096;

    /**
     * Verifies the submitted image and records the result of a completed match attempt.
     * The image must be JPEG and meet the configured byte and dimension limits.
     * Returns true after a match and a successful audit insert. Returns false for
     * invalid input, an unknown or locked employee, or a non-match. A busy service
     * or infrastructure failure raises RemoteException.
     */
    boolean authenticateFace(String employeeId, byte[] faceImage) throws RemoteException;
}
