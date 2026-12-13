package launcher;

import server.ServerMain;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class SystemLauncher {
    public static void main(String[] args) {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Runtime.getRuntime().addShutdownHook(new Thread(executor::shutdownNow));

        try {
            ServerMain.start();
            executor.submit(() -> {
                try {
                    client.ClientMain.main(null);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });

        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
