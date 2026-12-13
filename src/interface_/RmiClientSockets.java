package interface_;

import java.io.IOException;
import java.io.Serial;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.rmi.server.RMIClientSocketFactory;

/** Socket policy shared by registry lookups and authentication stubs. */
public final class RmiClientSockets implements RMIClientSocketFactory, Serializable {
    @Serial
    private static final long serialVersionUID = 1L;
    private static final int CONNECT_TIMEOUT_MS = 3_000;
    private static final int READ_TIMEOUT_MS = 45_000;

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            return socket;
        } catch (IOException | RuntimeException e) {
            try {
                socket.close();
            } catch (IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RmiClientSockets;
    }

    @Override
    public int hashCode() {
        return RmiClientSockets.class.hashCode();
    }
}
