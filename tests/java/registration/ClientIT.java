package registration;

import static registration.RegistryIT.*;

import face.*;

import java.util.*;

public final class ClientIT {
    static String token;

    static com.google.gson.JsonObject call(String action, String ticket, String body, int expected)
            throws Exception {
        var reply = Transport.call(action, token, ticket, body.getBytes());
        String trace = reply.headers().firstValue("X-Request-ID").orElseThrow();
        check(UUID.fromString(trace).version() == 4);
        if (expected != 200) check(reply.body().equals("{\"error\":\"registration unavailable\"}"));
        if (reply.statusCode() != expected)
            throw new AssertionError(
                    action + " got " + reply.statusCode() + " expected " + expected);
        return com.google.gson.JsonParser.parseString(reply.body()).getAsJsonObject();
    }

    static String start() throws Exception {
        return call("start", "", "F", 200).get("token").getAsString();
    }

    public static void main(String[] args) throws Exception {
        check(System.getenv().keySet().stream().noneMatch(k -> k.startsWith("FACE_REGISTRY_")));
        var trust =
                javax.net.ssl.TrustManagerFactory.getInstance(
                        javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        trust.init(Transport.trust("REG_API_CA"));
        var context = javax.net.ssl.SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        try (var client = java.net.http.HttpClient.newBuilder().sslContext(context).build()) {
            var request =
                    java.net.http.HttpRequest.newBuilder(
                                    java.net.URI.create(
                                            "https://127.0.0.1:"
                                                    + Filesafe.env("REG_API_PORT")
                                                    + "/v1/status"))
                            .GET()
                            .build();
            deny(
                    java.io.IOException.class,
                    () ->
                            client.send(
                                    request, java.net.http.HttpResponse.BodyHandlers.discarding()));
        }
        token = "0".repeat(64);
        call("start", "", "F", 403);
        token = Filesafe.secret("REG_API_TOKEN_FILE");
        String ticket = start();
        call("commit", ticket, "{}", 403);
        call("review", ticket, "bad", 422);
        call("review", ticket, "bad", 403);
        if (args[0].equals("live")) {
            byte[] frames = new byte[4 + interface_.AuthService.SAMPLES * 240 * 320 * 3];
            java.nio.ByteBuffer.wrap(frames).putShort((short) 240).putShort((short) 320);
            check(Transport.call("review", token, start(), frames).statusCode() == 422);
            return;
        }
        call("review", start(), "duplicate", 409);
        var fail = call("review", start(), "fixture", 200);
        call("commit", fail.get("token").getAsString(), "{\"local\":{},\"badge\":false}", 409);
        var result = call("review", start(), "fixture", 200);
        byte[] jpeg = Base64.getDecoder().decode(result.get("jpeg").getAsString());
        check(Templates.portrait(jpeg).length + 1032 == jpeg.length);
        Enroll.publish("F", result, jpeg);
        check(Arrays.equals(jpeg, Filesafe.decrypt("F")));
        call("commit", result.get("token").getAsString(), "{}", 403);
        call("start", "", "F", 409);
        System.out.println("PASS Java mTLS API station, approval, duplicate, replay, ciphertext");
    }
}
