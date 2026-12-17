package admin;

import javax.swing.*;
import java.util.concurrent.atomic.AtomicReference;

public class ApiStatusTest {
    public static void main(String[] args) throws Exception {
        var panel = new AtomicReference<ApiStatus>();
        SwingUtilities.invokeAndWait(() -> {
            var p = new ApiStatus();
            panel.set(p);
            p.display("OK FAIL OK 5 0");
            if (!p.summary.getText().contains("DB 장애")) throw new AssertionError();
            p.display("DOWN UNKNOWN UNKNOWN None None");
            if (!p.summary.getText().contains("연결 실패")) throw new AssertionError();
            p.check.doClick();
            if (p.check.isEnabled()) throw new AssertionError();
        });
        for (int i=0;i<150;i++) {
            var text = new AtomicReference<String>();
            SwingUtilities.invokeAndWait(() -> {
                if (panel.get().check.isEnabled()) text.set(panel.get().summary.getText());
            });
            if (text.get()!=null) {
                if (!text.get().contains("API 정상") || !text.get().contains("DB 정상")
                        || !text.get().contains("AI 정상") || !text.get().contains("인증서 0일"))
                    throw new AssertionError(text.get());
                System.out.println("PASS Swing API status refresh via mTLS");
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("status timeout");
    }
}
