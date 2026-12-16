import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

// Standalone Java source launcher. Both photos arrive through stdin only.
public class DuplicateReview {
    static JPanel portrait(String caption, byte[] data) throws IOException {
        ImageIcon icon = new ImageIcon(data);
        if (icon.getIconWidth() <= 0 || icon.getIconHeight() <= 0) throw new IOException();
        JPanel panel = new JPanel(new BorderLayout(0, 10));
        panel.add(new JLabel(caption, SwingConstants.CENTER), BorderLayout.NORTH);
        panel.add(new JLabel(new ImageIcon(icon.getImage().getScaledInstance(210, 210, Image.SCALE_SMOOTH))));
        return panel;
    }

    static void show(String[] fields, byte[] current, byte[] existing) throws IOException {
        boolean blocked = fields[5].equals("1");
        JDialog dialog = new JDialog((Frame)null, "FRACS · 중복 등록 검토", true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout(0, 16));
        root.setBorder(BorderFactory.createEmptyBorder(20,24,18,24));
        JLabel title = new JLabel((blocked ? "등록 차단" : "본인 확인 필요")
                + "     유사도 " + fields[2] + "     후보 " + fields[3] + " / " + fields[4]);
        title.setFont(title.getFont().deriveFont(Font.BOLD,18f));
        title.setForeground(blocked ? new Color(165,40,35) : new Color(26,76,132));
        root.add(title, BorderLayout.NORTH);
        JPanel photos = new JPanel(new GridLayout(1,2,18,0));
        photos.add(portrait("신규 사번  " + fields[0],current));
        String site = fields.length > 6 ? fields[6] + " · " : "";
        photos.add(portrait(site + "기존 사번  " + fields[1],existing));
        root.add(photos);
        JPanel footer = new JPanel(new GridLayout(0,1,0,6));
        footer.add(new JLabel(blocked ? "기존 얼굴과 매우 유사합니다. 저장하지 않고 기존 사번을 확인하세요."
                : "같은 사람이거나 확실하지 않으면 등록을 보류하세요."));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton cancel = new JButton(blocked ? "확인 및 닫기" : "등록 보류");
        cancel.addActionListener(e -> dialog.dispose());
        actions.add(cancel);
        boolean[] approved = {false};
        if (!blocked) {
            JCheckBox checked = new JCheckBox("신분증과 사원 명부를 대조해 서로 다른 사람임을 확인했습니다.");
            footer.add(checked);
            JButton accept = new JButton(fields[3].equals(fields[4]) ? "다른 사람으로 등록" : "다음 후보 검토");
            accept.setEnabled(false);
            checked.addActionListener(e -> accept.setEnabled(checked.isSelected()));
            accept.addActionListener(e -> { approved[0] = checked.isSelected(); dialog.dispose(); });
            actions.add(accept);
        }
        footer.add(actions);
        root.add(footer,BorderLayout.SOUTH);
        dialog.setContentPane(root);
        dialog.getRootPane().setDefaultButton(cancel);
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setLocationRelativeTo(null);
        dialog.setVisible(true);
        if (approved[0] && !blocked) System.out.print("APPROVE\n");
    }

    public static void main(String[] args) throws Exception {
        DataInputStream input = new DataInputStream(System.in);
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        for (int c; (c=input.read())!='\n';) {
            if (c<0 || header.size()>128) throw new IOException();
            header.write(c);
        }
        String[] fields=header.toString(StandardCharsets.US_ASCII).split(" ");
        int length=input.readInt();
        if (length<=0 || length>5242880) throw new IOException();
        byte[] current=input.readNBytes(length), existing=input.readNBytes(5242881);
        if (existing.length>5242880) throw new IOException();
        SwingUtilities.invokeAndWait(() -> {
            try { show(fields,current,existing); }
            catch (IOException e) { throw new IllegalArgumentException("Invalid review image"); }
        });
    }
}
