package ops;

import util.Events;
import util.Events.Code;

import com.google.gson.*;

import util.JavaProcess;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class LaunchJobs {
    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String xml(Object v) {
        if (v instanceof Map<?, ?> m) {
            var out = new StringBuilder("<dict>");
            m.forEach(
                    (k, value) ->
                            out.append("<key>")
                                    .append(escape(k.toString()))
                                    .append("</key>")
                                    .append(xml(value)));
            return out.append("</dict>").toString();
        }
        if (v instanceof List<?> list)
            return "<array>"
                    + String.join("", list.stream().map(LaunchJobs::xml).toList())
                    + "</array>";
        if (v instanceof Boolean b) return b ? "<true/>" : "<false/>";
        if (v instanceof Number n) return "<integer>" + n + "</integer>";
        return "<string>" + escape(v.toString()) + "</string>";
    }

    static String plist(Map<String, Object> settings) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<plist version=\"1.0\">"
                + xml(settings)
                + "</plist>\n";
    }

    static Map<String, Object> job(
            String label, String main, Map<String, String> env, String... args) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("Label", label);
        settings.put("ProgramArguments", JavaProcess.command(main, args));
        settings.put("WorkingDirectory", Path.of("").toAbsolutePath().toString());
        settings.put("EnvironmentVariables", env);
        settings.put("Umask", 63);
        return settings;
    }

    public static void main(String[] args) {
        Events.cli(Code.LAUNCH_CONFIG, () -> runCommand(args));
    }

    private static void runCommand(String[] args) throws Exception {
        var config = JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject();
        Path out = Path.of(args[1]);
        var users = new HashSet<String>();
        var jobs = new LinkedHashMap<String, String>();
        for (String role : List.of("api", "monitor")) {
            boolean api = role.equals("api");
            var entry = config.getAsJsonObject(role);
            String user = entry.get("user").getAsString();
            if (!user.matches("[a-z_][a-z0-9_-]*") || user.equals("root") || !users.add(user))
                throw new IllegalArgumentException();
            var required =
                    new HashSet<>(
                            List.of(
                                    "REG_API_CA",
                                    "REG_API_CERT",
                                    "REG_API_KEY",
                                    "REG_STATUS_TOKEN_FILE"));
            required.addAll(
                    api
                            ? List.of(
                                    "REG_API_ACCOUNTS",
                                    "FACE_REGISTRY_HOST",
                                    "FACE_REGISTRY_KEY_FILE")
                            : List.of("REG_API_HOST", "REG_MONITOR_DIR"));
            var allowed = new HashSet<>(required);
            allowed.add("REG_API_PORT");
            allowed.add("FRACS_LOG_DIR");
            allowed.addAll(
                    api
                            ? List.of(
                                    "REG_API_BIND",
                                    "FACE_REGISTRY_PORT",
                                    "FACE_REGISTRY_DB",
                                    "FACE_REGISTRY_CA")
                            : List.of("REG_ALERT_URL_FILE"));
            var env = new HashMap<String, String>();
            for (var pair : entry.getAsJsonObject("env").entrySet()) {
                String k = pair.getKey(), v = pair.getValue().getAsString();
                if (!allowed.contains(k)
                        || v.isBlank()
                        || k.matches(".*_(FILE|CA|CERT|KEY|DIR|ACCOUNTS)")
                                && !Path.of(v).isAbsolute()) throw new IllegalArgumentException(k);
                env.put(k, v);
            }
            if (!env.keySet().containsAll(required))
                throw new IllegalArgumentException("Missing environment");
            String label = "kr.fracs.registration." + role;
            var settings = job(label, api ? "registration.RegistrationServer" : "ops.Monitor", env);
            settings.putAll(
                    Map.of(
                            "UserName",
                            user,
                            "RunAtLoad",
                            true,
                            "KeepAlive",
                            true,
                            "ThrottleInterval",
                            15,
                            "ExitTimeOut",
                            30));
            jobs.put(label, plist(settings));
        }
        Files.createDirectories(out);
        for (var job : jobs.entrySet())
            Files.writeString(
                    out.resolve(job.getKey() + ".plist"),
                    job.getValue(),
                    StandardOpenOption.CREATE_NEW);
    }
}
