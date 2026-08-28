package pfhae;

import javax.swing.*;
import javax.swing.text.*;
import java.awt.*;
import java.util.*;
import java.util.List;

/**
 * Uzak interaktif terminal sekmesi — çoklu oturum destekli.
 * - Üst: Kabuk seçimi + Yönetici onayı + Aç/Kapat butonları
 * - Orta: JTabbedPane — her oturum ayrı bir sekme (çıktı + giriş)
 * - Oturum sayısına göre SplitPane ile böler (2 yatay, 3+ dikey/zigzag)
 */
public final class TerminalTab extends JPanel {

    private final PanelMain app;

    // üst satır kontrolleri
    private final JComboBox<String> shellBox;
    private final JCheckBox adminBox;
    private final JButton openBtn;
    private final JButton closeAllBtn;
    private final JLabel infoLabel;

    // çoklu oturum alanı
    private final JTabbedPane sessionTabs;
    private final Map<String, SessionPane> sessions = new LinkedHashMap<>();

    public TerminalTab(PanelMain app) {
        this.app = app;
        setLayout(new BorderLayout(4, 4));
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        // --- üst satır ---
        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        topRow.setOpaque(false);
        shellBox = new JComboBox<>(new String[]{"cmd", "powershell"});
        shellBox.setToolTipText("Kabuk türü seç");
        PanelUI.styleGlassInput(shellBox);
        adminBox = new JCheckBox("Yönetici");
        adminBox.setOpaque(false);
        adminBox.setForeground(new Color(220, 235, 255));
        adminBox.setToolTipText("Yönetici olarak aç (agent yöneticiyse)");
        openBtn = new JButton("Yeni Oturum");
        openBtn.setToolTipText("Yeni terminal oturumu aç");
        PanelUI.styleAero(openBtn);
        closeAllBtn = new JButton("Tümünü Kapat");
        closeAllBtn.setToolTipText("Tüm oturumları kapat");
        closeAllBtn.setEnabled(false);
        PanelUI.styleAero(closeAllBtn);
        infoLabel = new JLabel("Kapalı");
        infoLabel.setForeground(new Color(210, 230, 255));

        openBtn.addActionListener(e -> openSession());
        closeAllBtn.addActionListener(e -> closeAll());

        JLabel shellLbl = new JLabel("Kabuk:");
        shellLbl.setForeground(new Color(215, 225, 240));
        topRow.add(shellLbl);
        topRow.add(shellBox);
        topRow.add(adminBox);
        topRow.add(openBtn);
        topRow.add(closeAllBtn);
        topRow.add(Box.createHorizontalStrut(12));
        topRow.add(infoLabel);
        add(topRow, BorderLayout.NORTH);

        // --- oturum sekmeleri ---
        sessionTabs = new JTabbedPane(JTabbedPane.TOP);
        sessionTabs.setOpaque(false);
        sessionTabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        sessionTabs.setTabPlacement(JTabbedPane.TOP);
        add(sessionTabs, BorderLayout.CENTER);

        // boş durum etiketi
        JLabel placeholder = new JLabel("Yeni oturum açmak için 'Yeni Oturum' butonuna basın", SwingConstants.CENTER);
        placeholder.setForeground(Color.GRAY);
        sessionTabs.addTab("", placeholder);
        sessionTabs.setEnabledAt(0, false);
    }

    // ---------- oturum yönetimi ----------

    private void openSession() {
        String shell = (String) shellBox.getSelectedItem();
        boolean admin = adminBox.isSelected();
        String id = UUID.randomUUID().toString().substring(0, 8);

        infoLabel.setText("Açılıyor...");
        openBtn.setEnabled(false);

        SessionPane pane = new SessionPane(id, shell, admin, app);
        sessions.put(id, pane);

        // placeholder'ı kaldır
        if (sessionTabs.getTabCount() == 1 && !sessionTabs.isEnabledAt(0)) {
            sessionTabs.removeAll();
        }

        sessionTabs.addTab(shell + " [" + id + "]", pane);
        sessionTabs.setSelectedComponent(pane);
        sessionTabs.setTabComponentAt(sessionTabs.getSelectedIndex(), createTabHeader(shell, id, pane));

        updateLayout();
        updateInfo();
        app.requestTerminalOpen(id, shell, admin);
    }

