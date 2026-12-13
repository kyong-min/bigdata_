package launcher;

import client.ClientMain;
import server.ServerMain;

import java.rmi.RemoteException;

public class SystemLauncher {
    public static void main(String[] args) throws RemoteException {
        var server = ServerMain.start();
        try (server) {
            ClientMain.main(args);
        }
    }
}
