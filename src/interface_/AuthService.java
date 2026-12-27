package interface_;

import java.rmi.Remote;
import java.rmi.RemoteException;

public interface AuthService extends Remote {
    String HOST = "127.0.0.1";
    int REGISTRY_PORT = 1099;
    String BINDING = "AuthService";
    int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    int MAX_IMAGE_DIMENSION = 4096;

    int FRAMES = 9; // challenge prompts
    int SAMPLES = 13; // four additional transition images

    /** Returns a one-use token ending with the requested poses, or null if unavailable. */
    String beginChallenge(String employeeId) throws RemoteException;

    /** Consumes the token. Each JPEG is prefixed with a four-byte big-endian length. */
    boolean verifyChallenge(String token, byte[] frames) throws RemoteException;
}
