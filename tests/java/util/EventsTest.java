package util;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.nio.file.*;
import java.rmi.ServerException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import util.Events.Code;

public final class EventsTest {
    private static final String SECRET = "EMP99887 password=FAKE_SECRET\nBearer FAKE_TOKEN /private/photo.face";

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Invalid operational log");
    }

    private static JsonObject parse(String line) {
        for (String word : SECRET.split("\\s+")) check(!line.contains(word));
        var data = JsonParser.parseString(line).getAsJsonObject();
        Instant.parse(data.get("time").getAsString());
        check(UUID.fromString(data.get("trace").getAsString()).version() == 4);
        check(data.get("pid").getAsLong() > 0);
        return data;
    }

    public static void main(String[] args) throws Exception {
        var sql = new SQLException(SECRET, "28000", 1045);
        sql.addSuppressed(new IOException(SECRET));
        var failure = Events.remote(Code.AUTH_RECORD, new ExecutionException(SECRET, sql));
        String trace = Events.clientFailure(new ServerException(SECRET, failure));
        check(failure.getMessage().equals("FRACS incident " + trace));
        Events.http(Code.API_COMMIT, SECRET, 503, 19, new IOException(SECRET, new TimeoutException(SECRET)));
        Events.error(Code.BACKUP, new Events.ProcessFailure(7));
        Events.health(SECRET, false);
        var cycle = new SQLException(SECRET, SECRET);
        cycle.initCause(new IOException(SECRET, cycle));
        Events.error(Code.DB_CHECK, cycle);

        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) threads.submit(() -> Events.warn(Code.AUTH_BUSY, null));
        }
        Path folder = Path.of(System.getenv("FRACS_LOG_DIR"));
        try (var files = Files.list(folder)) {
            var file = files.filter(f -> f.toString().endsWith(".jsonl")).findFirst().orElseThrow();
            var rows = Files.readAllLines(file).stream().map(EventsTest::parse).toList();
            check(rows.size() == 46);
            var first = rows.getFirst();
            check(first.get("event").getAsString().equals("AUTH_RECORD"));
            check(first.get("cause").getAsString().equals("SQLException"));
            check(first.get("dbCode").getAsInt() == 1045);
            check(first.get("sqlState").getAsString().equals("28000"));
            check(first.get("suppressed").getAsInt() == 1);
            check(first.get("at").getAsString().contains("EventsTest"));
            check(first.get("level").getAsString().equals("ERROR"));
            check(first.get("trace").getAsString().equals(trace));
            check(rows.get(1).get("trace").getAsString().equals(trace));
            check(rows.get(2).get("timeout").getAsBoolean());
            check(rows.get(2).get("status").getAsInt() == 503);
            check(rows.get(3).get("exit").getAsInt() == 7);
            check(rows.stream().map(o -> o.get("trace").getAsString()).distinct().count() == 45);
        }

        var cmd = new ProcessBuilder(JavaProcess.command("ops.Backup", "restore", "missing", "bad"));
        cmd.environment().remove("FRACS_LOG_DIR");
        cmd.environment().put("BACKUP_KEY", SECRET);
        var child = cmd.start();
        try {
            check(child.waitFor(8, TimeUnit.SECONDS) && child.exitValue() == 1);
            check(child.getInputStream().read() == -1);
            var lines = child.errorReader().lines().toList();
            check(lines.size() == 1 && parse(lines.getFirst()).get("event").getAsString().equals("RESTORE"));
        } finally {
            child.destroyForcibly();
        }
        System.out.println("PASS structured logs, correlation, redaction, concurrent writes and CLI failure");
    }
}
