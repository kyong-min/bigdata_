package util;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.sql.SQLException;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Pattern;

/** A pool needs the trust store until its last physical connection is closed. */
public final class MySqlTls implements AutoCloseable {
    private static final Pattern URL = Pattern.compile(
            "jdbc:mysql://([A-Za-z0-9.-]+)(?::([0-9]{1,5}))?/([A-Za-z0-9_]{1,64})");
    private Path store;

    public void configure(String url, String ca, Properties props) throws SQLException {
        var endpoint = URL.matcher(url);
        if (!endpoint.matches()) throw new SQLException("Invalid MySQL URL", "CFG03");
        int port = endpoint.group(2) == null ? 3306 : Integer.parseInt(endpoint.group(2));
        if (port < 1 || port > 65535) throw new SQLException("Invalid port", "CFG03");
        String host = endpoint.group(1);
        props.setProperty("tlsVersions", "TLSv1.2,TLSv1.3");
        props.setProperty("allowPublicKeyRetrieval", "false");
        if (ca == null && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1"))) {
            props.setProperty("sslMode", "REQUIRED");
            return;
        }
        if (ca == null || ca.isBlank()) throw new SQLException("Missing MySQL CA", "CFG04");
        try {
            Path path = Path.of(ca);
            if (!path.isAbsolute() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid CA path");
            var trust = KeyStore.getInstance("PKCS12");
            trust.load(null, null);
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                for (var cert : CertificateFactory.getInstance("X.509").generateCertificates(input)) {
                    var root = (X509Certificate) cert;
                    root.checkValidity();
                    if (root.getBasicConstraints() < 0) throw new IOException("Expected CA");
                    trust.setCertificateEntry("ca" + trust.size(), root);
                }
            }
            if (trust.size() == 0) throw new IOException("Empty CA");
            String password = UUID.randomUUID().toString();
            store = Files.createTempFile("fracs-db-", ".p12",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            try (var out = Files.newOutputStream(store, LinkOption.NOFOLLOW_LINKS)) {
                trust.store(out, password.toCharArray());
            }
            props.setProperty("sslMode", "VERIFY_IDENTITY");
            props.setProperty("fallbackToSystemTrustStore", "false");
            props.setProperty("trustCertificateKeyStoreUrl", store.toUri().toString());
            props.setProperty("trustCertificateKeyStoreType", "PKCS12");
            props.setProperty("trustCertificateKeyStorePassword", password);
        } catch (Exception e) {
            close();
            throw new SQLException("Invalid MySQL CA", "CFG04", e);
        }
    }

    @Override
    public void close() {
        if (store == null) return;
        try {
            Files.deleteIfExists(store);
        } catch (IOException e) {
            System.getLogger("MySqlTls").log(System.Logger.Level.WARNING,
                    "Cannot remove temporary MySQL trust store");
        }
        store = null;
    }
}
