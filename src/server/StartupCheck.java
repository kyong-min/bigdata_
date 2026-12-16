package server;

import util.DBUtil;
import util.DatabaseCheck;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

final class StartupCheck {
    private static final Logger LOG = Logger.getLogger(StartupCheck.class.getName());

    static void verify(DBUtil database) {
        String problem = null;
        try {
            DatabaseCheck.verify(database);
            LOG.info("DB 접속, 스키마 및 SQL 권한 점검 통과");
        } catch (SQLException failure) {
            problem = DatabaseCheck.describe(failure);
            LOG.severe(problem);
        }
        String matcher = checkMatcher();
        if (matcher != null) {
            LOG.severe(matcher);
            problem = problem == null ? matcher : problem + " / " + matcher;
        }
        if (problem != null) throw new IllegalStateException(problem);
    }

    private static String checkMatcher() {
        Process process = null;
        try {
            process = AuthServiceImpl.pythonProcess("startup_check.py").start();
            if (!process.waitFor(45, TimeUnit.SECONDS)) return "얼굴 인증 시작 점검 시간 초과";
            try (var output = process.getInputStream()) {
                return switch (process.exitValue()) {
                    case 0, 14 -> {
                        if (!new String(output.readNBytes(7), StandardCharsets.US_ASCII).equals("READY\n"))
                            yield "Python 시작 점검 응답 오류";
                        LOG.info("Python, 암호화 키, 얼굴 검출기 및 생체 감지 모델 점검 통과");
                        if (process.exitValue() == 14)
                            LOG.warning("등록된 얼굴이 없습니다. 등록 전에는 얼굴 인증이 불가능합니다.");
                        yield null;
                    }
                    case 10 -> "Python 패키지 설치 상태를 확인하세요.";
                    case 11 -> "얼굴 암호화 키 파일 또는 권한 오류";
                    case 12 -> "얼굴 검출기 또는 생체 감지 모델 로딩·추론 실패";
                    case 13 -> "등록 폴더 접근 또는 등록 사진 복호화 실패";
                    default -> "Python 시작 점검 실패 (" + process.exitValue() + ")";
                };
            }
        } catch (IOException failure) {
            return "Python 실행 실패. FACE_PYTHON을 확인하세요.";
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return "시작 점검이 중단되었습니다.";
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
