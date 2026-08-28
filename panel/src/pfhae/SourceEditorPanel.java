package pfhae;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Panele gömülü, VSCode benzeri basit kaynak editörü:
 * - Solda proje kaynak ağacı (agent\src, panel\src, shared\java, server, betikler)
 * - Sağda Java sözdizimi vurgulu, satır numaralı düzenleyici
 * - Kaydet + Agent/Panel derle düğmeleri (uygunsa derler, çıktıyı ana terminale basar)
 */
public final class SourceEditorPanel extends JPanel {

    private final PanelMain app;
    private final JTree tree;
    private final DefaultTreeModel treeModel;
    private final DefaultMutableTreeNode rootNode;
    private final JTextPane editor = new JTextPane();
    private final StyledDocument doc;
    private final JLabel editorStatus = new JLabel(" ");
    private final JButton saveBtn = new JButton("Kaydet");
    private final JButton agentBuildBtn = new JButton("Agent Derle");
    private final JButton panelBuildBtn = new JButton("Panel Derle");
    private final JButton refreshBtn = new JButton("Yenile");
    private final LineNumberView lineNumbers = new LineNumberView();
    private final Timer hlTimer = new Timer(300, e -> applyHighlight());
    private Path currentFile;

    private static final Set<String> IGNORED_DIRS = Set.of(
            "build", "dist", "out", "target", ".git", "node_modules", "temp",
            "exe", "icons", "images", "libs", ".idea", ".vscode", "jdk", "java-runtime", "runtime");
    private static final Set<String> EDITABLE_EXT = Set.of(
            "java", "bat", "cmd", "json", "md", "mjs", "properties", "txt", "xml");

    private static final String[] KEYWORDS = {
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while",
            "record", "var", "sealed", "permits", "yield", "true", "false", "null"
    };

    private static final Style DEFAULT_S;
    private static final Style KW_S;
    private static final Style STR_S;
    private static final Style CMT_S;
    private static final Style NUM_S;
    private static final Style ANN_S;

    static {
        JTextPane p = new JTextPane();
        StyledDocument d = p.getStyledDocument();
        DEFAULT_S = d.addStyle("default", null);
        StyleConstants.setForeground(DEFAULT_S, new Color(230, 242, 255));
        KW_S = d.addStyle("kw", null);
        StyleConstants.setForeground(KW_S, new Color(86, 156, 214));
        StyleConstants.setBold(KW_S, true);
        STR_S = d.addStyle("str", null);
        StyleConstants.setForeground(STR_S, new Color(206, 145, 120));
        CMT_S = d.addStyle("cmt", null);
        StyleConstants.setForeground(CMT_S, new Color(106, 153, 85));
        CMT_S.addAttribute(StyleConstants.Italic, Boolean.TRUE);
        NUM_S = d.addStyle("num", null);
        StyleConstants.setForeground(NUM_S, new Color(181, 206, 168));
        ANN_S = d.addStyle("ann", null);
        StyleConstants.setForeground(ANN_S, new Color(78, 201, 176));
    }

    public SourceEditorPanel(PanelMain app) {
        super(new BorderLayout());
        setOpaque(true);
        setBackground(new Color(11, 19, 34));
        this.app = app;
        this.doc = editor.getStyledDocument();

        rootNode = new DefaultMutableTreeNode("Kaynaklar");
        treeModel = new DefaultTreeModel(rootNode);
        tree = new JTree(treeModel);
        tree.setOpaque(true);
        tree.setBackground(new Color(14, 23, 38));
        tree.setForeground(new Color(230, 242, 255));
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);

        javax.swing.tree.DefaultTreeCellRenderer treeRend = new javax.swing.tree.DefaultTreeCellRenderer();
        treeRend.setBackgroundNonSelectionColor(new Color(14, 23, 38));
        treeRend.setBackgroundSelectionColor(new Color(0, 110, 200));
        treeRend.setTextNonSelectionColor(new Color(230, 242, 255));
        treeRend.setTextSelectionColor(Color.WHITE);
        treeRend.setBorderSelectionColor(new Color(0, 180, 255));
        tree.setCellRenderer(treeRend);

