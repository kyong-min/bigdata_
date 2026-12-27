package registration;

import util.Events;
import util.Events.Code;

import static registration.Transport.JSON;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.gson.*;
import com.sun.net.httpserver.*;

import face.*;
import static interface_.AuthService.MAX_IMAGE_DIMENSION;

import org.opencv.core.*;

import util.AuthInput;
import util.JavaProcess;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;

public final class RegistrationServer {
    private static final int MAX_PACKET = 4 + interface_.AuthService.SAMPLES * MAX_IMAGE_DIMENSION * MAX_IMAGE_DIMENSION * 3;
    private static final SecureRandom RNG = new SecureRandom();
    private static final String INSTANCE = token().substring(0, 16);

    private record Ticket(
            Registry.Account account,
            List<String> employee,
            String poses,
            long expires,
            byte[] jpeg,
            Set<String> snapshot,
            List<Registry.Match> matches) {}

    private record Status(String db, String ai, long updated) {}

    private volatile Status status = new Status("WAIT", "WAIT", System.nanoTime());
    private final Map<String, Ticket> pending = new HashMap<>();
    private final ReentrantLock gate = new ReentrantLock();
    private final Vision engine;

    interface Processor {
        byte[] verify(String poses, byte[] packet) throws Exception;
    }

    private final Processor processor;

    RegistrationServer(Vision engine, Processor processor) {
        this.engine = engine;
        this.processor = processor == null ? this::verify : processor;
    }

    private static String token() {
        return HexFormat.of().formatHex(Filesafe.random(32));
    }

    private static long deadline(int seconds) {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }

    private synchronized void expire() {
        pending.values().removeIf(t -> System.nanoTime() - t.expires >= 0);
    }

    private synchronized String issue(Ticket ticket) {
        expire();
        pending.values().removeIf(t -> t.account.equals(ticket.account));
        if (pending.size() >= 64) throw new Denied(429);
        String id = token();
        pending.put(id, ticket);
        return id;
    }

    private synchronized Ticket take(String key, Registry.Account account, boolean commit) {
        Ticket t = pending.get(key);
        if (t == null || !t.account.equals(account) || (t.jpeg != null) != commit)
            throw new Denied(403);
        pending.remove(key);
        if (System.nanoTime() - t.expires >= 0) throw new Denied(410);
        return t;
    }

    private byte[] verify(String poses, byte[] packet) {
        if (packet.length < 4) throw new Denied(422);
        poses = Motion.steps(poses);
        var input = ByteBuffer.wrap(packet);
        int h = input.getShort(), w = input.getShort();
        if (Math.min(h, w) < 120 || Math.max(h, w) > MAX_IMAGE_DIMENSION || input.remaining() != poses.length() * h * w * 3)
            throw new Denied(422);
        var sequence = engine.new Sequence(null);
        Mat frame = new Mat(h, w, CvType.CV_8UC3);
        try {
            for (int i = 0; i < poses.length(); i++) {
                frame.put(0, 0, packet, 4 + i * h * w * 3, h * w * 3);
                if (sequence.accept(frame, poses.charAt(i)) != null) throw new Denied(422);
            }
            return sequence.portrait();
        } finally {
            frame.release();
        }
    }

    private static class Denied extends RuntimeException {
        final int code;

        Denied(int code) {
            this.code = code;
        }
    }