    private JPanel createTabHeader(String shell, String id, SessionPane pane) {
        JPanel header = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        header.setOpaque(false);
        JLabel label = new JLabel(shell + " [" + id + "]");
        header.add(label);
        JButton closeBtn = new JButton("\u00D7");
        closeBtn.setMargin(new Insets(0, 2, 0, 2));
        closeBtn.setFont(closeBtn.getFont().deriveFont(Font.BOLD, 11f));
        closeBtn.setOpaque(false);
        closeBtn.setContentAreaFilled(false);
        closeBtn.setBorderPainted(false);
        closeBtn.setToolTipText("Bu oturumu kapat");
        closeBtn.addActionListener(e -> closeSession(id));
        header.add(closeBtn);
        return header;
    }

    void onSessionOpened(String id, String shell, boolean admin) {
        SessionPane pane = sessions.get(id);
        if (pane == null) return;
        pane.onOpened(shell, admin);
        openBtn.setEnabled(true);
        updateInfo();
    }

    void onSessionOpenError(String id, String error) {
        SessionPane pane = sessions.remove(id);
        if (pane != null) {
            sessionTabs.remove(pane);
        }
        openBtn.setEnabled(true);
        if (sessionTabs.getTabCount() == 0) {
            addPlaceholder();
        }
        updateLayout();
        updateInfo();
        JOptionPane.showMessageDialog(this, "Oturum açılamadı: " + error, "Hata", JOptionPane.ERROR_MESSAGE);
    }

    void onOutput(String id, String stream, String data) {
        SessionPane pane = sessions.get(id);
        if (pane != null) pane.onOutput(stream, data);
    }

    private void closeSession(String id) {
        SessionPane pane = sessions.remove(id);
        if (pane != null) {
            pane.shutdown();
            sessionTabs.remove(pane);
        }
        app.requestTerminalClose(id);
        if (sessionTabs.getTabCount() == 0) addPlaceholder();
        updateLayout();
        updateInfo();
    }

    private void closeAll() {
        List<String> ids = new ArrayList<>(sessions.keySet());
        for (String id : ids) closeSession(id);
    }

    private void addPlaceholder() {
        JLabel ph = new JLabel("Yeni oturum açmak için 'Yeni Oturum' butonuna basın", SwingConstants.CENTER);
        ph.setForeground(Color.GRAY);
        sessionTabs.addTab("", ph);
        sessionTabs.setEnabledAt(0, false);
    }

    /** Oturum sayısına göre tabloyu yeniden düzenle: 1=tek, 2=yatay bölü, 3+=dikey */
    private void updateLayout() {
        revalidate();
        repaint();
    }

    private void updateInfo() {
        int n = sessions.size();
        if (n == 0) {
            infoLabel.setText("Kapalı");
            closeAllBtn.setEnabled(false);
        } else {
            int adminCount = 0;
            for (SessionPane p : sessions.values()) if (p.isAdmin()) adminCount++;
            infoLabel.setText(n + " oturum açık"
                    + (adminCount > 0 ? " (" + adminCount + " yönetici)" : ""));
            closeAllBtn.setEnabled(true);
        }
    }

    public void shutdown() {
        for (String id : new ArrayList<>(sessions.keySet())) {
            SessionPane pane = sessions.remove(id);
            if (pane != null) pane.shutdown();
            try { app.requestTerminalClose(id); } catch (Exception ignored) {}
        }
    }

    public boolean hasOpenSessions() {
        return !sessions.isEmpty();
    }

    // ---------- tekil oturum paneli ----------

    private static final class SessionPane extends JPanel {
        private final String id;
        private final String shell;
        private boolean admin = false;
        private final PanelMain app;

        private final JTextPane outputPane;
        private final StyledDocument outputDoc;
        private final JTextField inputField;
        private final JButton sendBtn;
        private final JLabel statusLabel;

        private final Style stdoutStyle, stderrStyle, systemStyle, cmdStyle;

