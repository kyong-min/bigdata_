package server;

import util.Events;
import util.Events.Code;

import util.RuntimePlatform;
import util.DBUtil;
import util.DatabaseCheck;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;

final class StartupCheck {

    static void verify(DBUtil database) {
        String problem = null;
        try {
            DatabaseCheck.verify(database);
            Events.info(Code.DB_READY);
        } catch (SQLException failure) {
            problem = DatabaseCheck.describe(failure);
            Events.error(Code.DB_CHECK, failure);
        }
        String matcher = checkMatcher();
        if (matcher != null) {
            problem = problem == null ? matcher : problem + " / " + matcher;
        }
        if (problem != null) throw new IllegalStateException(problem);
    }

    private static String checkMatcher() {
        Events.platformCheck();
        if (!RuntimePlatform.current().hasVisionBindings())
            return "지원되지 않는 OpenCV 또는 MediaPipe 실행 환경 " + RuntimePlatform.current().id();
        Process process = null;
        try {
            process = util.JavaProcess.matcher("--check").start();
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                Events.modelCheck(-1, new java.util.concurrent.TimeoutException());
                return "얼굴 인증 시작 점검 시간 초과";
            }
            if (process.exitValue() != 0 && process.exitValue() != 14)
                Events.modelCheck(process.exitValue(), null);
            try (var output = process.getInputStream()) {
                return switch (process.exitValue()) {
                    case 0, 14 -> {
                        if (!new String(output.readNBytes(7), StandardCharsets.US_ASCII)
                                .equals("READY\n")) {
                            Events.modelCheck(process.exitValue(), new IOException());
                            yield "Java 시작 점검 응답 오류";
                        }
                        Events.info(Code.MODEL_READY);
                        if (process.exitValue() == 14)
                            Events.warn(Code.NO_ENROLLMENTS, null);
                        yield null;
                    }

                    case 11 -> "얼굴 암호화 키 파일 또는 권한 오류";
                    case 12 -> "얼굴 검출기 또는 생체 감지 모델 로딩·추론 실패";
                    case 13 -> "등록 폴더 접근 또는 등록 사진 복호화 실패";
                    default -> "Java 시작 점검 실패 (" + process.exitValue() + ")";
                };
            }
        } catch (IOException failure) {
            Events.modelCheck(-1, failure);
            return "Java 인증 프로세스 실행 실패";
        } catch (InterruptedException failure) {
            Events.modelCheck(-1, failure);
            Thread.currentThread().interrupt();
            return "시작 점검이 중단되었습니다.";
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }
}
