package server;

import util.JavaProcess;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** A process is leased exclusively until one complete, correlated reply arrives. */
final class MatcherPool implements AutoCloseable {
    static final int LIMIT = 4;
    private static final class ReferenceUnavailable extends IOException {}
    private static final class ReferenceDecryptionFailed extends IOException {}
    interface Launcher {
        Process start() throws IOException;
    }

    private final Launcher launcher;
    private final long timeoutMillis;
    private final Deque<Process> idle = new ArrayDeque<>();
    private final Set<Process> workers = new HashSet<>();
    private boolean closed;

    MatcherPool() {
        this(() -> JavaProcess.matcher("--worker").start(), 15_000);
    }

    MatcherPool(Launcher launcher, long timeoutMillis) {
        this.launcher = launcher;
        this.timeoutMillis = timeoutMillis;
    }

    synchronized void warmUp() throws IOException {
        if (workers.isEmpty()) idle.add(acquire());
    }

    private synchronized Process acquire() throws IOException {
        if (closed) throw new IOException("Matcher pool closed");
        while (!idle.isEmpty()) {
            Process worker = idle.removeFirst();
            if (worker.isAlive()) return worker;
            workers.remove(worker);
        }
        if (workers.size() >= LIMIT) throw new IOException("Matcher pool busy");
        Process worker = launcher.start();
        workers.add(worker);
        return worker;
    }

    private synchronized void release(Process worker, boolean reusable) {
        if (reusable && !closed && worker.isAlive()) {
            idle.addFirst(worker);
        } else {
            workers.remove(worker);
            // Avoid waiting for a blocked writer to release the stdin stream lock.
            worker.toHandle().destroyForcibly();
        }
    }

    boolean match(String id, byte[] packet, String poses) throws IOException, InterruptedException {
        Process worker = acquire();
        boolean reusable = false;
        try {
            var exchange = new FutureTask<>(() -> exchange(worker, id, packet, poses));
            Thread.startVirtualThread(exchange);
            boolean result = exchange.get(timeoutMillis, TimeUnit.MILLISECONDS);
            reusable = true;
            return result;
        } catch (TimeoutException e) {
            throw new IOException("Face matcher timed out", e);
        } catch (ExecutionException e) {
            throw new IOException("Face matcher communication failed", e.getCause());
        } finally {
            release(worker, reusable);
        }
    }

    private static boolean exchange(Process worker, String id, byte[] packet, String poses)
            throws IOException {
        long request = ThreadLocalRandom.current().nextLong();
        var out = new DataOutputStream(worker.getOutputStream());
        out.writeLong(request);
        out.writeUTF(id);
        out.writeUTF(poses);
        out.writeInt(packet.length);
        out.write(packet);
        out.flush();
        var in = new DataInputStream(worker.getInputStream());
        if (in.readLong() != request) throw new IOException("Mismatched matcher response");
        return switch (in.readUnsignedByte()) {
            case 0 -> false;
            case 1 -> true;
            case 2 -> throw new ReferenceUnavailable();
            case 3 -> throw new ReferenceDecryptionFailed();
            default -> throw new IOException("Invalid matcher response");
        };
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (Process worker : workers) worker.toHandle().destroyForcibly();
        workers.clear();
        idle.clear();
    }
}
