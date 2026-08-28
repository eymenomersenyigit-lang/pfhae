package pfhae;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Karşı cihazın dosya sistemi gezgini (dizin-dizin).
 * - Sol: hızlı yerler (Masaüstü, Belgeler, İndirilenler...) + kök.
 * - Üst: geri/ileri/yukarı/kök, tıklanabilir ekmek kırıntısı + yazılabilir yol.
 * - Çift tık klasöre iner, dosyada "Al" akışını açar; sağ tık menüsü; durum çubuğu.
 * - "Bu klasörü/dosyayı al (kaydet)" sağ tık seçeneği çıktı konumunu popupta sorar.
 */
public final class FsBrowserPanel extends JPanel {

    private final PanelMain app;

    // sol kenar
    private final DefaultListModel<String> sideModel = new DefaultListModel<>();
    private final JList<String> sideList;
    private final List<String> sidePaths = new ArrayList<>();

    // üst
    private final JPanel crumbRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
    private final JButton backBtn = new JButton("←");
    private final JButton fwdBtn = new JButton("→");
    private final JButton upBtn = new JButton("▲");
    private final JButton homeBtn = new JButton("Kök");
    private final JButton refreshBtn = new JButton("Yenile");
    private final JTextField pathField = new JTextField();
    private final JButton goBtn = new JButton("Git");
    private final JButton getBtn = new JButton("İndir");
    private final JButton dirSelBtn = new JButton("Geçerli klasöre git");
    private final JButton newDirBtn = new JButton("Yeni Klasör");
    private final JButton deleteBtn = new JButton("Sil");

    // tablo
    private final DefaultTableModel model =
            new DefaultTableModel(new String[]{"Ad", "Tür", "Boyut", "Yol"}, 0);
    private final JTable table = new JTable(model);
    private final JLabel status = new JLabel(" ");