        editor.setOpaque(true);
        editor.setBackground(new Color(10, 17, 28));
        editor.setForeground(new Color(230, 242, 255));
        editor.setCaretColor(Color.WHITE);
        editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        editor.getDocument().putProperty(javax.swing.text.PlainDocument.tabSizeAttribute, 4);
        editorStatus.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        editorStatus.setForeground(new Color(180, 210, 245));

        hlTimer.setRepeats(false);

        JScrollPane editorScroll = new JScrollPane(editor);
        editorScroll.setRowHeaderView(lineNumbers);
        editorScroll.getViewport().addChangeListener(e -> lineNumbers.repaint());
        PanelUI.makeGlassScroll(editorScroll);

        doc.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) { changed(); }
            @Override
            public void removeUpdate(DocumentEvent e) { changed(); }
            @Override
            public void changedUpdate(DocumentEvent e) { changed(); }
        });

        JScrollPane treeScroll = new JScrollPane(tree);
        PanelUI.makeGlassScroll(treeScroll);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                treeScroll, editorScroll);
        split.setOpaque(true);
        split.setBackground(new Color(11, 19, 34));
        split.setDividerLocation(280);
        split.setResizeWeight(0.0);

        JToolBar bar = new JToolBar();
        bar.setOpaque(true);
        bar.setBackground(new Color(14, 23, 38));
        bar.setFloatable(false);
        PanelUI.styleAero(saveBtn);
        PanelUI.styleAero(agentBuildBtn);
        PanelUI.styleAero(panelBuildBtn);
        PanelUI.styleAero(refreshBtn);
        bar.add(saveBtn);
        bar.addSeparator();
        bar.add(agentBuildBtn);
        bar.add(panelBuildBtn);
        bar.addSeparator();
        bar.add(refreshBtn);

        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(true);
        south.setBackground(new Color(11, 19, 34));
        south.add(editorStatus, BorderLayout.NORTH);

        add(bar, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        add(south, BorderLayout.SOUTH);

        saveBtn.addActionListener(e -> save());
        agentBuildBtn.addActionListener(e -> app.buildAgent());
        panelBuildBtn.addActionListener(e -> app.buildPanel());
        refreshBtn.addActionListener(e -> buildTree());

        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) openSelected();
            }
        });
        tree.getInputMap().put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "open");
        tree.getActionMap().put("open", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) { openSelected(); }
        });

        buildTree();
    }

    private void buildTree() {
        rootNode.removeAllChildren();
        File root = app.getProjectRoot();
        walk(root, rootNode);
        treeModel.reload();
        for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
    }

    private void walk(File dir, DefaultMutableTreeNode node) {
        File[] files = dir.listFiles();
        if (files == null) return;
        java.util.Arrays.sort(files, Comparator.comparing(File::getName));
        List<DefaultMutableTreeNode> dirs = new ArrayList<>();
        List<DefaultMutableTreeNode> leaves = new ArrayList<>();
        for (File f : files) {
            String low = f.getName().toLowerCase(Locale.ROOT);
            if (f.isDirectory()) {
                if (IGNORED_DIRS.contains(low)) continue;
                DefaultMutableTreeNode cn = new DefaultMutableTreeNode(new FileNode(f));
                walk(f, cn);
                if (cn.getChildCount() > 0) dirs.add(cn);
            } else {
                int dot = f.getName().lastIndexOf('.');
                String ext = dot >= 0 ? f.getName().substring(dot + 1).toLowerCase(Locale.ROOT) : "";
                if (EDITABLE_EXT.contains(ext)) leaves.add(new DefaultMutableTreeNode(new FileNode(f)));
            }
        }
        dirs.forEach(node::add);
        leaves.forEach(node::add);
    }

    private void openSelected() {
        Object sel = tree.getLastSelectedPathComponent();
        if (!(sel instanceof DefaultMutableTreeNode)) return;
        Object obj = ((DefaultMutableTreeNode) sel).getUserObject();
        if (!(obj instanceof FileNode fn)) return;
        if (fn.file.isDirectory()) return;
        openFile(fn.file.toPath());
    }

    private void openFile(Path p) {
        try {
            String content = Files.readString(p, StandardCharsets.UTF_8);
            currentFile = p;
            editor.setText(content);
            editorStatus.setText(p.toAbsolutePath().toString());
            if (isJava(p)) applyHighlight();
        } catch (Exception e) {
            editorStatus.setText("Açılamadı: " + e.getMessage());
        }
    }

    private boolean isJava(Path p) {
        return p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".java");
    }

    private void save() {
        if (currentFile == null) {
            editorStatus.setText("Açık dosya yok — önce ağaçtan bir dosya seçin.");
            return;
        }
        try {
            Files.writeString(currentFile, editor.getText(), StandardCharsets.UTF_8);
            editorStatus.setText("Kaydedildi: " + currentFile.toAbsolutePath());
        } catch (Exception e) {
            editorStatus.setText("Kaydedilemedi: " + e.getMessage());
        }
    }

    private void changed() {
        lineNumbers.repaint();
        if (currentFile == null || !isJava(currentFile)) return;
        hlTimer.restart();
    }

    private void applyHighlight() {
        if (currentFile == null || !isJava(currentFile)) return;
        String text = editor.getText();
        int len = text.length();
        doc.setCharacterAttributes(0, len, DEFAULT_S, true);
        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                char quote = c;
                int end = i + 1;
                while (end < len && text.charAt(end) != quote) {
                    if (text.charAt(end) == '\\') end++;
                    end++;
                }
                if (end < len) end++;
                doc.setCharacterAttributes(i, end - i, STR_S, true);
                i = end;
            } else if (c == '/' && i + 1 < len && text.charAt(i + 1) == '/') {
                int end = text.indexOf('\n', i);
                if (end < 0) end = len;
                doc.setCharacterAttributes(i, end - i, CMT_S, true);
                i = end;
            } else if (c == '/' && i + 1 < len && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                if (end < 0) end = len;
                else end += 2;
                doc.setCharacterAttributes(i, end - i, CMT_S, true);
                i = end;
            } else if (c == '@') {
                int end = i + 1;
                while (end < len && Character.isJavaIdentifierPart(text.charAt(end))) end++;
                doc.setCharacterAttributes(i, end - i, ANN_S, true);
                i = end;
            } else if (Character.isJavaIdentifierStart(c)) {
                int end = i + 1;
                while (end < len && Character.isJavaIdentifierPart(text.charAt(end))) end++;
                String word = text.substring(i, end);
                if (isKeyword(word)) {
                    doc.setCharacterAttributes(i, end - i, KW_S, true);
                }
                i = end;
            } else if (Character.isDigit(c)) {
                int end = i + 1;
                while (end < len && (Character.isDigit(text.charAt(end))
                        || text.charAt(end) == '.' || text.charAt(end) == '_'
                        || Character.isLetter(text.charAt(end)))) end++;
                doc.setCharacterAttributes(i, end - i, NUM_S, true);
                i = end;
            } else {
                i++;
            }
        }
    }

    private static boolean isKeyword(String w) {
        for (String k : KEYWORDS) {
            if (k.equals(w)) return true;
        }
        return false;
    }

    private static final class FileNode {
        final File file;

        FileNode(File file) {
            this.file = file;
        }

        @Override
        public String toString() {
            return file.getName();
        }
    }

    private final class LineNumberView extends JComponent {
        private final Font fnFont = new Font(Font.MONOSPACED, Font.PLAIN, 12);

        LineNumberView() {
            setPreferredSize(new Dimension(44, 0));
            setOpaque(true);
            setBackground(new Color(14, 23, 38));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Rectangle clip = g.getClipBounds();
            FontMetrics fm = g.getFontMetrics(fnFont);
            int lineHeight = editor.getFontMetrics(editor.getFont()).getHeight();
            int total = lineCount();
            int start = Math.max(0, clip.y / lineHeight - 1);
            int end = Math.min(total, (clip.y + clip.height) / lineHeight + 1);
            g.setColor(getBackground());
            g.fillRect(clip.x, clip.y, clip.width, clip.height);
            g.setColor(new Color(100, 135, 175));
            int width = getWidth();
            for (int i = start; i < end; i++) {
                String num = String.valueOf(i + 1);
                g.setFont(fnFont);
                g.drawString(num, width - 8 - fm.stringWidth(num), (int) ((i + 1) * lineHeight) - 4);
            }
            g.setColor(new Color(25, 55, 90));
            g.drawLine(width - 1, clip.y, width - 1, clip.y + clip.height);
        }

        private int lineCount() {
            try {
                return doc.getDefaultRootElement().getElementCount();
            } catch (Exception e) {
                return 0;
            }
        }
    }
}
