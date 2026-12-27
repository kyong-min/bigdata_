package util;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.rmi.RemoteException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.logging.*;

/** Operational events only. Never serialize a Throwable, request, or user-provided message. */
public final class Events {
    public enum Code {
        FILE_PERMISSIONS, LOG_FILE_UNAVAILABLE, PLATFORM_CHECK, NATIVE_CHECK, SERVER_READY, SERVER_START, STARTUP_OK, DB_READY, DB_CHECK, MODEL_READY, MODEL_CHECK,
        NO_ENROLLMENTS, TLS_STORE_DELETE, RETIRED_PURGE, RETIRED_PURGED,
        AUTH_LOOKUP, AUTH_MATCH, AUTH_RECORD, AUTH_BUSY, AUTH_INTERRUPTED, AUTH_TIMING,
        CLIENT_CONNECT, CLIENT_CAPTURE, CLIENT_NATIVE, CLIENT_REQUEST, CLIENT_START, LAUNCHER,
        ENROLLMENT_ACCESS, ADMIN_HISTORY, ADMIN_SEARCH, ADMIN_UPDATE, ADMIN_STATUS,
        API_START, API_READY, API_START_ENROLLMENT, API_REVIEW, API_COMMIT, API_STATUS,
        API_REQUEST, API_RESPONSE, API_DB_PROBE, API_AI_PROBE, ENROLL, MAINTENANCE,
        BACKUP, RESTORE, VERIFY_ARCHIVE, BACKUP_SCHEDULE, BACKUP_CHILD_STUCK,
        MONITOR, HEALTH_CHANGE, ALERT_DELIVERY_FAILED, WEBHOOK_DISABLED, INVALID_MONITOR_STATE,
        LAUNCH_CONFIG, FACE_EVALUATE, FACE_VISION, MATCHER, DB_PROBE
    }

    private static final Logger LOG = Logger.getAnonymousLogger();
    static {
        LOG.setUseParentHandlers(false);
        LOG.setLevel(Level.INFO);
        attach(new ConsoleHandler());
        String directory = System.getenv("FRACS_LOG_DIR");
        if (directory != null) {
            try {
                var dir = face.Filesafe.privatePath(Path.of(directory));
                String pattern = dir.toString().replace("%", "%%") + "/fracs-%u-%g.jsonl";
                attach(new FileHandler(pattern, 5_000_000, 5, true));
            } catch (IOException | RuntimeException failure) {
                warn(Code.LOG_FILE_UNAVAILABLE, failure);
            }
        }
    }

    private Events() {}

    public static void attach(Handler handler) {
        handler.setLevel(Level.INFO);
        handler.setFormatter(new Formatter() {
            @Override public String format(LogRecord record) {
                return record.getMessage() + System.lineSeparator();
            }
        });
        LOG.addHandler(handler);
    }

    public static String id() {
        return UUID.randomUUID().toString();
    }

    private static String checked(String value) {
        return value != null && value.matches("[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")
                ? value : id();
    }

    private static JsonObject event(Code code) {
        var data = new JsonObject();
        if (code == Code.RESTORE) data.addProperty("target", "isolated");
        data.addProperty("time", Instant.now().toString());
        data.addProperty("event", code.name());
        data.addProperty("pid", ProcessHandle.current().pid());
        return data;
    }

    private static String emit(JsonObject data, Level level, String reference, Throwable error) {
        String trace = checked(reference);
        if (level == Level.SEVERE && "RESTORE".equals(data.get("event").getAsString()))
            data.addProperty("hint", "Keep incomplete recovery DB isolated. Retry with a new name.");
        data.addProperty("trace", trace);
        data.addProperty("level", level == Level.SEVERE ? "ERROR" : level == Level.WARNING ? "WARN" : "INFO");
        Throwable cause = error;
        for (int i = 0; cause != null && i < 12; i++, cause = cause.getCause()) {
            if (i == 0) data.addProperty("exception", cause.getClass().getSimpleName());
            data.addProperty("cause", cause.getClass().getSimpleName());
            if (cause instanceof SQLException sql) {
                if (!data.has("hint")) data.addProperty("hint", DatabaseCheck.describe(sql));
                String state = sql.getSQLState();
                if (state != null && state.matches("[A-Z0-9]{5}")) data.addProperty("sqlState", state);
                if (sql.getErrorCode() != 0) data.addProperty("dbCode", sql.getErrorCode());
            }
            if (cause.getSuppressed().length > 0) {
                data.addProperty("suppressed", cause.getSuppressed().length);
                data.addProperty("secondary", cause.getSuppressed()[0].getClass().getSimpleName());
            }
            if (cause instanceof ProcessFailure process) data.addProperty("exit", process.exit);
            if (cause instanceof TimeoutException || cause instanceof java.net.SocketTimeoutException
                    || cause instanceof java.net.http.HttpTimeoutException
                    || cause instanceof java.sql.SQLTimeoutException) data.addProperty("timeout", true);
            for (var frame : cause.getStackTrace()) {
                if (frame.getClassName().matches("(admin|client|server|registration|ops|face|util|launcher)\\.[A-Za-z0-9_.$]+")
                        && frame.getMethodName().matches("[A-Za-z0-9_$<>]+")) {
                    data.addProperty("at", frame.getClassName() + "." + frame.getMethodName()
                            + ":" + frame.getLineNumber());
                    break;
                }
            }
        }
        LOG.log(level, data.toString());
        return trace;
    }

