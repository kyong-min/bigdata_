package launcher;

import util.Events;
import util.Events.Code;

import client.ClientMain;
import server.ServerMain;

public class SystemLauncher {
    public static void main(String[] args) {
        Events.cli(Code.LAUNCHER, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        var server = ServerMain.start();
        try (server) {
            ClientMain.run(args);
        }
    }
}
