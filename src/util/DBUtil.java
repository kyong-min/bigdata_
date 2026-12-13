package util;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;

/** Owns the server's JDBC pool. Initialize it on the first DB request. */
public final class DBUtil implements AutoCloseable {
    private static final String DEFAULT_URL = "jdbc:mysql://localhost:3306/employee_access_db";
    public static final int QUERY_TIMEOUT_SECONDS = 5;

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
            String password = System.getenv("EMPLOYEE_DB_PASSWORD");
            if (password == null || password.isBlank()) {
                throw new SQLException("Set EMPLOYEE_DB_PASSWORD before connecting to MySQL.");
            }

            HikariConfig config = new HikariConfig();
            config.setPoolName("employee-access");
            config.setJdbcUrl(System.getenv().getOrDefault("EMPLOYEE_DB_URL", DEFAULT_URL));
            config.setUsername(System.getenv().getOrDefault("EMPLOYEE_DB_USER", "project_user"));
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
                pool = new HikariDataSource(config);
            } catch (RuntimeException e) {
                throw new SQLException("Unable to configure the database pool.", e);
            }
        }
        return pool;
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (pool != null) {
            pool.close();
            pool = null;
        }
    }
}
