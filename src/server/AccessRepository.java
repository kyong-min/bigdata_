package server;

import util.DBUtil;

import java.sql.SQLException;

final class AccessRepository {
    private final DBUtil database;

    AccessRepository(DBUtil database) {
        this.database = database;
    }

    String findEmployee(String employeeId) throws SQLException {
        String sql = "SELECT emp_id FROM employinfo WHERE emp_id = ?";
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(DBUtil.QUERY_TIMEOUT_SECONDS);
            statement.setString(1, employeeId);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    void recordAccess(String employeeId, boolean matched) throws SQLException {
        String sql = "INSERT INTO accesslog (emp_id, access_result) VALUES (?, ?)";
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(DBUtil.QUERY_TIMEOUT_SECONDS);
            statement.setString(1, employeeId);
            statement.setString(2, matched ? "success" : "fail");
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Expected one access log row.");
            }
        }
    }
}
