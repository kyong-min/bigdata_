package util;

import java.sql.SQLException;

/** Read-only startup checks. Plain EXPLAIN checks DML privileges without executing DML. */
public final class DatabaseCheck {
    private DatabaseCheck() {}

    public static void verify(DBUtil database) throws SQLException {
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            statement.setQueryTimeout(DBUtil.QUERY_TIMEOUT_SECONDS);
            try (var row = statement.executeQuery(
                    "SELECT DATABASE(), @@global.read_only, @@session.transaction_read_only")) {
                if (!row.next() || row.getString(1) == null) throw new SQLException("No database", "3D000");
                if (row.getBoolean(2) || row.getBoolean(3)) throw new SQLException("Read-only", "25006");
            }
            statement.execute("""
                    SELECT e.emp_id, p.employment_status, p.access_enabled, a.locked_until, a.failure_1, a.failure_2, a.failure_3, a.failure_4
                    FROM employinfo e JOIN employee_access p ON p.emp_id=e.emp_id LEFT JOIN auth_lockout a ON a.emp_id = e.emp_id WHERE FALSE
                    """);
            statement.execute("EXPLAIN INSERT INTO accesslog (emp_id, access_result) VALUES ('probe','fail')");
            statement.execute("EXPLAIN INSERT INTO auth_lockout (emp_id) VALUES ('probe') "
                    + "ON DUPLICATE KEY UPDATE locked_until = locked_until");
            statement.execute("EXPLAIN UPDATE auth_lockout SET locked_until=0, failure_1=0, failure_2=0, "
                    + "failure_3=0, failure_4=0 WHERE emp_id='probe'");
            try (var row = statement.executeQuery("""
                    SELECT COUNT(*) FROM information_schema.tables
                    WHERE table_schema = DATABASE() AND engine = 'InnoDB'
                    AND table_name IN ('employinfo','accesslog','auth_lockout','employee_access')
                    """)) {
                if (!row.next() || row.getInt(1) != 4) throw new SQLException("Expected InnoDB", "DB001");
            }
        }
    }

    public static String describe(SQLException failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 12; depth++, cause = cause.getCause()) {
            if (cause instanceof javax.net.ssl.SSLException
                    || cause instanceof java.security.cert.CertificateException)
                return "DB TLS 연결 실패. 서버 인증서, 접속 호스트명과 CA를 확인하세요.";
            if (!(cause instanceof SQLException sql)) continue;
            if ("CFG03".equals(sql.getSQLState())) return "DB 주소는 jdbc:mysql://호스트:포트/DB 형식만 허용합니다.";
            if ("CFG04".equals(sql.getSQLState())) return "EMPLOYEE_DB_CA에 유효한 DB CA 인증서 절대 경로를 지정하세요.";
            switch (sql.getErrorCode()) {
                case 1045: return "DB 계정 인증 실패 (1045)";
                case 1044, 1142, 1143: return "DB 접근 또는 테이블 권한 부족 (" + sql.getErrorCode() + ")";
                case 1049: return "DB 이름을 확인하세요 (1049)";
                case 1146, 1054: return "필수 테이블 또는 열 누락. DB 스키마와 auth_lockout, employee_access 적용 여부를 확인하세요.";
            }
            if ("25006".equals(sql.getSQLState())) return "읽기 전용 DB입니다.";
            if ("DB001".equals(sql.getSQLState())) return "필수 테이블 4개의 InnoDB 설정을 확인하세요.";
            if ("CFG01".equals(sql.getSQLState())) return "DB 비밀번호가 없습니다. EMPLOYEE_DB_PASSWORD 또는 --prompt를 사용하세요.";
            if ("CFG02".equals(sql.getSQLState())) return "DB 비밀번호 파일 경로와 소유자 전용 권한을 확인하세요.";
        }
        return "DB 접속 또는 스키마 점검 실패. 주소, 포트, 연결 설정을 확인하세요.";
    }
}