    private static final class Row {
        final String type, name, full;
        Row(String type, String name, String full) {
            this.type = type;
            this.name = name;
            this.full = full;
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private String curPath = "";
    private String parentPath = "";

    private final Deque<String> backStack = new ArrayDeque<>();
    private final Deque<String> forwardStack = new ArrayDeque<>();

    public FsBrowserPanel(PanelMain app) {
        this.app = app;
        setLayout(new BorderLayout(6, 6));
        setOpaque(false);

        // ---- gezinti çubuğu ----
        JToolBar bar = new JToolBar();
        bar.setOpaque(false);
        bar.setFloatable(false);
        backBtn.setToolTipText("Geri");
        backBtn.setEnabled(false);
        backBtn.addActionListener(e -> back());
        PanelUI.styleAero(backBtn);
        fwdBtn.setToolTipText("İleri");
        fwdBtn.setEnabled(false);
        fwdBtn.addActionListener(e -> forward());
        PanelUI.styleAero(fwdBtn);
        upBtn.setToolTipText("Üst klasör");
        upBtn.addActionListener(e -> navigate(parentPath));
        PanelUI.styleAero(upBtn);
        homeBtn.setToolTipText("Kök (sürücüler)");
        homeBtn.addActionListener(e -> refreshRoot());
        PanelUI.styleAero(homeBtn);
        refreshBtn.setToolTipText("Yenile");
        refreshBtn.addActionListener(e -> requestRefresh());
        PanelUI.styleAero(refreshBtn);
        bar.add(backBtn);
        bar.add(fwdBtn);
        bar.add(upBtn);
        bar.add(homeBtn);
        bar.add(refreshBtn);
        bar.addSeparator();
        getBtn.setToolTipText("Seçili dosyayı indir");
        getBtn.setEnabled(false);
        getBtn.addActionListener(e -> downloadSelected());
        PanelUI.styleAero(getBtn);
        bar.add(getBtn);
        bar.addSeparator();
        dirSelBtn.setToolTipText("Ondaki dosyalara göz at");
        dirSelBtn.setEnabled(false);
        dirSelBtn.addActionListener(e -> openSelectedDir());
        PanelUI.styleAero(dirSelBtn);
        bar.add(dirSelBtn);
        bar.addSeparator();
        newDirBtn.setToolTipText("Seçili klasörün altına yeni klasör oluştur");
        newDirBtn.setEnabled(false);
        newDirBtn.addActionListener(e -> createNewDir());
        PanelUI.styleAero(newDirBtn);
        bar.add(newDirBtn);
        deleteBtn.setToolTipText("Seçili dosya/klasörü sil");
        deleteBtn.setEnabled(false);
        deleteBtn.addActionListener(e -> deleteSelected());
        PanelUI.styleAero(deleteBtn);
        bar.add(deleteBtn);

        JPanel north = new JPanel(new BorderLayout(2, 2));
        north.setOpaque(false);
        north.add(bar, BorderLayout.NORTH);

        crumbRow.setOpaque(false);
        crumbRow.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
        JScrollPane crumbScroll = new JScrollPane(crumbRow,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        crumbScroll.setOpaque(false);
        crumbScroll.getViewport().setOpaque(false);
        crumbScroll.setBorder(BorderFactory.createEmptyBorder());
        crumbScroll.getViewport().setPreferredSize(new Dimension(0, 26));

        JPanel pathRow = new JPanel(new BorderLayout(4, 2));
        pathRow.setOpaque(false);
        pathField.setToolTipText("Yol yazıp Enter / 'Git' — ör. C:\\Users");
        PanelUI.styleGlassInput(pathField);
        pathField.addActionListener(e -> navigate(pathField.getText().trim()));
        goBtn.addActionListener(e -> navigate(pathField.getText().trim()));
        PanelUI.styleAero(goBtn);
        pathRow.add(crumbScroll, BorderLayout.NORTH);
        JPanel pathLine = new JPanel(new BorderLayout(4, 0));
        pathLine.setOpaque(false);
        pathLine.add(pathField, BorderLayout.CENTER);
        pathLine.add(goBtn, BorderLayout.EAST);
        pathRow.add(pathLine, BorderLayout.SOUTH);

        north.add(pathRow, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        // ---- sol: hızlı yerler ----
        sideList = new JList<>(sideModel);
        sideList.setOpaque(true);
        sideList.setBackground(new Color(10, 18, 30));
        sideList.setForeground(new Color(230, 242, 255));
        sideList.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        sideList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        sideList.addListSelectionListener(e -> {
            int i = sideList.getSelectedIndex();
            if (i >= 0 && i < sidePaths.size()) {
                String p = sidePaths.get(i);
                navigate(p == null || p.isEmpty() ? null : p);
            }
        });
        JScrollPane sideScroll = new JScrollPane(sideList);
        sideScroll.setPreferredSize(new Dimension(150, 0));
        sideScroll.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                "Hızlı Yerler", 0, 0, null, new Color(180, 215, 255)));
        PanelUI.makeGlassScroll(sideScroll);
        add(sideScroll, BorderLayout.WEST);

        // ---- tablo ----
        table.setOpaque(true);
        table.setBackground(new Color(10, 18, 30));
        table.setForeground(new Color(230, 242, 255));
        table.getTableHeader().setOpaque(true);
        table.getTableHeader().setBackground(new Color(14, 24, 40));
        table.getTableHeader().setForeground(new Color(210, 230, 255));
        table.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0, 140, 240, 80)));
        table.getTableHeader().setReorderingAllowed(false);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowVerticalLines(false);
        table.setRowHeight(Math.max(22, table.getRowHeight()));
        table.getColumnModel().getColumn(0).setPreferredWidth(260);
        table.getColumnModel().getColumn(1).setPreferredWidth(60);
        table.getColumnModel().getColumn(2).setPreferredWidth(80);
        table.getColumnModel().getColumn(3).setPreferredWidth(0);
        table.getColumnModel().getColumn(3).setMinWidth(0);
        table.getColumnModel().getColumn(3).setMaxWidth(0);
        table.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean focus,
                                                           int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, v, sel, focus, r, c);
                if (comp instanceof JComponent jc) {
                    jc.setOpaque(true);
                    if (sel) {
                        jc.setBackground(new Color(0, 110, 200));
                        jc.setForeground(Color.WHITE);
                    } else {
                        jc.setBackground(r % 2 == 0 ? new Color(10, 18, 30) : new Color(13, 22, 36));
                        jc.setForeground(new Color(230, 242, 255));
                    }
                }
                int m = t.convertRowIndexToModel(r);
                if (c == 0 && m >= 0 && m < rows.size()) {
                    Row row = rows.get(m);
                    if (comp instanceof JLabel lab) {
                        lab.setIcon("D".equals(row.type) ? folderIcon()
                                : ("C".equals(row.type) ? driveIcon() : fileIcon()));
                    }
                }
                if (c == 1 && m >= 0 && m < rows.size()) {
                    if (comp instanceof JLabel lab) {
                        lab.setText("D".equals(rows.get(m).type) ? "Klasör" : "Dosya");
                    }
                }
                return comp;
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int r = table.rowAtPoint(e.getPoint());
                if (r < 0 || r >= rows.size()) return;
                Row row = rows.get(r);
                if (table.getSelectedRow() != r) table.setRowSelectionInterval(r, r);
                if (SwingUtilities.isRightMouseButton(e)) {
                    showMenu(e.getX(), e.getY(), row);
                    return;
                }
                if (e.getClickCount() >= 2) {
                    if ("D".equals(row.type)) applyOpen(row);
                }
            }
        });
        table.getSelectionModel().addListSelectionListener(e -> {
            int m = table.getSelectedRow();
            m = m < 0 ? -1 : table.convertRowIndexToModel(m);
            boolean fileSel = m >= 0 && m < rows.size() && !"D".equals(rows.get(m).type);
            getBtn.setEnabled(fileSel);
            boolean dirSel = m >= 0 && m < rows.size() && "D".equals(rows.get(m).type);
            dirSelBtn.setEnabled(dirSel);
            deleteBtn.setEnabled(m >= 0 && m < rows.size());
            newDirBtn.setEnabled(dirSel);
        });

        JScrollPane tableScroll = new JScrollPane(table);
        PanelUI.makeGlassScroll(tableScroll);
        add(tableScroll, BorderLayout.CENTER);

        status.setForeground(new Color(200, 220, 245));
        status.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        add(status, BorderLayout.SOUTH);
    }

    // ---------- gezinme ----------

    public void refreshRoot() {
        navigate(null);
    }

    private void requestRefresh() {
        request(curPath);
    }

    private void request(String path) {
        if (path == null || path.isEmpty()) app.requestFsRoot();
        else app.requestFs(path);
        status.setText("isteniyor: " + (path == null || path.isEmpty() ? "kök" : path));
    }

    public void navigate(String path) {
        if (path == null) path = "";
        if (path.equals(curPath)) {
            requestRefresh();
            return;
        }
        if (curPath != null && !curPath.isEmpty()) backStack.push(curPath);
        forwardStack.clear();
        updateNavButtons();
        curPath = path;  // talep sırasında henüz yanıt yok; onEntries kesinleştirir
        request(path);
    }

    private void back() {
        if (backStack.isEmpty()) return;
        if (curPath != null && !curPath.isEmpty()) forwardStack.push(curPath);
        curPath = backStack.pop();
        updateNavButtons();
        request(curPath);
    }

    private void forward() {
        if (forwardStack.isEmpty()) return;
        if (curPath != null && !curPath.isEmpty()) backStack.push(curPath);
        curPath = forwardStack.pop();
        updateNavButtons();
        request(curPath);
    }

    private void updateNavButtons() {
        backBtn.setEnabled(!backStack.isEmpty());
        fwdBtn.setEnabled(!forwardStack.isEmpty());
    }

    // ---------- içerik ----------

    private void applyOpen(Row row) {
        if ("D".equals(row.type)) navigate(row.full);
        else pullRow(row);
    }

    private void openSelectedDir() {
        int m = table.getSelectedRow();
        m = m < 0 ? -1 : table.convertRowIndexToModel(m);
        if (m >= 0 && m < rows.size() && "D".equals(rows.get(m).type)) navigate(rows.get(m).full);
    }

    public void refreshCurrent() {
        if (curPath == null || curPath.isEmpty()) requestRefresh();
        else request(curPath);
    }

    private void createNewDir() {
        if (curPath == null || curPath.isEmpty()) {
            status.setText("Kök dizinde klasör oluşturulamaz");
            return;
        }
        String name = JOptionPane.showInputDialog(this, "Yeni klasör adı:", "Yeni Klasör",
                JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        String fullPath = curPath + (curPath.endsWith("\\") ? "" : "\\") + name.trim();
        app.requestFsMkdir(fullPath);
        status.setText("klasör oluşturuluyor: " + fullPath);
    }

    private void createNewDirIn(Row row) {
        String name = JOptionPane.showInputDialog(this, "Yeni klasör adı:", "Yeni Klasör",
                JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        String fullPath = row.full + (row.full.endsWith("\\") ? "" : "\\") + name.trim();
        app.requestFsMkdir(fullPath);
        status.setText("klasör oluşturuluyor: " + fullPath);
    }

    private void deleteSelected() {
        int m = table.getSelectedRow();
        m = m < 0 ? -1 : table.convertRowIndexToModel(m);
        if (m >= 0 && m < rows.size()) deleteRow(rows.get(m));
    }

    private void deleteRow(Row row) {
        String typeName = "D".equals(row.type) ? "klasörü" : "dosyası";
        int ok = JOptionPane.showConfirmDialog(this,
                "'" + row.name + "' " + typeName + " silmek istediğinize emin misiniz?\n\n"
                        + "Yol: " + row.full
                        + ("\nD".equals(row.type) ? "\nTüm içerik silinecek!" : ""),
                "Silme onayı", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (ok != JOptionPane.YES_OPTION) return;
        app.requestFsDelete(row.full);
        status.setText("siliniyor: " + row.full);
    }

    private void downloadSelected() {
        int m = table.getSelectedRow();
        m = m < 0 ? -1 : table.convertRowIndexToModel(m);
        if (m >= 0 && m < rows.size() && !"D".equals(rows.get(m).type)) pullRow(rows.get(m));
    }

    /** "Al": popup ile çıktı konumu istenir (dosya/klasör), ardından uzak çekme başlar. */
    private void pullRow(Row row) {
        boolean isDir = "D".equals(row.type);
        String leaf = new File(row.full).getName();
        JFileChooser fc = new JFileChooser();
        if (isDir) {
            fc.setDialogTitle("Klasör çekilecek — zip olarak kaydet (" + leaf + ")");
            fc.setSelectedFile(new File(leaf + ".zip"));
        } else {
            fc.setDialogTitle("Dosyayı kaydet (" + leaf + ")");
            fc.setSelectedFile(new File(leaf));
        }
        if (fc.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            app.requestFsPull(row.full, fc.getSelectedFile().toPath(), isDir);
            status.setText("çekiliyor: " + row.full + (isDir ? " (zip)" : ""));
        }
    }

    private void showMenu(int x, int y, Row row) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem open = new JMenuItem("D".equals(row.type) ? "Klasöre gir" : "İndir...");
        open.addActionListener(e -> applyOpen(row));
        menu.add(open);
        JMenuItem pull = new JMenuItem("D".equals(row.type)
                ? "Bu klasörü al (zip olarak kaydet)... "
                : "Bu dosyayı al (kaydet)...");
        pull.addActionListener(e -> pullRow(row));
        menu.add(pull);
        JMenuItem copyPath = new JMenuItem("Yolu kopyala");
        copyPath.addActionListener(e -> {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(row.full), null);
        });
        menu.add(copyPath);
        menu.addSeparator();
        if ("D".equals(row.type)) {
            JMenuItem newDir = new JMenuItem("Bu klasörün altına yeni klasör oluştur...");
            newDir.addActionListener(e -> createNewDirIn(row));
            menu.add(newDir);
        }
        JMenuItem del = new JMenuItem("Sil...");
        del.addActionListener(e -> deleteRow(row));
        menu.add(del);
        menu.addSeparator();
        JMenuItem up = new JMenuItem("Üst klasör");
        up.addActionListener(e -> navigate(parentPath));
        JMenuItem refresh = new JMenuItem("Yenile");
        refresh.addActionListener(e -> requestRefresh());
        JMenuItem root = new JMenuItem("Kök (sürücüler)");
        root.addActionListener(e -> refreshRoot());
        menu.add(up);
        menu.add(refresh);
        menu.add(root);
        menu.show(table, x, y);
    }

    private Icon folderIcon() {
        return UIManager.getIcon("FileView.directoryIcon");
    }

    private Icon fileIcon() {
        Icon i = UIManager.getIcon("FileView.fileIcon");
        return i;
    }

    private Icon driveIcon() {
        Icon i = UIManager.getIcon("FileChooser.hardDriveIcon");
        return i;
    }

    // ---------- agent yanıtları ----------

    public void onEntries(String path, String parent, String raw) {
        rows.clear();
        model.setRowCount(0);
        curPath = path == null ? "" : path;
        parentPath = parent == null ? "" : parent;
        pathField.setText(curPath.isEmpty() ? "Kök (sürücüler)" : curPath);
        if (raw != null) {
            for (String line : raw.split("\n")) {
                if (line.isEmpty()) continue;
                String[] p = line.split("\t", 4);
                if (p.length < 4) continue;
                rows.add(new Row(p[0], p[1], p[3]));
                model.addRow(new Object[]{
                        p[1],
                        "D".equals(p[0]) ? "Klasör" : "Dosya",
                        "D".equals(p[0]) ? "" : humanSize(parseSize(p[2])),
                        p[3]
                });
            }
        }
        updateNavButtons();
        rebuildCrumbs();
        status.setText(rows.size() + " öğe"
                + (curPath.isEmpty() ? "" : " · " + curPath));
        table.clearSelection();
    }

    public void onError(String message) {
        status.setText("Hata: " + message);
    }

    /** Hızlı yerler: her satır "ad TAB yol". */
    public void setPlaces(String lines) {
        sideModel.clear();
        sidePaths.clear();
        sideModel.addElement("Kök (sürücüler)");
        sidePaths.add(null);
        if (lines != null) {
            for (String l : lines.split("\n")) {
                if (l.isEmpty()) continue;
                String[] c = l.split("\t", 2);
                if (c.length < 2 || c[1].isEmpty()) continue;
                sideModel.addElement(c[0]);
                sidePaths.add(c[1]);
            }
        }
        sideList.setSelectedIndex(-1);
    }

    private void rebuildCrumbs() {
        crumbRow.removeAll();
        if (curPath == null || curPath.isEmpty()) {
            JButton b = new JButton("Kök (sürücüler)");
            styleCrumb(b, null);
            crumbRow.add(b);
        } else {
            Deque<String> parts = new ArrayDeque<>();
            File f = new File(curPath).getAbsoluteFile();
            while (f != null) {
                parts.push(f.getPath());
                f = f.getParentFile();
            }
            boolean first = true;
            for (String sp : parts) {
                if (!first) {
                    JLabel sep = new JLabel("›");
                    sep.setForeground(Color.GRAY);
                    crumbRow.add(sep);
                }
                JButton b = new JButton(sp);
                styleCrumb(b, sp);
                crumbRow.add(b);
                first = false;
            }
        }
        crumbRow.revalidate();
        crumbRow.repaint();
    }

    private void styleCrumb(JButton b, String target) {
        b.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        b.setContentAreaFilled(false);
        b.setFocusPainted(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.setForeground(new Color(0, 80, 180));
        if (target != null) b.addActionListener(e -> navigate(target));
    }

    /** Seçili dosyanın tam yol(U); klasörse "" döner. */
    public String selectedFilePath() {
        int m = table.getSelectedRow();
        if (m < 0) return "";
        m = table.convertRowIndexToModel(m);
        if (m < 0 || m >= rows.size()) return "";
        Row row = rows.get(m);
        return "D".equals(row.type) ? "" : row.full;
    }

    private static long parseSize(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String humanSize(long b) {
        if (b < 1024) return b + " B";
        double kb = b / 1024.0;
        if (kb < 1024) return String.format("%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format("%.1f MB", mb);
        return String.format("%.1f GB", mb / 1024.0);
    }
}