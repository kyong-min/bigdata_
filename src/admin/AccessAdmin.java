package admin;

import util.Events;
import util.Events.Code;

import util.DBUtil;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.*;
import java.sql.SQLException;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;

public final class AccessAdmin extends JPanel {
    private static final Map<String,String> STATES = Map.of("ACTIVE","재직","LEAVE","휴직",
            "RESIGNED","퇴사","NONE","미지정");
    private static final String[] ACTIONS = {"ACTIVE","ALLOW","DENY","LEAVE","RESIGNED"};
    private static final String[] LABELS = {"재직 / 복직","출입 허용","출입 정지","휴직","퇴사 처리"};
    final DefaultTableModel model = new DefaultTableModel(new String[]{"사번","이름","부서","근무 상태","출입 권한"},0) {
        public boolean isCellEditable(int row, int column) { return false; }
    };
    final JTable table = new JTable(model);
    final JTextField search = new JTextField(20);
    final JTextField reason = new JTextField(24);
    final JButton[] buttons = new JButton[ACTIONS.length];
    final JButton reviews = new JButton("예외 승인 이력");
    private boolean readingReviews;
    final JButton refresh = new JButton("새로고침");
    final JLabel message = new JLabel("관리자 로그인 후 사원을 선택하세요.");
    private final DBUtil db;
    private boolean busy;

