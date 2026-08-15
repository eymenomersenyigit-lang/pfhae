package pfhae;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static javax.swing.JOptionPane.OK_CANCEL_OPTION;
import static javax.swing.JOptionPane.OK_OPTION;
import static javax.swing.JOptionPane.INFORMATION_MESSAGE;

/**
 * Faz 3 — Sunucu yönetim penceresi.
 * Sunucudan gelen server_stat/server_log mesajlarını gösterir; yeni sunucu
 * yapılandırıp başlatmanıza ve tanımı dışa/içe aktarmanıza olanak tanır.
 */
public final class ServerWindow extends JFrame {

    private final PanelMain app;
    private final JLabel statLabel = new JLabel("Sunucu: —");
    private final DefaultTableModel sessModel = new DefaultTableModel(
            new Object[]{"ID", "Rol", "Grup", "Host", "IP"}, 0) {
        public boolean isCellEditable(int r, int c) { return false; }
    };
    private final JTable sessTable = new JTable(sessModel);
    private final JTextArea logArea = new JTextArea();
    private final Path profile =
            Paths.get(System.getProperty("user.dir", ".")).resolve("panel").resolve("servers.json");

    public ServerWindow(PanelMain app) {
        super("Sunucu");
        this.app = app;
        setLayout(new BorderLayout(6, 6));

        JPanel top = new JPanel(new BorderLayout(8, 4));
        statLabel.setFont(statLabel.getFont().deriveFont(Font.BOLD, 13f));
        top.add(statLabel, BorderLayout.NORTH);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton refresh = new JButton("Yenile");
        refresh.addActionListener(e -> app.requestServerInfo());
        JButton create = new JButton("Yeni Sunucu Oluştur");
        create.addActionListener(e -> createServerDialog());
        JButton exp = new JButton("Yapılandırma Dışa Aktar");
        exp.addActionListener(e -> exportConfig());
        JButton imp = new JButton("Yapılandırma İçe Aktar");
        imp.addActionListener(e -> importConfig());
        JButton clear = new JButton("Günlüğü Temizle");
        clear.addActionListener(e -> SwingUtilities.invokeLater(() -> logArea.setText("")));
        btns.add(refresh); btns.add(create); btns.add(exp); btns.add(imp); btns.add(clear);
        top.add(btns, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        sessTable.setFillsViewportHeight(true);
        add(new JScrollPane(sessTable), BorderLayout.WEST);

        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        add(new JScrollPane(logArea), BorderLayout.CENTER);

        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { dispose(); }
        });
        setSize(760, 460);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        requestLatest();
    }

    private void requestLatest() {
        SwingUtilities.invokeLater(() -> app.requestServerInfo());
    }

    /** server_stat mesajından sayacı günceller. */
    public void updateServer(java.util.Map<String, String> fields) {
        SwingUtilities.invokeLater(() -> {
            String name = fields.getOrDefault("name", "?");
            String port = fields.getOrDefault("port", "?");
            String tls = "1".equals(fields.getOrDefault("tls", "0")) ? "wss" : "ws";
            String uptime = fields.getOrDefault("uptime", "?");
            String sessions = fields.getOrDefault("sessions", "");
            statLabel.setText(String.format("%s  [%s://...:%s]  çalışma:%ss  oturum:%d",
                    name, tls, port, uptime, sessions.isEmpty() ? 0 : sessions.split(";").length));
            refreshSessions(sessions);
            String ev = fields.get("event");
            if (ev != null && !ev.isEmpty()) appendLog("✦ " + ev);
        });
    }

    private void refreshSessions(String raw) {
        sessModel.setRowCount(0);
        if (raw == null || raw.isEmpty()) return;
        for (String row : raw.split(";")) {
            if (row.trim().isEmpty()) continue;
            String[] c = row.split("\\|");
            sessModel.addRow(new Object[]{c.length > 0 ? c[0] : "",
                    c.length > 1 ? c[1] : "", c.length > 2 ? c[2] : "",
                    c.length > 3 ? c[3] : "", c.length > 4 ? c[4] : ""});
        }
        sessTable.revalidate();
    }

/** server_log bat satır ekler. */
    public void appendServerLog(String lines) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            for (String ln : lines.split("\n")) {
                if (ln.trim().isEmpty()) continue;
                java.util.Map<String, String> m = Msg.parse(ln);
                appendLog("[log] " + m.getOrDefault("level", "?") + ": "
                        + m.getOrDefault("msg", m.getOrDefault("message", ln)));
            }
        });
    }

    private void appendLog(String line) {
        SwingUtilities.invokeLater(() -> {
            if (logArea.getLineCount() > 600) {
                logArea.setText("");
            }
            logArea.append(format(new java.util.Date()) + " " + line + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    private static String format(java.util.Date d) {
        return new java.text.SimpleDateFormat("HH:mm:ss").format(d);
    }

    /** Yeni sunucu tanımlama iletişim kutusu; onayda profili kaydedip başlatır. */
    private void createServerDialog() {
        JTextField name = new JTextField("YedekSunucu", 14);
        JTextField port = new JTextField("5540", 8);
        JCheckBox tls = new JCheckBox("TLS (wss) — sertifikalı", true);
        JPanel p = new JPanel(new GridLayout(0, 1, 4, 4));
        p.add(new JLabel("Sunucu adı:")); p.add(name);
        p.add(new JLabel("Port (5539 boşta ise farklı seç):")); p.add(port);
        p.add(tls);
        int r = JOptionPane.showConfirmDialog(this, p, "Yeni Sunucu", OK_CANCEL_OPTION);
        if (r != OK_OPTION) return;
        String nm = name.getText().trim();
        int prt;
        try {
            prt = Integer.parseInt(port.getText().trim());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Geçersiz port.");
            return;
        }
JOptionPane.showMessageDialog(this,
                "Yapılandırma kaydedildi.\nŞimdi bu bileşende bir Node sunucusu başlatılacak "
                        + "(node yüklenmiş olmalı).\nYeni Sunucu: '" + nm + "' port:" + prt
                        + (tls.isSelected() ? "" : " (TLS yok)"),
                "Yeni Sunucu", INFORMATION_MESSAGE);
        saveProfile(nm, prt, tls.isSelected());
        app.startNewServer(nm, prt, tls.isSelected());
    }

    private void exportConfig() {
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File("pfhae_sunucu.json"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Files.copy(profile, fc.getSelectedFile().toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            app.append("Yapılandırma dışa aktarıldı: " + fc.getSelectedFile().getName());
        } catch (Exception ex) {
            app.append("Dışa aktarılamadı: " + ex.getMessage());
        }
    }

    private void importConfig() {
        JFileChooser fc = new JFileChooser();
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            Files.createDirectories(profile.getParent());
            Files.copy(fc.getSelectedFile().toPath(), profile,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            app.append("Yapılandırma içe aktarıldı: " + fc.getSelectedFile().getName());
        } catch (Exception ex) {
            app.append("İçe aktarılamadı: " + ex.getMessage());
        }
    }

    private void saveProfile(String name, int port, boolean tls) {
        try {
            Files.createDirectories(profile.getParent());
            Files.write(profile, Msg.object("name", name, "port", port,
                    "tls", tls ? "1" : "0", "path", "/ws").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            app.append("Yapılandırma kaydedilemedi: " + ex.getMessage());
        }
    }
}