package server;

import util.DBUtil;
import util.LockoutManager;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

final class AccessRepository {
    private static final String NOW = "CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(6)) * 1000000 AS SIGNED)";
    private final DBUtil database;

    AccessRepository(DBUtil database) {
        this.database = database;
    }

    private static PreparedStatement prepare(Connection connection, String sql, String id, int index) throws SQLException {
        var statement = connection.prepareStatement(sql);
        statement.setQueryTimeout(DBUtil.QUERY_TIMEOUT_SECONDS);
        statement.setString(index, id);
        return statement;
    }

    String findUnlockedEmployee(String employeeId) throws SQLException {
        String sql = """
                SELECT e.emp_id FROM employinfo e LEFT JOIN auth_lockout a ON e.emp_id = a.emp_id
                WHERE e.emp_id = ? AND COALESCE(a.locked_until, 0) <=
                """ + NOW;
        try (var connection = database.getConnection();
             var statement = prepare(connection, sql, employeeId, 1);
             var rows = statement.executeQuery()) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    boolean recordAccess(String employeeId, boolean matched) throws SQLException {
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try {
                // The upsert acquires the per-employee write lock, including the first attempt.
                try (var claim = prepare(connection, """
                        INSERT INTO auth_lockout (emp_id) VALUES (?)
                        ON DUPLICATE KEY UPDATE locked_until = locked_until
                        """, employeeId, 1)) {
                    claim.executeUpdate();
                }
                LockoutManager next;
                try (var read = prepare(connection, "SELECT locked_until, failure_1, failure_2, "
                        + "failure_3, failure_4, " + NOW + " FROM auth_lockout WHERE emp_id = ? FOR UPDATE",
                        employeeId, 1); var rows = read.executeQuery()) {
                    if (!rows.next()) throw new SQLException("Missing lockout state.");
                    var state = new LockoutManager(rows.getLong(1), rows.getLong(2), rows.getLong(3),
                            rows.getLong(4), rows.getLong(5));
                    long now = rows.getLong(6);
                    if (state.isLocked(now)) {
                        connection.rollback();
                        return false;
                    }
                    next = state.afterAttempt(now, matched);
                }
                try (var update = prepare(connection, """
                        UPDATE auth_lockout SET locked_until = ?, failure_1 = ?, failure_2 = ?,
                            failure_3 = ?, failure_4 = ? WHERE emp_id = ?
                        """, employeeId, 6)) {
                    update.setLong(1, next.lockedUntil());
                    update.setLong(2, next.first());
                    update.setLong(3, next.second());
                    update.setLong(4, next.third());
                    update.setLong(5, next.fourth());
                    update.executeUpdate();
                }
                try (var audit = prepare(connection,
                        "INSERT INTO accesslog (emp_id, access_result) VALUES (?, ?)", employeeId, 1)) {
                    audit.setString(2, matched ? "success" : "fail");
                    if (audit.executeUpdate() != 1) throw new SQLException("Expected one access log row.");
                }
                connection.commit();
                return matched;
            } catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    failure.addSuppressed(rollback);
                }
                throw failure;
            }
        }
    }
}
