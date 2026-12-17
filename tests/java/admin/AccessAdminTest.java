package admin;

import util.DBUtil;
import java.awt.*;
import javax.swing.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Callable;

public class AccessAdminTest {
    static AccessAdmin panel;
    static JFrame frame;
    static <T> T edt(Callable<T> action) throws Exception {
        var task=new FutureTask<>(action);
        EventQueue.invokeAndWait(task);
        return task.get();
    }
    static void check(boolean ok) {
        if (!ok) throw new AssertionError("Unexpected UI state");
    }
    static void ready() throws Exception {
        for (int i=0;i<120;i++) {
            if (edt(() -> panel.refresh.isEnabled())) return;
            Thread.sleep(100);
        }
        throw new AssertionError("Refresh timeout");
    }
    static JOptionPane pane(Container parent) {
        for (var child:parent.getComponents()) {
            if (child instanceof JOptionPane p) return p;
            if (child instanceof Container c) {
                var result=pane(c);
                if (result!=null) return result;
            }
        }
        return null;
    }
    static void click(int index,String answer,String state,String permission) throws Exception {
        edt(() -> {
            panel.table.setRowSelectionInterval(0,0);
            check(!panel.buttons[index].isEnabled());
            panel.reason.setText("UI test");
            check(panel.buttons[index].isEnabled());
            Timer timer=new Timer(180,e -> {
                for (Window w:Window.getWindows()) {
                    if (w instanceof JDialog d && d.isShowing()) {
                        var option=pane(d);
                        if (index==4) option.setInputValue(answer);
                        option.setValue(JOptionPane.OK_OPTION);
                        d.dispose();
                    }
                }
            });
            timer.setRepeats(false);
            timer.start();
            panel.buttons[index].doClick();
            return null;
        });
        ready();
        edt(() -> {
            check(panel.table.getRowCount()==1 && panel.table.getValueAt(0,3).equals(state)
                    && panel.table.getValueAt(0,4).equals(permission));
            panel.table.clearSelection();
            return null;
        });
    }
    public static void main(String[] args) throws Exception {
        if (!System.getenv("EMPLOYEE_DB_URL").matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/auth_lockout_test"))
            throw new IllegalArgumentException();
        try (var db=new DBUtil("policy_test",System.getenv("POLICY_TEST_PASSWORD"))) {
            edt(() -> {
                frame=new JFrame("FRACS • GUI TEST");
                panel=new AccessAdmin(db);
                frame.setContentPane(panel);
                frame.setSize(940,630);
                frame.setVisible(true);
                panel.refresh.doClick();
                return null;
            });
            ready();
            edt(() -> {
                panel.search.setText("gui01");
                check(panel.table.getRowCount()==1);
                return null;
            });
            click(0,null,"재직","차단");
            click(1,null,"재직","허용");
            click(2,null,"재직","차단");
            click(3,null,"휴직","차단");
            click(0,null,"재직","차단");
            click(4,"wrong","재직","차단");
            click(4,"gui01","퇴사","차단");
            edt(() -> {
                panel.table.setRowSelectionInterval(0,0);
                for (var b:panel.buttons) check(!b.isEnabled());
                return null;
            });
            System.out.println("PASS Swing search, required reason, buttons, resignation confirmation and refresh");
        } finally {
            edt(() -> { if(frame!=null) frame.dispose(); return null; });
        }
    }
}
