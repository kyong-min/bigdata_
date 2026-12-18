package util;

import java.sql.*;
import java.util.Properties;

public final class MySqlTlsTest {
    private static void reject(String url, String ca, String state) throws Exception {
        try (var tls = new MySqlTls()) {
            tls.configure(url, ca, new Properties());
            throw new AssertionError("Unsafe configuration accepted");
        } catch (SQLException e) {
            if (!state.equals(e.getSQLState())) throw e;
        }
    }

    public static void main(String[] args) throws Exception {
        String remote = "jdbc:mysql://db.example.test:3306/demo";
        reject(remote, null, "CFG04");
        reject(remote, "relative.pem", "CFG04");
        for (String value : new String[] {"?sslMode=DISABLED", "?useSSL=false", "#fragment",
                "?user=other", "?sslMode=VERIFY_IDENTITY&sslMode=DISABLED"})
            reject(remote + value, null, "CFG03");
        reject("jdbc:mysql://localhost@db.example.test/demo", null, "CFG03");
        reject("jdbc:mysql://localhost,db.example.test/demo", null, "CFG03");
        reject("jdbc:mysql://localhost:65536/demo", null, "CFG03");
        try (var tls = new MySqlTls()) {
            var props = new Properties();
            tls.configure("jdbc:mysql://localhost/demo", null, props);
            if (!"REQUIRED".equals(props.getProperty("sslMode"))) throw new AssertionError();
        }
        if (args.length == 0) {
            System.out.println("PASS MySQL TLS configuration and URL restrictions");
            return;
        }
        try (var tls = new MySqlTls()) {
            var props = new Properties();
            tls.configure(remote, System.getenv("EMPLOYEE_DB_CA"), props);
            if (!"VERIFY_IDENTITY".equals(props.getProperty("sslMode"))) throw new AssertionError();
        }
        try (var db = new DBUtil(); var first = db.getConnection();
                var second = db.getConnection(); var q = second.createStatement();
                var rows = q.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_version'")) {
            if (!args[0].equals("ok") || !rows.next()
                    || !rows.getString(2).matches("TLSv1[.][23]")) throw new AssertionError();
            System.out.println("PASS verified MySQL " + rows.getString(2) + " on pooled connections");
        } catch (SQLException failure) {
            if (args[0].equals("ok")) throw failure;
            for (Throwable t = failure; t != null; t = t.getCause()) {
                if (t instanceof javax.net.ssl.SSLException
                    || t instanceof java.security.cert.CertificateException) {
                    System.out.println("PASS MySQL TLS rejected " + args[0]);
                    return;
                }
            }
            throw failure;
        }
    }
}
