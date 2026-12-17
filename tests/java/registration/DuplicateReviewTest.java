package registration;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.ArrayList;

import javax.imageio.ImageIO;
import javax.swing.*;

public class DuplicateReviewTest {
    static void buttons(Container c, ArrayList<AbstractButton> found) {
        for (Component item : c.getComponents()) {
            if (item instanceof AbstractButton) found.add((AbstractButton) item);
            else if (item instanceof Container) buttons((Container) item, found);
        }
    }

    static void test(boolean blocked, boolean approve, boolean enrollment, byte[] photo)
            throws Exception {
        boolean[] completed = {false};
        Timer timer =
                new Timer(
                        400,
                        event -> {
                            for (Window w : Window.getWindows()) {
                                if (!(w instanceof JDialog) || !w.isShowing()) continue;
                                var items = new ArrayList<AbstractButton>();
                                buttons((Container) w, items);
                                try {
                                    if (enrollment) {
                                        if (items.size() != 4 || items.get(3).isEnabled()) return;
                                        items.get(0).doClick();
                                        if (items.get(3).isEnabled()) return;
                                        items.get(1).doClick();
                                        if (!items.get(3).isEnabled()) return;
                                        items.get(approve ? 3 : 2).doClick();
                                    } else if (blocked) {
                                        if (items.size() != 1) return;
                                        items.get(0).doClick();
                                    } else {
                                        if (items.size() != 3 || items.get(2).isEnabled()) return;
                                        items.get(0).doClick();
                                        if (!items.get(2).isEnabled()) return;
                                        items.get(approve ? 2 : 1).doClick();
                                    }
                                    completed[0] = true;
                                } finally {
                                    w.dispose();
                                }
                            }
                        });
        timer.setRepeats(false);
        timer.start();
        boolean accepted =
                enrollment
                        ? EnrollmentReview.show(
                                new String[] {"A", "테스트", "부서", "admin", "EAST"}, photo)
                        : DuplicateReview.show(
                                new String[] {
                                    "TEST01",
                                    "TEST02",
                                    blocked ? "0.85" : "0.46",
                                    "1",
                                    "1",
                                    blocked ? "1" : "0"
                                },
                                photo,
                                photo);
        if (!completed[0] || accepted != approve) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB), "jpg", buffer);
        SwingUtilities.invokeAndWait(
                () -> {
                    try {
                        test(false, false, true, buffer.toByteArray());
                        test(false, true, true, buffer.toByteArray());
                        test(true, false, false, buffer.toByteArray());
                        test(false, false, false, buffer.toByteArray());
                        test(false, true, false, buffer.toByteArray());
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
        System.out.println("PASS enrollment review, blocked, checkbox, hold, approve");
    }
}
