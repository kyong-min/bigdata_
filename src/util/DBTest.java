package util;

import java.sql.SQLException;

public class DBTest {
    public static void main(String[] args) {
        try (var database = new DBUtil();
             var connection = database.getConnection();
             var statement = connection.prepareStatement("SELECT emp_id FROM employinfo LIMIT 1")) {
            statement.setQueryTimeout(DBUtil.QUERY_TIMEOUT_SECONDS);
            try (var rows = statement.executeQuery()) {
                System.out.println(rows.next()
                        ? "DB 연결 및 직원 조회 성공"
                        : "DB 연결 및 직원 조회 성공. 등록된 직원이 없습니다.");
            }
        } catch (SQLException | IllegalArgumentException e) {
            System.err.println("DB 점검 실패: " + e.getMessage());
            System.exit(1);
        }
    }
}