    public static void info(Code code) { emit(event(code), Level.INFO, null, null); }
    public static String warn(Code code, Throwable e) { return emit(event(code), Level.WARNING, null, e); }
    public static String error(Code code, Throwable e) { return emit(event(code), Level.SEVERE, null, e); }

    public static void http(Code code, String trace, int status, long millis, Throwable e) {
        var data = event(code);
        data.addProperty("status", status);
        data.addProperty("elapsedMs", millis);
        emit(data, status >= 500 ? Level.SEVERE : status >= 400 ? Level.WARNING : Level.INFO, trace, e);
    }

    public static void timing(boolean slow, long capture, long roundTrip) {
        var data = event(Code.AUTH_TIMING);
        data.addProperty("slow", slow);
        data.addProperty("captureMs", capture);
        data.addProperty("serverMs", roundTrip);
        data.addProperty("totalMs", capture + roundTrip);
        emit(data, Level.INFO, null, null);
    }

    public static void purged(int count) {
        var data = event(Code.RETIRED_PURGED);
        data.addProperty("count", count);
        emit(data, Level.INFO, null, null);
    }

    public static void health(String status, boolean healthy) {
        var data = event(Code.HEALTH_CHANGE);
        String issue = "(api|db|ai)=(OK|WAIT|FAIL|STALE|DOWN|CONFIG|TLS|DENIED|ERROR)";
        if (status.length() < 180 && java.util.Arrays.stream(status.split(" "))
                .allMatch(s -> s.matches("RESTART|HEALTHY|certificate_days<=[0-9]{1,2}|" + issue)))
            data.addProperty("status", status);
        emit(data, healthy ? Level.INFO : Level.WARNING, null, null);
    }

    public static void platformCheck() {
        var platform = RuntimePlatform.current();
        var data = event(Code.PLATFORM_CHECK);
        data.addProperty("platform", platform.id());
        data.addProperty("mediaPipeBinding", platform.hasMediaPipeBinding());
        data.addProperty("openCvBinding", platform.hasOpenCvBinding());
        emit(data, platform.hasVisionBindings() ? Level.INFO : Level.SEVERE, null, null);
    }

    public static void modelCheck(int exit, Throwable failure) {
        var data = event(Code.MODEL_CHECK);
        data.addProperty("exit", exit);
        emit(data, Level.SEVERE, null, failure);
    }

    public static final class ProcessFailure extends IOException {
        private final int exit;
        public ProcessFailure(int exit) { this.exit = exit; }
    }

    public static final class ApiFailure extends IOException {
        private final String trace;
        private final int status;

        public ApiFailure(String trace, int status) {
            this.trace = checked(trace);
            this.status = status;
        }
    }

    public static RemoteException remote(Code code, Throwable e) {
        String trace = code == Code.AUTH_BUSY ? warn(code, e) : error(code, e);
        return new RemoteException("FRACS incident " + trace);
    }

    public static String clientFailure(RemoteException e) {
        Throwable t = e;
        for (int i = 0; t instanceof RemoteException remote && i < 8; i++, t = t.getCause()) {
            if (remote.getCause() != null) continue;
            String message = remote.getMessage();
            if (message != null && message.startsWith("FRACS incident "))
                return emit(event(Code.CLIENT_REQUEST), Level.WARNING,
                        message.substring("FRACS incident ".length()), e);
        }
        return warn(Code.CLIENT_REQUEST, e);
    }

    @FunctionalInterface
    public interface Action { void run() throws Exception; }

    public static void cli(Code code, Action action) {
        try {
            action.run();
        } catch (Exception | LinkageError e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            if (e instanceof ApiFailure api) {
                var data = event(code);
                data.addProperty("status", api.status);
                emit(data, api.status >= 500 ? Level.SEVERE : Level.WARNING, api.trace, e);
            } else {
                error(code, e);
            }
            System.exit(e instanceof TimeoutException ? 124 : 1);
        }
    }
}
