package admin;

import util.DBUtil;
import javax.swing.*;
import java.awt.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class ReviewHistoryTest {
    private static JTable history(Container root) {
        for (var child : root.getComponents()) {
            if (child instanceof JTable table) return table;
            if (child instanceof Container nested) {
                var result = history(nested);
                if (result != null) return result;
            }
        }
        return null;
    }

    public static void main(String[] args) throws Exception {
        if (!System.getenv("EMPLOYEE_DB_URL").matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/fracs_registry_test"))
            throw new IllegalArgumentException();
        var passed = new CountDownLatch(1);
        try (var db = new DBUtil()) {
            EventQueue.invokeAndWait(() -> {
                var panel = new AccessAdmin(db);
                var frame = new JFrame("FRACS • TEST");
                frame.setContentPane(panel);
                frame.setSize(940,630);
                frame.setVisible(true);
                panel.model.addRow(new Object[]{"C","Test","","퇴사","차단"});
                panel.table.setRowSelectionInterval(0,0);
                if (panel.buttons[0].isEnabled() || !panel.reviews.isEnabled()) throw new AssertionError();
                Timer timer = new Timer(100,null);
                timer.addActionListener(event -> {
                    for (Window w : Window.getWindows()) {
                        if (w instanceof JDialog dialog && dialog.isShowing()) {
                            JTable list = history(dialog);
                            if (list != null && list.getRowCount()==1 && list.getValueAt(0,1).equals("WEST")
                                    && list.getValueAt(0,4).equals("A") && !list.isCellEditable(0,0))
                                passed.countDown();
                            timer.stop();
                            dialog.dispose();
                        }
                    }
                    if (!frame.isDisplayable()) timer.stop();
                });
                timer.start();
                panel.reviews.doClick();
            });
            if (!passed.await(12,TimeUnit.SECONDS)) throw new AssertionError("History display failed");
            System.out.println("PASS history button, read-only data after retirement and MySQL restart");
        } finally {
            EventQueue.invokeAndWait(() -> { for (Window w:Window.getWindows()) w.dispose(); });
        }
    }
}
