package util;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.sql.Connection;
import java.sql.SQLException;

/** Owns the server's JDBC pool. Initialize it on the first DB request. */
public final class DBUtil implements AutoCloseable {
    private static final String DEFAULT_URL = "jdbc:mysql://localhost:3306/employee_access_db";
    public static final int QUERY_TIMEOUT_SECONDS = 5;

    private String oneTimePassword;
    private String username = System.getenv().getOrDefault("EMPLOYEE_DB_USER", "project_user");

    public DBUtil(String username, String password) {
        this.username = username;
        this.oneTimePassword = password;
    }

    public DBUtil() {}

    public DBUtil(String oneTimePassword) {
        this.oneTimePassword = oneTimePassword;
    }

    private String password() throws SQLException {
        if (oneTimePassword != null) return oneTimePassword;
        String file = System.getenv("EMPLOYEE_DB_PASSWORD_FILE");
        if (file == null) return System.getenv("EMPLOYEE_DB_PASSWORD");
        try {
            var path = Path.of(file);
            if (!path.isAbsolute() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(path) > 4096) throw new IOException();
            if (Files.getFileAttributeView(path, PosixFileAttributeView.class) != null
                    && Files.getPosixFilePermissions(path).stream()
                    .anyMatch(p -> !p.name().startsWith("OWNER_"))) throw new IOException();
            return Files.readString(path).replaceFirst("\\r?\\n\\z", "");
        } catch (IOException | IllegalArgumentException error) {
            throw new SQLException("Invalid secret file", "CFG02");
        }
    }

    private final MySqlTls tls = new MySqlTls();
    private HikariDataSource pool;
    private boolean closed;

    public Connection getConnection() throws SQLException {
        return dataSource().getConnection();
    }

    private synchronized HikariDataSource dataSource() throws SQLException {
        if (closed) {
            throw new SQLException("The database pool has been closed.");
        }
        if (pool == null) {
            String password = password();
            if (password == null || password.isBlank()) {
                throw new SQLException("Missing password", "CFG01");
            }

            HikariConfig config = new HikariConfig();
            config.setPoolName("employee-access");
            config.setJdbcUrl(System.getenv().getOrDefault("EMPLOYEE_DB_URL", DEFAULT_URL));
            config.setUsername(username);
            config.setPassword(password);
            config.setMaximumPoolSize(4);
            config.setMinimumIdle(0);
            config.setIdleTimeout(60_000);
            config.setConnectionTimeout(5_000);
            config.setValidationTimeout(1_000);
            config.setInitializationFailTimeout(-1);
            config.addDataSourceProperty("connectTimeout", "5000");
            config.addDataSourceProperty("socketTimeout", "5000");
            try {
                var properties = new java.util.Properties();
                tls.configure(config.getJdbcUrl(), System.getenv("EMPLOYEE_DB_CA"), properties);
                config.setDataSourceProperties(properties);
                pool = new HikariDataSource(config);
                oneTimePassword = null;
            } catch (RuntimeException e) {
                tls.close();
                throw new SQLException("Unable to configure the database pool.", e);
            }
        }
        return pool;
    }

    @Override
    public synchronized void close() {
        closed = true;
        oneTimePassword = null;
        if (pool != null) {
            pool.close();
            pool = null;
        }
        tls.close();
    }
}
