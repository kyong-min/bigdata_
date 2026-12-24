package ops;

import util.PrivateFiles;

import util.Events;
import util.Events.Code;

import static registration.Transport.JSON;

import face.Filesafe;

import registration.Transport;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.cert.X509Certificate;
import java.time.*;
import java.util.*;
import java.util.logging.*;

import javax.net.ssl.*;

public final class Monitor {
    record Report(String instance, String db, String ai, int age) {}

    public record Status(
            String api, String db, String ai, Integer days, Integer age, String instance) {
        public String display() {
            return String.join(
                    " ",
                    api,
                    db,
                    ai,
                    days == null ? "None" : days.toString(),
                    age == null ? "None" : age.toString());
        }
    }

    record State(List<String> issues, String instance, long sent, boolean retry) {}


    private static int days(X509Certificate cert) {
        return Math.toIntExact(
                Math.floorDiv(
                        cert.getNotAfter().getTime() - System.currentTimeMillis(), 86400000L));
    }

    public static Status inspect() {
        Integer remaining = null;
        String error = "CONFIG";
        try {
            for (String k : List.of("REG_API_CERT", "REG_API_CA"))
                for (var c : Transport.certificates(k))
                    remaining =
                            Math.min(remaining == null ? Integer.MAX_VALUE : remaining, days(c));
            var response =
                    Transport.call("status", Filesafe.secret("REG_STATUS_TOKEN_FILE"), "", null);
            var server =
                    (X509Certificate) response.sslSession().orElseThrow().getPeerCertificates()[0];
            remaining = Math.min(remaining, days(server));
            if (response.statusCode() == 200) {
                var data = JSON.fromJson(response.body(), Report.class);
                var valid = Set.of("OK", "FAIL", "WAIT", "STALE");
                if (data.age >= 0
                        && data.instance.matches("[a-f0-9]{16}")
                        && valid.contains(data.db)
                        && valid.contains(data.ai))
                    return new Status("OK", data.db, data.ai, remaining, data.age, data.instance);
            }
            error = response.statusCode() == 403 ? "DENIED" : "ERROR";
        } catch (SSLException e) {
            error = "TLS";
        } catch (NoSuchFileException | AccessDeniedException e) {
            error = "CONFIG";
        } catch (java.io.IOException e) {
            error = "DOWN";
        } catch (Exception e) {
            error = "CONFIG";
        }
        return new Status(error, "UNKNOWN", "UNKNOWN", remaining, null, null);
    }

    private static void send(String event) throws Exception {
        URI uri = URI.create(Filesafe.secret("REG_ALERT_URL_FILE"));
        if (!"https".equals(uri.getScheme())
                || uri.getUserInfo() != null
                || uri.getFragment() != null) throw new SecurityException();
        var req =
                HttpRequest.newBuilder(uri)
                        .header("Content-Type", "application/json")
                        .timeout(Duration.ofSeconds(5))
                        .POST(
                                HttpRequest.BodyPublishers.ofString(
                                        JSON.toJson(
                                                Map.of(
                                                        "text",
                                                        "FRACS registration API | " + event))))
                        .build();
        try (var client = HttpClient.newHttpClient()) {
            if (client.send(req, HttpResponse.BodyHandlers.discarding()).statusCode() / 100 != 2)
                throw new java.io.IOException();
        }
    }

    static List<String> issues(Status status) {
        List<String> issues = new ArrayList<>();
        if (!"OK".equals(status.api)) issues.add("api=" + status.api);
        for (var e : Map.of("db", status.db, "ai", status.ai).entrySet())
            if (!Set.of("UNKNOWN", "OK").contains(e.getValue()))
                issues.add(e.getKey() + "=" + e.getValue());
        if (status.days != null)
            for (int d : new int[] {0, 1, 7, 14, 30})
                if (status.days <= d) {
                    issues.add("certificate_days<=" + d);
                    break;
                }
        Collections.sort(issues);
        return issues;
    }

    interface Alert {
        void send(String event) throws Exception;
    }

    static State observe(Status s, State old, Alert alert, long now) {
        var issues = issues(s);
        String instance = s.instance == null ? old.instance : s.instance;
        boolean restart = old.instance != null && !old.instance.equals(instance);
        boolean change = restart || !issues.equals(old.issues);
        String event =
                (restart ? "RESTART " : "")
                        + (issues.isEmpty() ? "HEALTHY" : String.join(" ", issues));
        if (change) Events.health(event, issues.isEmpty());
        long last = old.sent;
        boolean retry = false;
        if (alert != null && (change || old.retry || (!issues.isEmpty() && now - last >= 86400))) {
            try {
                alert.send(event);
                last = now;
            } catch (Exception failure) {
                Events.warn(Code.ALERT_DELIVERY_FAILED, failure);
                retry = true;
            }
        }
        return new State(issues, instance, last, retry);
    }

    public static void main(String[] args) {
        Events.cli(Code.MONITOR, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("gui")) {
            System.out.println(inspect().display());
            return;
        }
        Path dir = Filesafe.privatePath(Path.of(Filesafe.env("REG_MONITOR_DIR")));
        var handler = new FileHandler(dir.resolve("events-%g.log").toString(), 1_000_000, 6, true);
        Events.attach(handler);
        Alert alert = System.getenv("REG_ALERT_URL_FILE") == null ? null : Monitor::send;
        if (alert == null) Events.warn(Code.WEBHOOK_DISABLED, null);
        var file = dir.resolve("state.json");
        State state = new State(List.of(), null, 0, false);
        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            try {
                PrivateFiles.checkWindows(file);
                State saved = JSON.fromJson(Files.readString(file), State.class);
                if (saved != null && saved.issues != null) state = saved;
            } catch (com.google.gson.JsonParseException e) {
                Events.warn(Code.INVALID_MONITOR_STATE, e);
            }
        }
        while (true) {
            state = observe(inspect(), state, alert, Instant.now().getEpochSecond());
            Path tmp = PrivateFiles.temporary(dir, "status-", ".tmp");
            Files.writeString(tmp, JSON.toJson(state));
            Files.move(
                    tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            Thread.sleep(60000);
        }
    }
}
