package registration;

import static face.Filesafe.env;

import com.google.gson.*;

import face.Filesafe;

import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.*;

import javax.net.ssl.*;

public final class Transport {
    public static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();

    static final String ENROLLERS = "fracs-enrollers";

    private Transport() {}

    public static List<X509Certificate> certificates(String var) throws Exception {
        try (var in = Files.newInputStream(Path.of(env(var)))) {
            return CertificateFactory.getInstance("X.509").generateCertificates(in).stream()
                    .map(X509Certificate.class::cast)
                    .toList();
        }
    }

    public static KeyStore trust(String var) throws Exception {
        var ca = KeyStore.getInstance("PKCS12");
        ca.load(null, null);
        for (var c : certificates(var)) ca.setCertificateEntry("ca" + ca.size(), c);
        if (ca.size() == 0) throw new CertificateException();
        return ca;
    }

    public static SSLContext context() throws Exception {
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trust("REG_API_CA"));
        var chain = certificates("REG_API_CERT").toArray(X509Certificate[]::new);
        String pem = Files.readString(Filesafe.privatePath(Path.of(env("REG_API_KEY"))));
        byte[] der =
                Base64.getDecoder()
                        .decode(
                                pem.replace("-----BEGIN PRIVATE KEY-----", "")
                                        .replace("-----END PRIVATE KEY-----", "")
                                        .replaceAll("\\s", ""));
        var key =
                KeyFactory.getInstance(chain[0].getPublicKey().getAlgorithm())
                        .generatePrivate(new PKCS8EncodedKeySpec(der));
        var store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry("tls", key, new char[0], chain);
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, new char[0]);
        var ctx = SSLContext.getInstance("TLS");
        ctx.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return ctx;
    }

    public static HttpResponse<String> call(String path, String token, String ticket, byte[] body)
            throws Exception {
        if (!token.matches("[0-9a-f]{64}")) throw new SecurityException();
        var uri =
                new URI(
                        "https",
                        null,
                        env("REG_API_HOST"),
                        Integer.parseInt(System.getenv().getOrDefault("REG_API_PORT", "8443")),
                        "/v1/" + path,
                        null,
                        null);
        var req =
                HttpRequest.newBuilder(uri)
                        .header("Authorization", "Bearer " + token)
                        .timeout(Duration.ofSeconds(body == null ? 6 : 40));
        if (body != null)
            req.header("X-Ticket", ticket).POST(HttpRequest.BodyPublishers.ofByteArray(body));
        try (var client =
                HttpClient.newBuilder()
                        .sslContext(context())
                        .version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build()) {
            return client.send(
                    req.build(),
                    HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    public static void requireAdmin() throws Exception {
        // Use the actual filesystem provider, independent of configurable OS properties.
        if (FileSystems.getDefault().getSeparator().equals("\\")) {
            WindowsEnrollment.requireAdmin();
            return;
        }
        // Verify both process groups and current directory membership on Unix.
        String name = id("-un");
        if (!name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")
                || !Arrays.asList(id("-Gn").split(" ")).contains(ENROLLERS)
                || !Arrays.asList(id("-Gn", name).split(" ")).contains(ENROLLERS))
            throw new SecurityException("등록 담당자 권한이 필요합니다.");
    }

    private static String id(String... args) throws Exception {
        var cmd = new ArrayList<>(List.of("/usr/bin/id"));
        cmd.addAll(List.of(args));
        var p = new ProcessBuilder(cmd).start();
        String out = new String(p.getInputStream().readAllBytes()).strip();
        if (p.waitFor() != 0) throw new SecurityException();
        return out;
    }
}