    AccessAdmin(DBUtil db) {
        super(new BorderLayout(0,14));
        this.db = db;
        setBorder(BorderFactory.createEmptyBorder(22,24,20,24));
        var title = new JLabel("사원 출입 관리");
        title.setFont(title.getFont().deriveFont(Font.BOLD,23f));
        var top = new JPanel(new BorderLayout());
        top.add(title,BorderLayout.WEST);
        var tools = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        tools.add(new JLabel("사번 · 이름 · 부서")); tools.add(search); tools.add(refresh);
        top.add(tools,BorderLayout.EAST);
        top.add(new ApiStatus(), BorderLayout.SOUTH);
        add(top,BorderLayout.NORTH);
        table.setRowHeight(34);
        table.setDefaultRenderer(Object.class,new javax.swing.table.DefaultTableCellRenderer() {
            @Override protected void setValue(Object value) {
                putClientProperty("html.disable",Boolean.TRUE);
                super.setValue(value);
            }
        });
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        var sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);
        search.getDocument().addDocumentListener(listener(() -> {
            table.clearSelection();
            sorter.setRowFilter(RowFilter.regexFilter("(?iu)" + Pattern.quote(search.getText().strip()),0,1,2));
        }));
        reason.getDocument().addDocumentListener(listener(this::enableActions));
        table.getSelectionModel().addListSelectionListener(e -> {
            reason.setText("");
            enableActions();
        });
        add(new JScrollPane(table),BorderLayout.CENTER);
        var bottom = new JPanel(new GridLayout(3,1,0,6));
        var input = new JPanel(new BorderLayout(10,0));
        input.add(new JLabel("변경 사유 (필수, 200자 이내)"),BorderLayout.WEST);
        input.add(reason);
        input.add(reviews, BorderLayout.EAST);
        reviews.addActionListener(e -> showReviews(value(0)));
        bottom.add(input);
        var actions = new JPanel(new GridLayout(1,5,8,0));
        for (int i=0;i<buttons.length;i++) {
            int index=i;
            buttons[i]=new JButton(LABELS[i]);
            actions.add(buttons[i]);
            buttons[i].addActionListener(e -> confirm(index));
        }
        buttons[4].setForeground(new Color(175,30,34));
        bottom.add(actions); bottom.add(message);
        add(bottom,BorderLayout.SOUTH);
        refresh.addActionListener(e -> load(null,null,null));
        enableActions();
    }

    private static javax.swing.event.DocumentListener listener(Runnable update) {
        return new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { update.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { update.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { update.run(); }
        };
    }

    private String value(int col) { return table.getValueAt(table.getSelectedRow(),col).toString(); }

    private void enableActions() {
        reviews.setEnabled(!busy && !readingReviews && table.getSelectedRow() >= 0);
        boolean selected = !busy && table.getSelectedRow() >= 0 && !value(3).equals("퇴사");
        reason.setEnabled(selected);
        boolean ready = selected && !reason.getText().isBlank() && reason.getText().length()<=200;
        boolean active = ready && value(3).equals("재직");
        buttons[0].setEnabled(ready && !active);
        buttons[1].setEnabled(active && value(4).equals("차단"));
        buttons[2].setEnabled(active && value(4).equals("허용"));
        buttons[3].setEnabled(active);
        buttons[4].setEnabled(ready);
    }

    private void showReviews(String employee) {
        readingReviews = true;
        enableActions();
        new SwingWorker<List<Object[]>,Void>() {
            protected List<Object[]> doInBackground() throws SQLException {
                var rows = new ArrayList<Object[]>();
                try (var c = db.getConnection(); var query = c.prepareStatement("""
                        SELECT DATE_FORMAT(approved_at,'%Y-%m-%d %H:%i:%s'),branch,emp_id,
                               candidate_branch,candidate_id,ROUND(score,4),approved_by
                        FROM face_review_history WHERE emp_id=? OR candidate_id=?
                        ORDER BY review_id DESC LIMIT 100
                        """)) {
                    query.setString(1,employee);
                    query.setString(2,employee);
                    query.setQueryTimeout(8);
                    try (var r = query.executeQuery()) {
                        while (r.next()) rows.add(new Object[]{r.getString(1),r.getString(2),r.getString(3),
                                r.getString(4),r.getString(5),r.getString(6),r.getString(7)});
                    }
                }
                return rows;
            }
            protected void done() {
                readingReviews = false;
                enableActions();
                if (!isShowing()) return;
                var history = new DefaultTableModel(new String[]{"승인 시각 (DB)", "등록 지점","신규 사번",
                        "후보 지점","후보 사번","유사도","승인 계정"},0) {
                    public boolean isCellEditable(int row,int col) { return false; }
                };
                try {
                    for (var row:get()) history.addRow(row);
                } catch (Exception failure) {
                    message.setText("이력 조회 실패 · 중앙 DB 연결과 승인 이력 조회 권한을 확인하세요. 문의 " + Events.error(Code.ADMIN_HISTORY, failure));
                    return;
                }
                var list = new JTable(history);
                list.setDefaultRenderer(Object.class,table.getDefaultRenderer(Object.class));
                list.setRowHeight(30);
                list.setAutoCreateRowSorter(true);
                list.getColumnModel().getColumn(0).setPreferredWidth(170);
                list.getColumnModel().getColumn(6).setPreferredWidth(180);
                list.setPreferredScrollableViewportSize(new Dimension(850,240));
                Object content = history.getRowCount()==0 ? "관련 승인 내역이 없습니다." :
                        new Object[]{"신분증과 사원 명부 대조 후 서로 다른 사람으로 확인한 기록 · 최근 100건",new JScrollPane(list)};
                JOptionPane.showMessageDialog(AccessAdmin.this,content,"예외 승인 이력 · "+employee,
                        JOptionPane.PLAIN_MESSAGE);
            }
        }.execute();
    }

    private void confirm(int index) {
        String id=value(0), why=reason.getText().strip();
        String description=id+" · "+value(1)+"  /  "+LABELS[index]+"\n사유  "+why;
        if (index==4) {
            String typed=JOptionPane.showInputDialog(this,description+
                    "\n퇴사 후 복구할 수 없습니다. 서버가 얼굴 파일을 삭제합니다.\n확인을 위해 사번을 입력하세요.",
                    "퇴사 및 얼굴 삭제",JOptionPane.WARNING_MESSAGE);
            if (!id.equals(typed)) {
                message.setText("퇴사 처리를 취소했습니다. 사번이 정확히 일치해야 합니다.");
                return;
            }
        } else if (JOptionPane.showConfirmDialog(this,description+"\n변경하시겠습니까?",
                "권한 변경 확인",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
        load(id,ACTIONS[index],why);
    }

    void load(String id,String action,String why) {
        busy=true;
        table.clearSelection(); table.setEnabled(false); refresh.setEnabled(false);
        enableActions();
        message.setText("처리 중…");
        new SwingWorker<List<Object[]>,Void>() {
            protected List<Object[]> doInBackground() throws SQLException {
                var rows = new ArrayList<Object[]>();
                try (var c=db.getConnection()) {
                    try (var check=c.createStatement()) {
                        check.setQueryTimeout(5);
                        check.execute("SELECT change_id FROM employee_access_history WHERE FALSE");
                    }
                    if (action!=null) {
                        try (var call=c.prepareStatement("CALL manage_employee_access(?,?,?)")) {
                            call.setQueryTimeout(8);
                            call.setString(1,id); call.setString(2,action); call.setString(3,why);
                            call.execute();
                        }
                    }
                    try (var s=c.createStatement()) {
                        s.setQueryTimeout(8);
                        try (var r=s.executeQuery("""
                            SELECT e.emp_id,e.name,COALESCE(e.department,''),COALESCE(p.employment_status,'NONE'),
                                   COALESCE(p.access_enabled,0)
                            FROM employinfo e LEFT JOIN employee_access p ON e.emp_id=p.emp_id ORDER BY e.emp_id
                            """)) {
                            while (r.next()) rows.add(new Object[]{r.getString(1),r.getString(2),r.getString(3),
                                    STATES.getOrDefault(r.getString(4),"미지정"),r.getBoolean(5)?"허용":"차단"});
                        }
                    }
                }
                return rows;
            }
            protected void done() {
                model.setRowCount(0);
                try {
                    for (var row:get()) model.addRow(row);
                    message.setText(action==null ? "총 "+model.getRowCount()+"명 · 사원을 선택하고 변경 사유를 입력하세요."
                            : "RESIGNED".equals(action) ? "퇴사 처리 완료 · 얼굴 파일은 서버에서 자동 폐기합니다."
                            : "변경 완료 · "+id+"  (복직 후에는 출입 허용이 별도로 필요합니다.)");
                } catch (Exception e) {
                    message.setText("결과 확인 실패 · 계정, 권한 및 연결을 확인하고 새로고침하세요. 재시도 전 상태를 확인하세요. 문의 "
                            + Events.error(action == null ? Code.ADMIN_SEARCH : Code.ADMIN_UPDATE, e));
                } finally {
                    busy=false; table.setEnabled(true); refresh.setEnabled(true); enableActions();
                }
            }
        }.execute();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            var user=new JTextField(22);
            var password=new JPasswordField(22);
            Object[] fields={"관리자 MySQL 계정",user,"비밀번호",password};
            if (JOptionPane.showConfirmDialog(null,fields,"출입 관리자 로그인",
                    JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) return;
            char[] chars=password.getPassword();
            password.setText("");
            if (user.getText().isBlank() || chars.length==0) return;
            var db=new DBUtil(user.getText().strip(),new String(chars));
            Arrays.fill(chars,'\0');
            var window=new JFrame("FRACS  |  "+user.getText().strip());
            var panel=new AccessAdmin(db);
            window.setContentPane(panel);
            window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            window.addWindowListener(new WindowAdapter() {
                public void windowClosed(WindowEvent e) { db.close(); }
            });
            window.setMinimumSize(new Dimension(820,520));
            window.setSize(940,630);
            window.setLocationRelativeTo(null);
            window.setVisible(true);
            panel.load(null,null,null);
        });
    }
}
