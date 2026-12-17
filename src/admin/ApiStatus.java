package admin;

import javax.swing.*;
import java.awt.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

final class ApiStatus extends JPanel {
    final JLabel summary = new JLabel("중앙 등록 API · 확인 대기");
    final JButton check = new JButton("서버 상태 확인");
    private final Timer timer = new Timer(60_000, e -> refresh());

    ApiStatus() {
        super(new BorderLayout(10, 0));
        add(summary);
        add(check, BorderLayout.EAST);
        check.addActionListener(e -> refresh());
    }

    @Override public void addNotify() {
        super.addNotify();
        if (System.getenv("REG_STATUS_TOKEN_FILE") != null) {
            timer.start();
            refresh();
        } else {
            summary.setText("중앙 등록 API · 상태 조회 설정 필요");
        }
    }

    @Override public void removeNotify() {
        timer.stop();
        super.removeNotify();
    }

    private static String query() throws Exception {
        String exe = System.getenv().getOrDefault("FRACS_STATUS_PYTHON", ".venv/bin/python");
        var builder = new ProcessBuilder(exe, "fracs/api_monitor.py", "gui");
        builder.environment().keySet().removeIf(k -> k.startsWith("EMPLOYEE_DB_")
                || k.startsWith("MYSQL_") || k.startsWith("FACE_") || k.equals("REG_API_TOKEN_FILE")
                || k.equals("REG_API_ACCOUNTS") || k.equals("REG_ALERT_URL_FILE"));
        var process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(12, TimeUnit.SECONDS) || process.exitValue()!=0)
                throw new IllegalStateException();
            return new String(process.getInputStream().readNBytes(128), StandardCharsets.US_ASCII).strip();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    static String label(String code) {
        return switch(code) {
            case "OK" -> "정상";
            case "FAIL" -> "장애";
            case "WAIT" -> "점검 중";
            case "STALE" -> "점검 지연";
            case "DOWN" -> "연결 실패";
            case "DENIED" -> "조회 거부";
            case "TLS" -> "인증서 오류";
            case "CONFIG" -> "설정 확인";
            default -> "확인 불가";
        };
    }

    void display(String response) {
        String[] fields = response.split(" ");
        if (fields.length != 5) throw new IllegalArgumentException();
        String cert = fields[3].equals("None") ? "확인 불가" : Integer.parseInt(fields[3])+"일 남음";
        boolean warning = fields[3].equals("None") || Integer.parseInt(fields[3]) <= 30;
        boolean healthy = response.startsWith("OK OK OK ");
        summary.setForeground(!healthy ? new Color(163,39,39) :
                warning ? new Color(145,83,0) : new Color(20,106,65));
        String time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        summary.setText("API "+label(fields[0])+"   ·   DB "+label(fields[1])+"   ·   AI "+label(fields[2])
                +"   ·   인증서 "+cert+"   ·   "+time);
        summary.setToolTipText(fields[4].equals("None") ? "상태 조회 인증서와 서버 설정을 확인하세요."
                : "DB 및 AI 점검 결과 생성 후 "+Integer.parseInt(fields[4])+"초 경과");
    }

    private void refresh() {
        if (!check.isEnabled()) return;
        check.setEnabled(false);
        new SwingWorker<String,Void>() {
            protected String doInBackground() throws Exception { return query(); }
            protected void done() {
                try { display(get()); }
                catch(Exception failure) { display("CONFIG UNKNOWN UNKNOWN None None"); }
                finally { check.setEnabled(true); }
            }
        }.execute();
    }
}
