package server;

import util.JavaProcess;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MatcherResponseTest {
    private static void fixture() throws Exception {
        var in = new DataInputStream(System.in);
        var out = new DataOutputStream(System.out);
        while (true) {
            long token = in.readLong();
            String action = in.readUTF();
            in.readUTF();
            in.skipNBytes(in.readInt());
            if (action.equals("exit")) return;
            if (action.equals("timeout")) Thread.sleep(10000);
            if (action.startsWith("parallel")) Thread.sleep(150);
            out.writeLong(action.equals("stale") ? token + 1 : token);
            out.writeByte(action.equals("invalid") ? 2 : action.endsWith("yes") ? 1 : 0);
            out.flush();
        }
    }

    private static boolean call(MatcherPool pool, String id) throws Exception {
        return pool.match(id, new byte[10], "NENMNSNEN");
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            fixture();
            return;
        }
        var children = new ArrayList<Process>();
        var pool = new MatcherPool(() -> {
            var p = new ProcessBuilder(JavaProcess.command(
                    MatcherResponseTest.class.getName(), "child"))
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            children.add(p);
            return p;
        }, 2000);
        try (pool) {
            pool.warmUp();
            if (!call(pool, "yes") || call(pool, "no") || children.size() != 1)
                throw new AssertionError("Reuse failed");
            for (String bad : List.of("invalid", "stale", "exit", "timeout")) {
                int before = children.size();
                try {
                    call(pool, bad);
                    throw new AssertionError("Accepted " + bad);
                } catch (IOException expected) {
                    if (bad.equals("timeout") && !(expected.getCause() instanceof TimeoutException))
                        throw expected;
                }
                if (!call(pool, "yes") || children.size() != before + 1)
                    throw new AssertionError("Recovery failed");
            }
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var jobs = new ArrayList<Future<Boolean>>();
                for (int i = 0; i < MatcherPool.LIMIT; i++) {
                    boolean expected = i % 2 == 0;
                    jobs.add(executor.submit(() ->
                            call(pool, expected ? "parallel_yes" : "parallel_no") == expected));
                }
                for (var job : jobs) if (!job.get()) throw new AssertionError("Mixed responses");
            }
        }
        for (Process p : children)
            if (!p.waitFor(3, TimeUnit.SECONDS)) throw new AssertionError("Leaked worker");
        try {
            call(pool, "yes");
            throw new AssertionError("Pool reopened");
        } catch (IOException expected) {
        }
        System.out.println("PASS reuse, isolation, invalid/stale replies, crash, timeout, shutdown");
    }
}