    private static String encoded(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    private Object process(Registry.Account account, String action, String key, byte[] packet)
            throws Exception {
        boolean commit = action.equals("commit");
        Ticket ticket = action.equals("start") ? null : take(key, account, commit);
        String emp = ticket == null ? new String(packet, UTF_8) : ticket.employee.getFirst();
        if (!AuthInput.isValidEmployeeId(emp)) throw new Denied(422);
        byte[] jpeg =
                ticket == null
                        ? null
                        : commit ? ticket.jpeg : processor.verify(ticket.poses, packet);
        try (var db = new Registry(account)) {
            if (db.rows.keySet().stream().anyMatch(emp::equalsIgnoreCase)) throw new Denied(409);
            var info = db.employee(emp, false);
            if (ticket == null) {
                StringBuilder poses = new StringBuilder("N");
                while (poses.length() < 9) poses.append("ESM".charAt(RNG.nextInt(3))).append('N');
                String token =
                        issue(
                                new Ticket(
                                        account,
                                        info,
                                        poses.toString(),
                                        deadline(75),
                                        null,
                                        null,
                                        null));
                return Map.of("token", token, "employee", info, "poses", poses.toString());
            }
            if (!info.equals(ticket.employee)) throw new Denied(409);
            var v = engine.templates(jpeg);
            var matches = db.compare(v);
            if (matches.size() > 8
                    || !matches.isEmpty() && matches.getFirst().score() >= Vision.MATCH)
                throw new Denied(409);
            if (!commit) {
                var reviews = new ArrayList<Object>();
                for (var m : matches)
                    reviews.add(
                            Map.of(
                                    "employee",
                                    m.candidate(),
                                    "branch",
                                    m.site(),
                                    "score",
                                    m.score(),
                                    "photo",
                                    encoded(Templates.portrait(db.photo(m.candidate())))));
                String token =
                        issue(
                                new Ticket(
                                        account,
                                        info,
                                        ticket.poses,
                                        deadline(300),
                                        jpeg,
                                        db.snapshot(),
                                        matches));
                return Map.of("token", token, "jpeg", encoded(jpeg), "reviews", reviews);
            }
            JsonObject approval =
                    JsonParser.parseString(new String(packet, UTF_8)).getAsJsonObject();
            if (!approval.keySet().equals(Set.of("local", "badge", "clear", "reviewed"))
                    || !new JsonPrimitive(true).equals(approval.get("badge"))
                    || !new JsonPrimitive(true).equals(approval.get("clear"))
                    || !JSON.toJsonTree(matches.stream().map(Registry.Match::candidate).toList())
                            .equals(approval.get("reviewed"))
                    || !ticket.snapshot.equals(db.snapshot())
                    || !ticket.matches.equals(matches)) throw new Denied(409);
            for (var local : approval.getAsJsonObject("local").entrySet()) {
                var row = db.rows.get(local.getKey());
                if (row == null
                        || !row.branch().equals(db.branch)
                        || !Filesafe.hash(db.photo(local.getKey()))
                                .equals(local.getValue().getAsString())) throw new Denied(409);
            }
            db.commit(info, jpeg, v.primary(), matches, true);
            return Map.of("saved", true);
        }
    }

    private Object dispatch(HttpExchange request) throws Exception {
        String path = request.getRequestURI().getPath();
        String auth = request.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.matches("Bearer [a-f0-9]{64}")) throw new Denied(401);
        if (path.equals("/v1/status") && request.getRequestMethod().equals("GET")) {
            if (System.getenv("REG_STATUS_TOKEN_FILE") == null) throw new Denied(404);
            if (!MessageDigest.isEqual(
                    auth.substring(7).getBytes(UTF_8),
                    Filesafe.secret("REG_STATUS_TOKEN_FILE").getBytes(UTF_8)))
                throw new Denied(403);
            Status s = status;
            long age = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - s.updated);
            return Map.of(
                    "instance",
                    INSTANCE,
                    "db",
                    age > 120 ? "STALE" : s.db,
                    "ai",
                    age > 120 ? "STALE" : s.ai,
                    "age",
                    age);
        }
        if (!request.getRequestMethod().equals("POST")) throw new Denied(405);
        int limit =
                switch (path) {
                    case "/v1/start" -> 20;
                    case "/v1/review" -> MAX_PACKET;
                    case "/v1/commit" -> 2097152;
                    default -> throw new Denied(404);
                };
        var account = Registry.accounts().get(Filesafe.hash(auth.substring(7).getBytes(UTF_8)));
        if (account == null) throw new Denied(403);
        var headers = request.getRequestHeaders();
        if (headers.containsKey("Transfer-Encoding") || !headers.containsKey("Content-Length"))
            throw new Denied(413);
        int n = Integer.parseInt(headers.getFirst("Content-Length"));
        if (n < 1 || n > limit) throw new Denied(413);
        if (!gate.tryLock()) throw new Denied(429);
        try {
            byte[] body = request.getRequestBody().readNBytes(n);
            if (body.length != n) throw new Denied(400);
            return process(account, path.substring(4), headers.getFirst("X-Ticket"), body);
        } finally {
            gate.unlock();
        }
    }

    private void handle(HttpExchange request) throws IOException {
        String trace = Events.id();
        long started = System.nanoTime();
        try (request) {
            Code operation = switch (request.getRequestURI().getPath()) {
                case "/v1/start" -> Code.API_START_ENROLLMENT;
                case "/v1/review" -> Code.API_REVIEW;
                case "/v1/commit" -> Code.API_COMMIT;
                case "/v1/status" -> Code.API_STATUS;
                default -> Code.API_REQUEST;
            };
            Throwable failure = null;
            int code = 200;
            Object result = Map.of("error", "registration unavailable");
            try {
                result = dispatch(request);
            } catch (Denied e) {
                code = e.code;
            } catch (IllegalArgumentException | JsonParseException | SecurityException e) {
                code = 422;
                failure = e;
            } catch (Exception e) {
                code = 503;
                failure = e;
            }
            if (code != 200 || operation != Code.API_STATUS)
                Events.http(operation, trace, code,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), failure);
            request.getResponseHeaders().set("X-Request-ID", trace);
            byte[] data = JSON.toJson(result).getBytes(UTF_8);
            request.getResponseHeaders().set("Cache-Control", "no-store");
            request.getResponseHeaders().set("Content-Type", "application/json");
            request.sendResponseHeaders(code, data.length);
            request.getResponseBody().write(data);
        } catch (IOException failure) {
            Events.http(Code.API_RESPONSE, trace, 500,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), failure);
            throw failure;
        }
    }

    private static String probe(String main) {
        Code code = main.equals("face.Vision") ? Code.API_AI_PROBE : Code.API_DB_PROBE;
        Process p = null;
        try {
            var builder =
                    new ProcessBuilder(JavaProcess.command(main))
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .redirectError(ProcessBuilder.Redirect.DISCARD);
            if (main.equals("face.Vision"))
                builder.environment()
                        .keySet()
                        .removeIf(k -> k.startsWith("REG_") || k.startsWith("FACE_"));
            p = builder.start();
            if (!p.waitFor(40, TimeUnit.SECONDS)) throw new TimeoutException();
            if (p.exitValue() == 0) return "OK";
            Events.warn(code, new Events.ProcessFailure(p.exitValue()));
            return "FAIL";
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Events.warn(code, e);
            return "FAIL";
        } finally {
            if (p != null && p.isAlive()) p.destroyForcibly();
        }
    }

    private void refresh() {
        var ai = CompletableFuture.supplyAsync(() -> probe("face.Vision"));
        status = new Status(probe("registration.DbProbe"), ai.join(), System.nanoTime());
    }

    void start() throws Exception {
        System.setProperty("sun.net.httpserver.maxReqTime", "20");
        System.setProperty("sun.net.httpserver.maxRspTime", "45");
        System.setProperty("jdk.httpserver.maxConnections", "32");
        var server =
                HttpsServer.create(
                        new InetSocketAddress(
                                System.getenv().getOrDefault("REG_API_BIND", "127.0.0.1"),
                                Integer.parseInt(
                                        System.getenv().getOrDefault("REG_API_PORT", "8443"))),
                        32);
        server.setHttpsConfigurator(
                new HttpsConfigurator(Transport.context()) {
                    public void configure(HttpsParameters p) {
                        var params = getSSLContext().getDefaultSSLParameters();
                        params.setNeedClientAuth(true);
                        p.setSSLParameters(params);
                    }
                });
        server.createContext("/v1/", this::handle);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        var checks = Executors.newScheduledThreadPool(2);
        checks.scheduleWithFixedDelay(this::expire, 5, 5, TimeUnit.SECONDS);
        if (System.getenv("REG_STATUS_TOKEN_FILE") != null)
            checks.scheduleWithFixedDelay(this::refresh, 0, 60, TimeUnit.SECONDS);
        Runtime.getRuntime()
                .addShutdownHook(
                        new Thread(
                                () -> {
                                    checks.shutdownNow();
                                    server.stop(1);
                                }));
        server.start();
        Events.info(Code.API_READY);
    }

    public static void main(String[] args) {
        Events.cli(Code.API_START, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        Transport.requireAdmin();
        new RegistrationServer(new Vision(), null).start();
    }
}
