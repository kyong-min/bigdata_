package util;

import java.sql.SQLException;

public class DBTest {
    public static void main(String[] args) {
        try (var database = new DBUtil()) {
            DatabaseCheck.verify(database);
            System.out.println("DB 연결, 스키마 및 SQL 권한 점검 통과");
        } catch (SQLException e) {
            System.err.println(DatabaseCheck.describe(e));
            System.exit(1);
        }
    }
}
