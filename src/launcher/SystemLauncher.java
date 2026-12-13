package launcher;

import client.ClientMain;
import server.ServerMain;

public class SystemLauncher {
    public static void main(String[] args) throws Exception {
        var server = ServerMain.start();
        try (server) {
            ClientMain.main(args);
        }
    }
}