        SessionPane(String id, String shell, boolean admin, PanelMain app) {
            super(new BorderLayout(2, 2));
            setOpaque(false);
            this.id = id;
            this.shell = shell;
            this.admin = admin;
            this.app = app;

            // --- üst: durum ---
            statusLabel = new JLabel("Bağlanıyor...");
            statusLabel.setForeground(new Color(210, 230, 255));
            statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
            add(statusLabel, BorderLayout.NORTH);

            // --- orta: çıktı ---
            outputPane = new JTextPane();
            outputPane.setEditable(false);
            outputPane.setOpaque(true);
            outputPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            outputPane.setBackground(new Color(10, 18, 30));
            outputPane.setForeground(new Color(220, 235, 255));
            outputPane.setCaretColor(Color.WHITE);
            outputDoc = outputPane.getStyledDocument();
            stdoutStyle = makeStyle(new Color(220, 235, 255), false);
            stderrStyle = makeStyle(new Color(255, 90, 90), false);
            systemStyle = makeStyle(new Color(100, 190, 255), false);
            cmdStyle = makeStyle(new Color(50, 235, 120), true);
            JScrollPane scroll = new JScrollPane(outputPane);
            PanelUI.makeGlassScroll(scroll);
            add(scroll, BorderLayout.CENTER);

            // --- alt: giriş ---
            JPanel bottom = new JPanel(new BorderLayout(4, 0));
            bottom.setOpaque(false);
            bottom.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
            inputField = new JTextField();
            inputField.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
            inputField.setEnabled(false);
            PanelUI.styleGlassInput(inputField);
            sendBtn = new JButton("Gönder");
            sendBtn.setEnabled(false);
            PanelUI.styleAero(sendBtn);
            inputField.addActionListener(e -> sendInput());
            sendBtn.addActionListener(e -> sendInput());
            bottom.add(inputField, BorderLayout.CENTER);
            bottom.add(sendBtn, BorderLayout.EAST);
            add(bottom, BorderLayout.SOUTH);
        }

        private Style makeStyle(Color fg, boolean bold) {
            Style s = outputDoc.addStyle("s_" + fg.hashCode(), null);
            StyleConstants.setForeground(s, fg);
            StyleConstants.setFontFamily(s, Font.MONOSPACED);
            StyleConstants.setFontSize(s, 13);
            StyleConstants.setBold(s, bold);
            return s;
        }

        void onOpened(String shellName, boolean isAdmin) {
            this.admin = isAdmin;
            SwingUtilities.invokeLater(() -> {
                inputField.setEnabled(true);
                sendBtn.setEnabled(true);
                statusLabel.setText(shellName + (isAdmin ? " [YÖNETİCİ]" : "") + " [" + id + "]");
                inputField.requestFocusInWindow();
            });
            appendSystem("Oturum açıldı: " + shellName + (isAdmin ? " (YÖNETİCİ)" : ""));
        }

        void onOutput(String stream, String data) {
            if (data == null || data.isEmpty()) return;
            SwingUtilities.invokeLater(() -> {
                try {
                    Style style = "stderr".equals(stream) ? stderrStyle
                            : "system".equals(stream) ? systemStyle : stdoutStyle;
                    outputDoc.insertString(outputDoc.getLength(), data, style);
                    outputPane.setCaretPosition(outputDoc.getLength());
                } catch (BadLocationException ignored) {}
            });
        }

        private void sendInput() {
            String text = inputField.getText();
            if (text.isEmpty()) return;
            app.requestTerminalInput(id, text);
            try {
                outputDoc.insertString(outputDoc.getLength(), text + "\n", cmdStyle);
                outputPane.setCaretPosition(outputDoc.getLength());
            } catch (BadLocationException ignored) {}
            inputField.setText("");
            inputField.requestFocusInWindow();
        }

        private void appendSystem(String text) {
            SwingUtilities.invokeLater(() -> {
                try {
                    outputDoc.insertString(outputDoc.getLength(), text + "\n", systemStyle);
                    outputPane.setCaretPosition(outputDoc.getLength());
                } catch (BadLocationException ignored) {}
            });
        }

        boolean isAdmin() { return admin; }

        void shutdown() {
            try {
                inputField.setEnabled(false);
                sendBtn.setEnabled(false);
                appendSystem("[Oturum kapatıldı]");
            } catch (Exception ignored) {}
        }
    }
}
