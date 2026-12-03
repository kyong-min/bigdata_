package util;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public class DBUtil {
    private static final String DEFAULT_URL =
            "jdbc:mysql://localhost:3306/employee_access_db?connectTimeout=5000&socketTimeout=5000";

    public static Connection getConnection() throws SQLException {
        String url = System.getenv().getOrDefault("EMPLOYEE_DB_URL", DEFAULT_URL);
        String user = System.getenv().getOrDefault("EMPLOYEE_DB_USER", "project_user");
        String password = System.getenv("EMPLOYEE_DB_PASSWORD");
        if (password == null || password.isBlank()) {
            throw new SQLException("Set EMPLOYEE_DB_PASSWORD before connecting to MySQL.");
        }
        return DriverManager.getConnection(url, user, password);
    }
}
