import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class EnrollmentReview {
    static void show(String[] f, byte[] jpeg) {
        ImageIcon portrait = new ImageIcon(jpeg);
        if (portrait.getIconWidth() <= 0 || portrait.getIconHeight() <= 0) return;
        JDialog dialog = new JDialog((Frame)null, "FRACS · 최초 등록 확인", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel panel = new JPanel(new BorderLayout(16, 16));
        panel.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));
        panel.add(new JLabel("사번  " + f[0] + "     이름  " + f[1] + "     부서  " + f[2]), BorderLayout.NORTH);
        panel.add(new JLabel(new ImageIcon(portrait.getImage().getScaledInstance(-1, 230, Image.SCALE_SMOOTH))));
        JPanel actions = new JPanel(new GridLayout(0, 1, 0, 6));
        actions.add(new JLabel("등록 지점  " + f[4] + "     담당자  " + f[3]));
        JCheckBox badge = new JCheckBox("사원증의 사진·이름·사번과 현장 본인, 위 사진을 대조했습니다.");
        JCheckBox clear = new JCheckBox("얼굴에 가림이 없고 등록 사진이 선명합니다.");
        JButton cancel = new JButton("취소");
        JButton ok = new JButton("확인 후 중복 검사 진행");
        ok.setEnabled(false);
        for (JCheckBox check : new JCheckBox[]{badge, clear}) {
            check.addItemListener(e -> ok.setEnabled(badge.isSelected() && clear.isSelected()));
            actions.add(check);
        }
        cancel.addActionListener(e -> dialog.dispose());
        ok.addActionListener(e -> {
            if (badge.isSelected() && clear.isSelected()) System.out.println("APPROVE");
            dialog.dispose();
        });
        JPanel buttons = new JPanel();
        buttons.add(cancel);
        buttons.add(ok);
        actions.add(buttons);
        panel.add(actions, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setVisible(true);
    }

    public static void main(String[] args) throws Exception {
        DataInputStream in = new DataInputStream(System.in);
        String[] fields = new String[5];
        for (int i=0; i<fields.length; i++) {
            int size = in.readInt();
            if (size < 0 || size > 2048) return;
            fields[i] = new String(in.readNBytes(size), StandardCharsets.UTF_8);
        }
        byte[] jpeg = in.readAllBytes();
        SwingUtilities.invokeAndWait(() -> show(fields, jpeg));
    }
}
