package server;

import util.AuthInput;
import util.DBUtil;
import java.io.IOException;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.concurrent.*;
import java.util.logging.Logger;

/** RESIGNED is terminal. Repeat scans also cover late files and interrupted deletions. */
final class RetiredFaces implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(RetiredFaces.class.getName());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("retired-face-cleanup").factory());

    void start(DBUtil db) {
        worker.scheduleWithFixedDelay(() -> {
            try {
                int removed = purge(db, Path.of("fracs", "dataset"));
                if (removed > 0) LOG.info("퇴사자 얼굴 파일 삭제 완료 " + removed + "건");
            } catch (SQLException | IOException | RuntimeException failure) {
                LOG.warning("퇴사자 파일 폐기 미완료. DB 및 폴더 권한 확인 필요. 30초 후 재시도");
            }
        }, 0, 30, TimeUnit.SECONDS);
    }

    static int purge(DBUtil db, Path folder) throws SQLException, IOException {
        if (Files.notExists(folder, LinkOption.NOFOLLOW_LINKS)) return 0;
        if (Files.isSymbolicLink(folder.getParent()) || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Unsafe dataset path");
        var retired = new HashSet<String>();
        try (var c = db.getConnection(); var s = c.prepareStatement("""
                SELECT e.emp_id FROM employinfo e JOIN employee_access p ON e.emp_id=p.emp_id
                WHERE p.employment_status='RESIGNED' AND p.access_enabled=0
                """)) {
            s.setQueryTimeout(DBUtil.QUERY_TIMEOUT_SECONDS);
            try (var rows = s.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getString(1);
                    if (AuthInput.isValidEmployeeId(id)) retired.add(id.toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        int removed = 0;
        boolean failed = false;
        try (var files = Files.newDirectoryStream(folder)) {
            for (var file : files) {
                String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                int dot = name.lastIndexOf('.');
                if (dot < 1 || !(name.endsWith(".face") || name.endsWith(".jpg"))
                        || !retired.contains(name.substring(0, dot))) continue;
                try {
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) failed = true;
                    else if (Files.deleteIfExists(file)) removed++;
                } catch (IOException e) {
                    failed = true;
                }
            }
        }
        if (failed) throw new IOException("Some files could not be removed");
        return removed;
    }

    public void close() {
        worker.shutdownNow();
    }
}
