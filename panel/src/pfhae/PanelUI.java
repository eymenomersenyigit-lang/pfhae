package pfhae;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.*;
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
    private boolean updatingAgentCombo = false;
    private JTextField cmdField;
    private JButton connectBtn;
    private JButton approvalBtn;
    private JButton buildBtn;
    private JButton cmdBtn;
    private JButton fileUpBtn;
    private JButton fileDownBtn;
    private JButton refreshBtn;
    private JButton serverBtn;
    private JButton killAgentsBtn;
    private JButton walletBtn;
    private JButton acctBtn;
    private JLabel walletDialogBalLbl;
    private JTextArea walletDialogLedgerArea;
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
    private PfeCoinChartPanel activeChart;

    /**
     * Otomatik Ölçeklenen Klasik Retro 3D Mavi Dalga (3D Wave) Program Arka Planı:
     * - Derin Gece Mavisi - Siyah Degrade Zemin
     * - 3D Perspektif Izgara ve Tel Kafes Ufuk Hattı
     * - Matematiksel 28 Katmanlı 3D Mavi / Camgöbeği Dalga Şeritleri (3D Sine/Cosine Wave Ribbons)
     * - Parlayan Neon Elektrik Mavi Dalga Sırtı (Electric Cyan Wave Crest)
     * - Pencere boyutu değiştikçe dinamik otomatik ölçekleme (Auto-Scale)
     */
    public static final class RetroJavaBackgroundPanel extends JPanel {
        public RetroJavaBackgroundPanel(LayoutManager layout) {
            super(layout);
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            int w = getWidth();
            int h = getHeight();

            // 1. Derin Gece Mavisi - Siyah Degrade Zemin
            GradientPaint bgGp = new GradientPaint(0, 0, new Color(8, 14, 26), 0, h, new Color(2, 4, 8));
            g2.setPaint(bgGp);
            g2.fillRect(0, 0, w, h);

            // 2. 3D Perspektif Izgara Çizgileri
            g2.setColor(new Color(0, 140, 255, 12));
            int vanishX = w / 2;
            int vanishY = (int) (h * 0.35);
            for (int x = -w; x <= 2 * w; x += 60) {
                g2.drawLine(vanishX, vanishY, x, h);
            }
            for (int y = (int)(h * 0.4); y < h; y += (int)Math.max(8, (y - vanishY) * 0.25)) {
                g2.drawLine(0, y, w, y);
            }

            // 3. Klasik Retro 3D Wave Şeritleri (Dinamik Otomatik Ölçekleme)
            int waveCount = 28;
            for (int i = waveCount; i >= 0; i--) {
                double depth = (double) i / waveCount;
                double yOffset = h * 0.45 + depth * (h * 0.40);
                double amp1 = (h * 0.12) * (1.0 - depth * 0.4);
                double amp2 = (h * 0.08) * (1.0 - depth * 0.3);
                double phase = depth * 2.2;

                java.awt.geom.Path2D.Double wavePath = new java.awt.geom.Path2D.Double();
                wavePath.moveTo(0, h);
                int steps = 100;
                for (int s = 0; s <= steps; s++) {
                    double t = (double) s / steps;
                    double x = t * w;
                    double y = yOffset 
                            + Math.sin(t * Math.PI * 2.5 + phase) * amp1 
                            + Math.cos(t * Math.PI * 1.5 - phase * 0.8) * amp2;
                    wavePath.lineTo(x, y);
                }
                wavePath.lineTo(w, h);
                wavePath.closePath();

                int alpha = (int) (14 + (1.0 - depth) * 42);
                int rVal = (int) (0 + (1.0 - depth) * 20);
                int gVal = (int) (40 + (1.0 - depth) * 160);
                int bVal = (int) (120 + (1.0 - depth) * 135);
                g2.setColor(new Color(rVal, Math.min(255, gVal), Math.min(255, bVal), Math.min(255, alpha)));
                g2.fill(wavePath);

                if (i % 2 == 0) {
                    int lineAlpha = (int) (35 + (1.0 - depth) * 130);
                    g2.setStroke(new BasicStroke((float) (0.8 + (1.0 - depth) * 1.4)));
                    g2.setColor(new Color(0, Math.min(255, gVal + 40), 255, Math.min(255, lineAlpha)));
                    java.awt.geom.Path2D.Double edgePath = new java.awt.geom.Path2D.Double();
                    for (int s = 0; s <= steps; s++) {
                        double t = (double) s / steps;
                        double x = t * w;
                        double y = yOffset 
                                + Math.sin(t * Math.PI * 2.5 + phase) * amp1 
                                + Math.cos(t * Math.PI * 1.5 - phase * 0.8) * amp2;
                        if (s == 0) edgePath.moveTo(x, y);
                        else edgePath.lineTo(x, y);
                    }
                    g2.draw(edgePath);
                }
            }

            // 4. Ön planda parlayan 3D Neon Dalga Hattı
            g2.setStroke(new BasicStroke(2.2f));
            GradientPaint neonGp = new GradientPaint(0, (float)(h * 0.5), new Color(0, 240, 255, 200), 
                                                     w, (float)(h * 0.7), new Color(0, 120, 255, 170));
            g2.setPaint(neonGp);
            java.awt.geom.Path2D.Double crestPath = new java.awt.geom.Path2D.Double();
            for (int s = 0; s <= 100; s++) {
                double t = (double) s / 100;
                double x = t * w;
                double y = h * 0.52 
                        + Math.sin(t * Math.PI * 2.5) * (h * 0.12) 
                        + Math.cos(t * Math.PI * 1.5) * (h * 0.08);
                if (s == 0) crestPath.moveTo(x, y);
                else crestPath.lineTo(x, y);
            }
            g2.draw(crestPath);

            // 5. İnce Scanline dokusu
            g2.setColor(new Color(255, 255, 255, 3));
            for (int y = 0; y < h; y += 3) {
                g2.drawLine(0, y, w, y);
            }

            // 6. Retro Çerçeve ve Damga
            g2.setStroke(new BasicStroke(1.2f));
            g2.setColor(new Color(0, 180, 255, 45));
            g2.drawRect(8, 8, w - 16, h - 16);

            g2.setFont(new Font("Monospaced", Font.BOLD, 10));
            g2.setColor(new Color(0, 200, 255, 50));
            g2.drawString("PFHAE 3D WAVE // RETRO WORKSTATION", w - 240, h - 14);

            g2.dispose();
        }
    }

    /**
     * Şeffaf Retro Sekme Tasarımı:
     * - Opak gri/beyaz blokları tamamen kaldırır
     * - Aktif sekmede derin cam mavisi ve parlak üst çizgi
     * - Pasif sekmelerde şeffaf minimalist cam buton görünümü
     */
    public static final class RetroTabbedPaneUI extends javax.swing.plaf.basic.BasicTabbedPaneUI {
        @Override
        protected void installDefaults() {
            super.installDefaults();
            tabPane.setOpaque(false);
        }

        @Override
        protected void paintTabArea(Graphics g, int tabPlacement, int selectedIndex) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(new Color(10, 16, 26, 120));
            g2.fillRect(0, 0, tabPane.getWidth(), 30);
            g2.dispose();
            super.paintTabArea(g, tabPlacement, selectedIndex);
        }

        @Override
        protected void paintTabBackground(Graphics g, int tabPlacement, int tabIndex, int x, int y, int w, int h, boolean isSelected) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int arc = 6;
            if (isSelected) {
                GradientPaint gp = new GradientPaint(x, y, new Color(18, 50, 90, 220), x, y + h, new Color(8, 22, 45, 230));
                g2.setPaint(gp);
                g2.fillRoundRect(x + 1, y + 1, w - 2, h + 2, arc, arc);
                g2.setColor(new Color(0, 180, 255));
                g2.fillRect(x + 2, y + 1, w - 4, 2);
                g2.setColor(new Color(100, 180, 255, 140));
                g2.drawRoundRect(x + 1, y + 1, w - 2, h + 2, arc, arc);
            } else {
                g2.setColor(new Color(255, 255, 255, 12));
                g2.fillRoundRect(x + 1, y + 3, w - 2, h - 3, arc, arc);
                g2.setColor(new Color(255, 255, 255, 25));
                g2.drawRoundRect(x + 1, y + 3, w - 2, h - 3, arc, arc);
            }
            g2.dispose();
        }

        @Override
        protected void paintContentBorder(Graphics g, int tabPlacement, int selectedIndex) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = tabPane.getWidth();
            int h = tabPane.getHeight();
            g2.setColor(new Color(100, 160, 220, 50));
            g2.drawRoundRect(0, 28, w - 1, h - 29, 6, 6);
            g2.dispose();
        }

        @Override
        protected void paintText(Graphics g, int tabPlacement, Font font, FontMetrics metrics, int tabIndex, String title, Rectangle textRect, boolean isSelected) {
            g.setFont(font.deriveFont(isSelected ? Font.BOLD : Font.PLAIN, 12f));
            g.setColor(isSelected ? new Color(245, 250, 255) : new Color(170, 190, 215));
            g.drawString(title, textRect.x, textRect.y + metrics.getAscent());
        }
    }

    /**
     * Windows 7 Aero Glass şeffaf cam buton tasarımı:
     * - Yarı saydam cam degrade dolgu
     * - Üst yarıda parlak kristal cam yansıması (specular highlight)
     * - İnce mavi/beyaz parıltılı cam çerçeve ve hover efekti
     */
    public static final class AeroButtonUI extends javax.swing.plaf.basic.BasicButtonUI {
        @Override
        public void installUI(JComponent c) {
            super.installUI(c);
            AbstractButton b = (AbstractButton) c;
            b.setOpaque(false);
            b.setContentAreaFilled(false);
            b.setFocusPainted(false);
            b.setBorder(BorderFactory.createEmptyBorder(5, 11, 5, 11));
            b.setForeground(new Color(240, 246, 255));
            b.setFont(b.getFont().deriveFont(Font.BOLD, 12f));
        }

        @Override
        public void paint(Graphics g, JComponent c) {
            AbstractButton b = (AbstractButton) c;
            ButtonModel model = b.getModel();
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);

            int w = c.getWidth();
            int h = c.getHeight();
            int arc = 6;

            boolean enabled = b.isEnabled();
            boolean hover = model.isRollover() && enabled;
            boolean pressed = model.isPressed() && enabled;

            Color topCol, botCol, borderCol, glossCol;
            if (!enabled) {
                topCol = new Color(255, 255, 255, 14);
                botCol = new Color(255, 255, 255, 6);
                borderCol = new Color(255, 255, 255, 25);
                glossCol = new Color(255, 255, 255, 12);
                b.setForeground(new Color(130, 145, 165));
            } else if (pressed) {
                topCol = new Color(20, 50, 85, 210);
                botCol = new Color(35, 80, 125, 230);
                borderCol = new Color(130, 200, 255, 220);
                glossCol = new Color(255, 255, 255, 40);
                b.setForeground(new Color(255, 255, 255));
            } else if (hover) {
                topCol = new Color(255, 255, 255, 80);
                botCol = new Color(80, 160, 240, 150);
                borderCol = new Color(160, 225, 255, 230);
                glossCol = new Color(255, 255, 255, 130);
                b.setForeground(new Color(255, 255, 255));
            } else {
                topCol = new Color(255, 255, 255, 42);
                botCol = new Color(255, 255, 255, 14);
                borderCol = new Color(200, 230, 255, 120);
                glossCol = new Color(255, 255, 255, 70);
                b.setForeground(new Color(235, 245, 255));
            }

            // 1. Zemin cam degrade dolgu
            GradientPaint baseGp = new GradientPaint(0, 0, topCol, 0, h, botCol);
            g2.setPaint(baseGp);
            g2.fillRoundRect(0, 0, w, h, arc, arc);

            // 2. Win7 Aero üst cam parıltısı (Gloss highlight)
            GradientPaint glossGp = new GradientPaint(0, 0, glossCol, 0, h / 2, new Color(255, 255, 255, 5));
            g2.setPaint(glossGp);
            g2.fillRoundRect(1, 1, w - 2, Math.max(1, (h / 2) - 1), arc, arc);

            // 3. Cam çerçeve çizgisi
            g2.setColor(borderCol);
            g2.drawRoundRect(0, 0, w - 1, h - 1, arc, arc);

            super.paint(g2, c);
            g2.dispose();
        }
    }

    public static final class HeaderGlassPanel extends JPanel {
        public HeaderGlassPanel(LayoutManager layout) {
            super(layout);
            setOpaque(false);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(new Color(0, 150, 240, 75), 1, true),
                    BorderFactory.createEmptyBorder(6, 10, 6, 10)
            ));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            GradientPaint gp = new GradientPaint(0, 0, new Color(10, 18, 32, 220), 0, h, new Color(6, 11, 20, 240));
            g2.setPaint(gp);
            g2.fillRoundRect(0, 0, w, h, 8, 8);
            g2.setColor(new Color(255, 255, 255, 18));
            g2.drawLine(2, 1, w - 3, 1);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    public static void styleMenuBar(JMenuBar bar) {
        if (bar == null) return;
        bar.setOpaque(true);
        bar.setBackground(new Color(6, 11, 20));
        bar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0, 140, 240, 75)));
    }

    public static void styleMenu(JMenu m) {
        if (m == null) return;
        m.setOpaque(false);
        m.setForeground(new Color(220, 235, 255));
        m.setFont(new Font("SansSerif", Font.PLAIN, 12));
        m.getPopupMenu().setBackground(new Color(8, 15, 26));
        m.getPopupMenu().setBorder(BorderFactory.createLineBorder(new Color(0, 140, 240, 110)));
    }

    public static void styleMenuItem(JMenuItem item) {
        if (item == null) return;
        item.setOpaque(true);
        item.setBackground(new Color(8, 15, 26));
        item.setForeground(new Color(220, 235, 255));
        item.setFont(new Font("SansSerif", Font.PLAIN, 12));
        item.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
    }

    /**
     * Windows 7 Aero Glass Başlık Çubuğu.
     */
    public static final class AeroTitleBar extends JPanel {
        private final JFrame targetFrame;
        private Point dragStart;

        public AeroTitleBar(JFrame frame, String title) {
            this.targetFrame = frame;
            setLayout(new BorderLayout());
            setPreferredSize(new Dimension(0, 32));
            setOpaque(false);
            setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0, 150, 240, 90)));

            // Sol: Simge + Başlık (Aero Glow ile)
            JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
            left.setOpaque(false);

            JLabel titleLbl = new JLabel(title) {
                @Override
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                    String txt = getText();
                    FontMetrics fm = g2.getFontMetrics(getFont());
                    int x = 0;
                    int y = fm.getAscent() + 2;

                    // Win7 Aero Metin Glow
                    g2.setFont(getFont());
                    g2.setColor(new Color(0, 180, 255, 90));
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            if (dx != 0 || dy != 0) g2.drawString(txt, x + dx, y + dy);
                        }
                    }
                    g2.setColor(Color.WHITE);
                    g2.drawString(txt, x, y);
                    g2.dispose();
                }
            };
            titleLbl.setFont(new Font("Segoe UI", Font.BOLD, 12));
            titleLbl.setForeground(Color.WHITE);

            JLabel iconLbl = new JLabel("[PFHAE]");
            iconLbl.setFont(new Font("Segoe UI", Font.BOLD, 11));
            iconLbl.setForeground(new Color(0, 200, 255));
            left.add(iconLbl);
            left.add(titleLbl);
            add(left, BorderLayout.WEST);

            // Sağ: Windows 7 Aero Minimize, Maximize ve Parlayan Kırmızı Kapatma Butonu
            JPanel captionBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 1, 3));
            captionBtns.setOpaque(false);

            AeroCaptionButton minBtn = new AeroCaptionButton("—", false, () -> {
                targetFrame.setExtendedState(JFrame.ICONIFIED);
            });
            minBtn.setToolTipText("Simge Durumuna Küçült");

            AeroCaptionButton maxBtn = new AeroCaptionButton("□", false, () -> {
                if (targetFrame.getExtendedState() == JFrame.MAXIMIZED_BOTH) {
                    targetFrame.setExtendedState(JFrame.NORMAL);
                } else {
                    targetFrame.setExtendedState(JFrame.MAXIMIZED_BOTH);
                }
            });
            maxBtn.setToolTipText("Ekranı Kapla / Geri Yükle");

            AeroCaptionButton closeBtn = new AeroCaptionButton("✕", true, () -> {
                targetFrame.dispatchEvent(new WindowEvent(targetFrame, WindowEvent.WINDOW_CLOSING));
            });
            closeBtn.setToolTipText("Kapat");

            captionBtns.add(minBtn);
            captionBtns.add(maxBtn);
            captionBtns.add(closeBtn);
            add(captionBtns, BorderLayout.EAST);

            // Pencere taşıma ve çift tıklama ile tam ekran
            MouseAdapter ma = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    dragStart = e.getPoint();
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (dragStart != null && targetFrame.getExtendedState() != JFrame.MAXIMIZED_BOTH) {
                        Point cur = targetFrame.getLocation();
                        targetFrame.setLocation(cur.x + e.getX() - dragStart.x, cur.y + e.getY() - dragStart.y);
                    }
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        if (targetFrame.getExtendedState() == JFrame.MAXIMIZED_BOTH) {
                            targetFrame.setExtendedState(JFrame.NORMAL);
                        } else {
                            targetFrame.setExtendedState(JFrame.MAXIMIZED_BOTH);
                        }
                    }
                }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
            left.addMouseListener(ma);
            left.addMouseMotionListener(ma);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();

            // Win7 Aero Cam Degrade
            GradientPaint gp = new GradientPaint(0, 0, new Color(24, 48, 85, 235), 0, h, new Color(10, 20, 36, 245));
            g2.setPaint(gp);
            g2.fillRect(0, 0, w, h);

            // Üst İnce Cam Parıltısı
            g2.setColor(new Color(255, 255, 255, 65));
            g2.drawLine(0, 0, w, 0);
            g2.setColor(new Color(255, 255, 255, 25));
            g2.drawLine(0, 1, w, 1);

            g2.dispose();
            super.paintComponent(g);
        }
    }

    /**
     * Windows 7 Aero Başlık Butonu (Kırmızı Cam Kapatma ve Mavi Cam Büyütme/Küçültme).
     */
    public static final class AeroCaptionButton extends JComponent {
        private final String label;
        private final boolean isClose;
        private final Runnable action;
        private boolean hover = false;
        private boolean pressed = false;

        public AeroCaptionButton(String label, boolean isClose, Runnable action) {
            this.label = label;
            this.isClose = isClose;
            this.action = action;
            setPreferredSize(new Dimension(isClose ? 48 : 34, 24));
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    pressed = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isLeftMouseButton(e)) {
                        pressed = true;
                        repaint();
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (pressed && hover && action != null) {
                        action.run();
                    }
                    pressed = false;
                    repaint();
                }
            });
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            int w = getWidth();
            int h = getHeight();

            if (isClose) {
                // Windows 7 Kırmızı Cam Kapatma Butonu (Aero Red Gloss)
                Color topCol = hover ? (pressed ? new Color(180, 20, 20, 240) : new Color(245, 60, 60, 240))
                                     : new Color(170, 35, 35, 140);
                Color botCol = hover ? (pressed ? new Color(120, 10, 10, 255) : new Color(175, 20, 20, 245))
                                     : new Color(110, 20, 20, 160);
                Color borderCol = hover ? new Color(255, 120, 120, 220) : new Color(220, 60, 60, 110);

                GradientPaint gp = new GradientPaint(0, 0, topCol, 0, h, botCol);
                g2.setPaint(gp);
                g2.fillRoundRect(1, 1, w - 2, h - 2, 4, 4);

                // Üst Cam Parıltısı
                GradientPaint gloss = new GradientPaint(0, 1, new Color(255, 255, 255, hover ? 140 : 60), 0, h / 2, new Color(255, 255, 255, 10));
                g2.setPaint(gloss);
                g2.fillRoundRect(2, 2, w - 4, Math.max(1, h / 2 - 2), 3, 3);

                // Kenarlık
                g2.setColor(borderCol);
                g2.drawRoundRect(1, 1, w - 3, h - 3, 4, 4);

                // Çapraz X Çizimi
                g2.setColor(Color.WHITE);
                g2.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = w / 2;
                int cy = h / 2;
                int sz = 4;
                g2.drawLine(cx - sz, cy - sz, cx + sz, cy + sz);
                g2.drawLine(cx + sz, cy - sz, cx - sz, cy + sz);
            } else {
                // Windows 7 Mavi Cam Minimize / Maximize Butonları
                if (hover) {
                    Color topCol = pressed ? new Color(20, 80, 160, 220) : new Color(40, 140, 240, 220);
                    Color botCol = pressed ? new Color(10, 45, 100, 240) : new Color(15, 70, 150, 240);
                    GradientPaint gp = new GradientPaint(0, 0, topCol, 0, h, botCol);
                    g2.setPaint(gp);
                    g2.fillRoundRect(1, 1, w - 2, h - 2, 4, 4);

                    // Üst Cam Parıltısı
                    GradientPaint gloss = new GradientPaint(0, 1, new Color(255, 255, 255, 120), 0, h / 2, new Color(255, 255, 255, 10));
                    g2.setPaint(gloss);
                    g2.fillRoundRect(2, 2, w - 4, Math.max(1, h / 2 - 2), 3, 3);

                    // Kenarlık
                    g2.setColor(new Color(100, 200, 255, 190));
                    g2.drawRoundRect(1, 1, w - 3, h - 3, 4, 4);
                } else {
                    g2.setColor(new Color(255, 255, 255, 12));
                    g2.fillRoundRect(1, 1, w - 2, h - 2, 4, 4);
                }

                g2.setColor(new Color(235, 245, 255));
                int cx = w / 2;
                int cy = h / 2;
                if ("—".equals(label)) {
                    g2.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g2.drawLine(cx - 5, cy + 3, cx + 5, cy + 3);
                } else {
                    g2.setStroke(new BasicStroke(1.5f));
                    g2.drawRect(cx - 5, cy - 5, 10, 10);
                    g2.drawLine(cx - 5, cy - 3, cx + 5, cy - 3);
                }
            }

            g2.dispose();
        }
    }

    public static void attachWindowResizeListener(JFrame frame) {
        final int BORDER_DRAG_THICKNESS = 6;
        MouseAdapter ma = new MouseAdapter() {
            private int cursorType = Cursor.DEFAULT_CURSOR;
            private Point startPt;
            private Rectangle startBounds;

            @Override
            public void mouseMoved(MouseEvent e) {
                if (frame.getExtendedState() == JFrame.MAXIMIZED_BOTH) {
                    frame.setCursor(Cursor.getDefaultCursor());
                    return;
                }
                int w = frame.getWidth();
                int h = frame.getHeight();
                int x = e.getX();
                int y = e.getY();
                int type = Cursor.DEFAULT_CURSOR;

                boolean top = y <= BORDER_DRAG_THICKNESS;
                boolean bot = y >= h - BORDER_DRAG_THICKNESS;
                boolean left = x <= BORDER_DRAG_THICKNESS;
                boolean right = x >= w - BORDER_DRAG_THICKNESS;

                if (top && left) type = Cursor.NW_RESIZE_CURSOR;
                else if (top && right) type = Cursor.NE_RESIZE_CURSOR;
                else if (bot && left) type = Cursor.SW_RESIZE_CURSOR;
                else if (bot && right) type = Cursor.SE_RESIZE_CURSOR;
                else if (top) type = Cursor.N_RESIZE_CURSOR;
                else if (bot) type = Cursor.S_RESIZE_CURSOR;
                else if (left) type = Cursor.W_RESIZE_CURSOR;
                else if (right) type = Cursor.E_RESIZE_CURSOR;

                cursorType = type;
                frame.setCursor(Cursor.getPredefinedCursor(type));
            }

            @Override
            public void mousePressed(MouseEvent e) {
                startPt = e.getLocationOnScreen();
                startBounds = frame.getBounds();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                if (cursorType == Cursor.DEFAULT_CURSOR || startPt == null || startBounds == null) return;
                Point curPt = e.getLocationOnScreen();
                int dx = curPt.x - startPt.x;
                int dy = curPt.y - startPt.y;

                Rectangle r = new Rectangle(startBounds);
                Dimension min = frame.getMinimumSize();
                if (min == null) min = new Dimension(800, 600);

                if (cursorType == Cursor.E_RESIZE_CURSOR || cursorType == Cursor.NE_RESIZE_CURSOR || cursorType == Cursor.SE_RESIZE_CURSOR) {
                    r.width = Math.max(min.width, startBounds.width + dx);
                }
                if (cursorType == Cursor.S_RESIZE_CURSOR || cursorType == Cursor.SW_RESIZE_CURSOR || cursorType == Cursor.SE_RESIZE_CURSOR) {
                    r.height = Math.max(min.height, startBounds.height + dy);
                }
                if (cursorType == Cursor.W_RESIZE_CURSOR || cursorType == Cursor.NW_RESIZE_CURSOR || cursorType == Cursor.SW_RESIZE_CURSOR) {
                    int newW = Math.max(min.width, startBounds.width - dx);
                    r.x = startBounds.x + (startBounds.width - newW);
                    r.width = newW;
                }
                if (cursorType == Cursor.N_RESIZE_CURSOR || cursorType == Cursor.NW_RESIZE_CURSOR || cursorType == Cursor.NE_RESIZE_CURSOR) {
                    int newH = Math.max(min.height, startBounds.height - dy);
                    r.y = startBounds.y + (startBounds.height - newH);
                    r.height = newH;
                }
                frame.setBounds(r);
                frame.validate();
            }
        };
        frame.addMouseListener(ma);
        frame.addMouseMotionListener(ma);
    }

    public static void styleAero(AbstractButton btn) {
        if (btn == null) return;
        btn.setUI(new AeroButtonUI());
        btn.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        btn.setFocusPainted(false);
    }

    public static void styleGlassInput(JComponent c) {
        if (c == null) return;
        c.setOpaque(true);
        c.setBackground(new Color(10, 18, 30));
        c.setForeground(new Color(240, 248, 255));
        c.setFont(new Font("SansSerif", Font.PLAIN, 12));
        c.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0, 150, 240, 120), 1, true),
                BorderFactory.createEmptyBorder(3, 6, 3, 6)
        ));
        if (c instanceof JTextField tf) {
            tf.setCaretColor(new Color(240, 248, 255));
        }
    }

    public static void makeGlassScroll(JScrollPane sp) {
        if (sp == null) return;
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0, 160, 255, 75), 1, true),
                BorderFactory.createEmptyBorder(2, 2, 2, 2)
        ));
    }

    public static void makeGlassArea(javax.swing.text.JTextComponent ta) {
        if (ta == null) return;
        ta.setOpaque(false);
        ta.setBackground(new Color(12, 18, 28, 140));
        ta.setForeground(new Color(230, 242, 255));
        ta.setCaretColor(new Color(255, 255, 255));
    }

    public PanelUI(PanelMain app) {
        this.app = app;
    }

    public void buildAndShow() {
        SwingUtilities.invokeLater(() -> {
            frame = new JFrame("PFHAE Arayüz (kontrol paneli)");
            frame.setUndecorated(true);
            frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            frame.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosing(java.awt.event.WindowEvent e) {
                    if (terminalTab != null) terminalTab.shutdown();
                    frame.dispose();
                    System.exit(0);
                }
            });

            RetroJavaBackgroundPanel rootPane = new RetroJavaBackgroundPanel(new BorderLayout(0, 6));
            rootPane.setBorder(BorderFactory.createLineBorder(new Color(0, 150, 240, 140), 1));
            frame.setContentPane(rootPane);

            AeroTitleBar titleBar = new AeroTitleBar(frame, "PFHAE Arayüz (kontrol paneli)");

            status = new JLabel("  ○ Bağlı değil (Çevrimdışı)");
            status.setFont(new Font("SansSerif", Font.BOLD, 12));
            status.setForeground(new Color(190, 215, 245));
            status.setBorder(BorderFactory.createEmptyBorder(2, 4, 4, 4));

            HeaderGlassPanel top = new HeaderGlassPanel(new BorderLayout(4, 4));

            // ---- satır 1: bağlantı (Token / WS ayrı ve etiketli) ----
            JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT));
            row1.setOpaque(false);
            JLabel tokenLbl = new JLabel("Token:");
            tokenLbl.setForeground(new Color(215, 225, 240));
            row1.add(tokenLbl);
            tokenField = new JTextField(Token.raw(), 14);
            tokenField.setToolTipText("Gömülü doğru token önceden yazıldı; gerekirse değiştir.");
            styleGlassInput(tokenField);
            row1.add(tokenField);

            row1.add(Box.createHorizontalStrut(18));
            JLabel wsLbl = new JLabel("WS:");
            wsLbl.setForeground(new Color(215, 225, 240));
            row1.add(wsLbl);
            wsCombo = new JComboBox<>(app.getWsHistory().toArray(new String[0]));
            wsCombo.setEditable(true);
            wsCombo.setPrototypeDisplayValue("ws://webwss.gelistiriyoruz.com/ws");
            wsCombo.setToolTipText("WebSocket adresi — yeni bir adres yazıp Bağlan'a basarsan geçmişe eklenir.");
            if (wsCombo.getItemCount() == 0) wsCombo.setSelectedItem(app.getWsUrl());
            styleGlassInput(wsCombo);
            row1.add(wsCombo);

            row1.add(Box.createHorizontalStrut(18));
            connectBtn = new JButton("Sunucuya Bağlan");
            buildBtn = new JButton("Agent Üret (build)");
            JButton panelBtn = new JButton("Panel Üret");
            panelBtn.setToolTipText("Paneli tek dosya EXE (veya JAR) olarak üretir (jlink + launcher).");
            approvalBtn = new JButton("Onay İste (Agent)");
            approvalBtn.setEnabled(false);

            styleAero(connectBtn);
            styleAero(buildBtn);
            styleAero(panelBtn);
            styleAero(approvalBtn);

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
            row2.setOpaque(false);
            JLabel targetLbl = new JLabel("Hedef:");
            targetLbl.setForeground(new Color(215, 225, 240));
            row2.add(targetLbl);
            agentCombo = new JComboBox<>(new String[]{""});
            agentCombo.setToolTipText("Komut/dosya gönderilecek agent. 'agent' kalırsa varsayılan kullanılır.");
            styleGlassInput(agentCombo);
            agentCombo.addActionListener(e -> {
                if (updatingAgentCombo) return;
                String targetId = extractTargetId(agentCombo.getSelectedItem());
                app.setTargetAgent(targetId);
                updateButtons();
            });
            refreshBtn = new JButton("Listeyi Yenile");
            refreshBtn.addActionListener(e -> app.refreshAgents());
            styleAero(refreshBtn);
            row2.add(agentCombo);
            row2.add(refreshBtn);
            serverBtn = new JButton("Sunucu");
            serverBtn.setToolTipText("Faz 3 — WS sunucu yönetimi: istatistik, oturumlar, günlük, yeni sunucu");
            serverBtn.addActionListener(e -> openServerWindow());
            styleAero(serverBtn);
            row2.add(serverBtn);
            killAgentsBtn = new JButton("Agentları İmha Et");
            killAgentsBtn.setToolTipText("Karşı bilgisayardaki tüm PFHAE agent'larını tara ve seçtiklerini sonlandır");
            killAgentsBtn.addActionListener(e -> {
                app.requestAgentScan();
                append("Agent taranıyor...");
            });
            styleAero(killAgentsBtn);
            row2.add(killAgentsBtn);

            walletBtn = new JButton("PfE Cüzdan & DB Shop");
            walletBtn.setToolTipText("PfE coin bakiyesi (+20 ödül), canlı grafik tablosu ve şifreli DB Shop");
            walletBtn.addActionListener(e -> openWalletShopDialog());
            styleAero(walletBtn);
            row2.add(walletBtn);

            acctBtn = new JButton("Hesap (Giriş / Kayıt)");
            acctBtn.setToolTipText("Sunucu hesap yönetimi");
            acctBtn.addActionListener(e -> openAccountDialog());
            styleAero(acctBtn);
            row2.add(acctBtn);

            JPanel row3 = new JPanel(new FlowLayout(FlowLayout.LEFT));
            row3.setOpaque(false);
            cmdField = new JTextField(28);
            cmdField.setToolTipText("agent üzerinde cmd /c ile çalıştırılacak komut");
            styleGlassInput(cmdField);
            cmdBtn = new JButton("Komut Gönder");
            fileUpBtn = new JButton("Dosya Gönder");
            fileDownBtn = new JButton("Dosya Al");

            styleAero(cmdBtn);
            styleAero(fileUpBtn);
            styleAero(fileDownBtn);

            cmdBtn.addActionListener(e -> { app.sendCmd(cmdField.getText()); cmdField.setText(""); });
            fileUpBtn.addActionListener(e -> chooseAndSend());
            fileDownBtn.addActionListener(e -> promptAndGet());

            row3.add(cmdField);
            row3.add(cmdBtn);
            row3.add(fileUpBtn);
            row3.add(fileDownBtn);

            log = new JTextArea(18, 80);
            log.setEditable(false);
            log.setOpaque(true);
            log.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
            log.setBackground(new Color(10, 18, 30));
            log.setForeground(new Color(235, 242, 255));
            log.setCaretColor(new Color(255, 255, 255));

            JTabbedPane tabbed = new JTabbedPane();
            tabbed.setUI(new RetroTabbedPaneUI());
            tabbed.setOpaque(false);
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
            rows.setOpaque(false);
            rows.add(row1);
            rows.add(row2);
            rows.add(row3);
            top.add(rows, BorderLayout.CENTER);

            JPanel topContainer = new JPanel(new BorderLayout(0, 4));
            topContainer.setOpaque(false);
            topContainer.add(titleBar, BorderLayout.NORTH);

            JPanel menuAndControls = new JPanel(new BorderLayout(0, 4));
            menuAndControls.setOpaque(false);
            menuAndControls.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            menuAndControls.add(buildMenu(), BorderLayout.NORTH);
            menuAndControls.add(top, BorderLayout.CENTER);

            topContainer.add(menuAndControls, BorderLayout.CENTER);

            JPanel centerWrapper = new JPanel(new BorderLayout(0, 4));
            centerWrapper.setOpaque(false);
            centerWrapper.setBorder(BorderFactory.createEmptyBorder(0, 6, 6, 6));
            centerWrapper.add(tabbed, BorderLayout.CENTER);

            rootPane.add(topContainer, BorderLayout.NORTH);
            rootPane.add(centerWrapper, BorderLayout.CENTER);

            frame.pack();
            frame.setSize(1440, 780);
            frame.setMinimumSize(new Dimension(1300, 640));
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
            attachWindowResizeListener(frame);
            updateButtons();
            // Açılışta giriş yapılmamışsa panel kilitlenir ve Zorunlu Giriş/Kayıt penceresi açılır
            if (!app.isLoggedIn()) {
                frame.setEnabled(false);
                SwingUtilities.invokeLater(() -> openAccountDialog(true));
            }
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
        machineList.setOpaque(true);
        machineList.setBackground(new Color(10, 18, 30));
        machineList.setCellRenderer(new CellRenderer());
        machineList.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

        // Sağ tık bağlam menüsü: yeniden adlandırma, public/private, kamera, canlı ekran, silme
        machineList.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isRightMouseButton(e) || e.isPopupTrigger()) {
                    int row = machineList.locationToIndex(e.getPoint());
                    if (row >= 0) {
                        machineList.setSelectedIndex(row);
                        PanelMain.Machine m = machineList.getSelectedValue();
                        if (m != null) showMachineContextMenu(e.getComponent(), e.getX(), e.getY(), m);
                    }
                }
            }
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    int row = machineList.locationToIndex(e.getPoint());
                    if (row >= 0) {
                        machineList.setSelectedIndex(row);
                        PanelMain.Machine m = machineList.getSelectedValue();
                        if (m != null) showMachineContextMenu(e.getComponent(), e.getX(), e.getY(), m);
                    }
                }
            }
        });

        JScrollPane listScroll = new JScrollPane(machineList);
        listScroll.setPreferredSize(new Dimension(320, 0));
        listScroll.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                "Makineler (Sağ tık: İsim / Public / Kamera)", 0, 0, null, new Color(180, 215, 255)));
        makeGlassScroll(listScroll);

        // sol: makine listesi
        // sağ: yatay bölünmüş — üst: ana log, alt: interaktif terminal

        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                "Günlük (Log)", 0, 0, null, new Color(180, 215, 255)));
        makeGlassScroll(logScroll);

        // interaktif terminal: çıktı alanı + giriş alanı
        terminalArea = new JTextArea(12, 80);
        terminalArea.setEditable(false);
        terminalArea.setOpaque(true);
        terminalArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        terminalArea.setBackground(new Color(10, 18, 30));
        terminalArea.setForeground(new Color(220, 235, 255));
        terminalArea.setCaretColor(Color.WHITE);
        JScrollPane termScroll = new JScrollPane(terminalArea);
        termScroll.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                "Terminal", 0, 0, null, new Color(180, 215, 255)));
        makeGlassScroll(termScroll);

        JPanel termPanel = new JPanel(new BorderLayout(2, 2));
        termPanel.setOpaque(false);
        termPanel.add(termScroll, BorderLayout.CENTER);

        JPanel termInput = new JPanel(new BorderLayout(4, 0));
        termInput.setOpaque(false);
        JTextField termField = new JTextField();
        termField.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        termField.setToolTipText("Uzak cmd komutu yazıp Enter'a basın");
        styleGlassInput(termField);
        termField.addActionListener(e -> {
            String cmd = termField.getText();
            if (cmd == null || cmd.trim().isEmpty()) return;
            app.sendCmd(cmd.trim());
            termField.setText("");
        });
        JButton termSendBtn = new JButton("Çalıştır");
        styleAero(termSendBtn);
        termSendBtn.addActionListener(e -> termField.getActionListeners()[0].actionPerformed(null));
        termInput.add(termField, BorderLayout.CENTER);
        termInput.add(termSendBtn, BorderLayout.EAST);
        termPanel.add(termInput, BorderLayout.SOUTH);

        JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, logScroll, termPanel);
        rightSplit.setOpaque(false);
        rightSplit.setDividerLocation(300);
        rightSplit.setResizeWeight(0.6);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, rightSplit);
        split.setOpaque(false);
        split.setDividerLocation(320);
        split.setResizeWeight(0.25);
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    private void showMachineContextMenu(Component comp, int x, int y, PanelMain.Machine m) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem renameItem = new JMenuItem("Yeniden Adlandır (İsim Koy)...");
        renameItem.addActionListener(e -> {
            String cur = (m.name != null && !m.name.isEmpty()) ? m.name : m.host;
            String val = JOptionPane.showInputDialog(frame, "Agent için özel isim/etiket girin:", cur);
            if (val != null) {
                app.setAgentName(m.id, val.trim());
            }
        });
        menu.add(renameItem);

        JMenuItem pubItem = new JMenuItem(m.isPublic ? "Özel Yap (Hesaba Bağla)" : "Herkese Açık Yap (Public)");
        pubItem.addActionListener(e -> {
            app.toggleAgentPublic(m.id, !m.isPublic);
        });
        menu.add(pubItem);

        menu.addSeparator();

        JMenuItem camItem = new JMenuItem("Kamerayı Aç");
        camItem.addActionListener(e -> {
            app.setTargetAgent(m.id);
            openCameraWindow();
        });
        menu.add(camItem);

        JMenuItem liveItem = new JMenuItem("Canlı Ekran (F.3)");
        liveItem.addActionListener(e -> {
            app.setTargetAgent(m.id);
            app.openLive();
        });
        menu.add(liveItem);

        menu.addSeparator();

        JMenuItem delItem = new JMenuItem("Kaydı Sil (Unut)");
        delItem.setForeground(new Color(180, 0, 0));
        delItem.addActionListener(e -> {
            int c = JOptionPane.showConfirmDialog(frame, "[" + m.id + "] agent kaydı panelden silinsin mi?", "Agent Kaydı Sil", JOptionPane.YES_NO_OPTION);
            if (c == JOptionPane.YES_OPTION) {
                app.deleteMachine(m.id);
            }
        });
        menu.add(delItem);

        menu.show(comp, x, y);
    }

    /** Panel bağlanınca/agent_list gelince listeyi yeniden çizer (EDT). */
    public void updateMachines(java.util.Collection<PanelMain.Machine> list) {
        SwingUtilities.invokeLater(() -> {
            if (machineModel == null) return;
            PanelMain.Machine currentSel = (machineList != null) ? machineList.getSelectedValue() : null;
            String selId = currentSel != null ? currentSel.id : (app != null && app.hasTargetAgent() ? app.toAgent() : "");

            machineModel.clear();
            java.util.ArrayList<PanelMain.Machine> all = new java.util.ArrayList<>(list);
            all.sort((a, b) -> Boolean.compare(b.online, a.online));
            PanelMain.Machine toSelect = null;
            for (PanelMain.Machine m : all) {
                machineModel.addElement(m);
                if (m.id.equals(selId)) toSelect = m;
            }
            if (toSelect != null && machineList != null) {
                machineList.setSelectedValue(toSelect, false);
            }
            updateButtons();
        });
    }

    /** Makine adı/kayıt değişince listeyi yeniden çizer (EDT). */
    public void refreshMachineList() {
        SwingUtilities.invokeLater(() -> {
            updateMachines(app.getMachines());
            refreshAgents(app.getAgentIds());
        });
    }

    public static String extractTargetId(Object sel) {
        if (sel == null) return "";
        String s = sel.toString().trim();
        if (s.isEmpty()) return "";
        int start = s.lastIndexOf('[');
        int end = s.lastIndexOf(']');
        if (start >= 0 && end > start) {
            return s.substring(start + 1, end).trim();
        }
        return s;
    }

    private static final class CellRenderer extends javax.swing.JPanel
            implements javax.swing.ListCellRenderer<PanelMain.Machine> {
        private final JLabel dot = new JLabel();
        private final JLabel text = new JLabel();
        private boolean isSelected = false;

        CellRenderer() {
            setLayout(new BorderLayout(8, 0));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
            add(dot, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (isSelected) {
                GradientPaint gp = new GradientPaint(0, 0, new Color(0, 120, 220), 0, h, new Color(0, 70, 160));
                g2.setPaint(gp);
                g2.fillRoundRect(2, 2, w - 4, h - 4, 6, 6);
                g2.setColor(new Color(140, 220, 255));
                g2.drawRoundRect(2, 2, w - 5, h - 5, 6, 6);
            } else {
                g2.setColor(new Color(11, 20, 34));
                g2.fillRoundRect(2, 2, w - 4, h - 4, 6, 6);
                g2.setColor(new Color(25, 45, 75));
                g2.drawRoundRect(2, 2, w - 5, h - 5, 6, 6);
            }
            g2.dispose();
            super.paintComponent(g);
        }

        public java.awt.Component getListCellRendererComponent(
                javax.swing.JList<? extends PanelMain.Machine> list,
                PanelMain.Machine m, int index, boolean sel, boolean focus) {
            this.isSelected = sel;
            dot.setText(m.online ? "●" : "○");
            dot.setForeground(m.online ? new java.awt.Color(0, 240, 90) : new java.awt.Color(160, 160, 160));
            String title = (m.name != null && !m.name.isBlank()) ? m.name
                    : (m.host == null || m.host.isBlank() || "?".equals(m.host)) ? m.id : m.host;
            String pubBadge = m.isPublic
                    ? "<span style='background:rgba(0,140,255,0.4);color:#80d0ff;font-size:9px;padding:1px 4px;border-radius:3px;'>HERKESE AÇIK</span>"
                    : "<span style='background:rgba(255,255,255,0.15);color:#ccc;font-size:9px;padding:1px 4px;border-radius:3px;'>ÖZEL</span>";
            String statusBadge = m.online
                    ? "<span style='color:#00ff66;font-size:10px;'>Çevrimiçi</span>"
                    : "<span style='color:#aaa;font-size:10px;'>Çevrimdışı</span>";
            text.setText("<html><b style='color:#ffffff;'>" + escape(title) + "</b> " + pubBadge + " <span style='color:#a0b8d8;font-size:10px;'>[" + escape(m.id)
                    + "]</span><br/><span style='color:#c0d0e8;font-size:10px;'>" + ("—".equals(m.ip) ? "IP yok" : escape(m.ip))
                    + " · " + statusBadge + "</span></html>");
            return this;
        }
        private static String escape(String s) {
            return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }

    /** Sunucu agent listesini güncellediğinde çağrılır (EDT üzerinde çalışır). */
    public void refreshAgents(List<String> ids) {
        SwingUtilities.invokeLater(() -> {
            String keepId = extractTargetId(agentCombo.getSelectedItem());
            if (keepId.isEmpty() && app.hasTargetAgent()) keepId = app.toAgent();

            updatingAgentCombo = true;
            try {
                DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
                model.addElement("");
                String selectedItem = "";
                if (ids != null && !ids.isEmpty()) {
                    for (String id : ids) {
                        PanelMain.Machine m = app.getMachine(id);
                        String label = (m != null && m.name != null && !m.name.isBlank())
                                ? (m.name + " [" + id + "]")
                                : id;
                        model.addElement(label);
                        if (id.equalsIgnoreCase(keepId)) {
                            selectedItem = label;
                        }
                    }
                }
                agentCombo.setModel(model);
                if (!selectedItem.isEmpty()) {
                    agentCombo.setSelectedItem(selectedItem);
                } else if (!keepId.isEmpty()) {
                    for (int i = 0; i < model.getSize(); i++) {
                        if (extractTargetId(model.getElementAt(i)).equalsIgnoreCase(keepId)) {
                            agentCombo.setSelectedIndex(i);
                            break;
                        }
                    }
                }
            } finally {
                updatingAgentCombo = false;
            }

            String curSelected = extractTargetId(agentCombo.getSelectedItem());
            if (!curSelected.isEmpty()) {
                app.setTargetAgent(curSelected);
            } else if (!keepId.isEmpty() && app.hasTargetAgent() && (ids == null || !ids.contains(keepId))) {
                // Agent anlık çevrimdışı olsa bile seçili hedefi silme (kullanıcı müdahale etmedikçe)
            } else {
                app.setTargetAgent("");
            }
            updateButtons();
        });
    }

    private JPanel buildControlPane() {
        JPanel p = new JPanel(new BorderLayout(8, 8));
        p.setOpaque(true);
        p.setBackground(new Color(11, 19, 34));

        JPanel topRow = new JPanel(new FlowLayout(FlowLayout.LEFT));
        topRow.setOpaque(true);
        topRow.setBackground(new Color(11, 19, 34));
        JButton grab = new JButton("Ekranı Al");
        styleAero(grab);
        grab.addActionListener(e -> app.getScreen());
        topRow.add(grab);
        controlButtons.add(grab);

        liveBtn = new JButton("Canlı");
        styleAero(liveBtn);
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
        styleAero(pianoBtn);
        pianoBtn.setToolTipText("32 tuşlu piyano — karşı cihazda senkron ses");
        pianoBtn.addActionListener(e -> app.pianoWindow());
        topRow.add(pianoBtn);
        controlButtons.add(pianoBtn);

        JButton midiBtn = new JButton("MIDI Yükle");
        styleAero(midiBtn);
        midiBtn.setToolTipText("Karşı cihazda çalınacak .mid dosyasını seç");
        midiBtn.addActionListener(e -> chooseAndPlayMidi());
        topRow.add(midiBtn);
        controlButtons.add(midiBtn);

        JPanel mouseBox = new JPanel(new FlowLayout(FlowLayout.LEFT));
        mouseBox.setOpaque(true);
        mouseBox.setBackground(new Color(14, 23, 38));
        mouseBox.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(25, 55, 90)),
                "Fare", 0, 0, null, new Color(180, 215, 255)));
        JLabel tikLbl = new JLabel("Tıklama:");
        tikLbl.setForeground(new Color(215, 225, 240));
        mouseBox.add(tikLbl);
        mouseBox.add(btn("Sol", () -> app.mouseClick("left", false)));
        mouseBox.add(btn("Sağ", () -> app.mouseClick("right", false)));
        mouseBox.add(btn("Orta", () -> app.mouseClick("middle", false)));
        mouseBox.add(btn("Çift(Sol)", () -> app.mouseClick("left", true)));
        mouseBox.add(btn("▲", () -> app.mouseWheel(-3)));
        mouseBox.add(btn("▼", () -> app.mouseWheel(3)));

        JPanel keyBox = new JPanel(new FlowLayout(FlowLayout.LEFT));
        keyBox.setOpaque(true);
        keyBox.setBackground(new Color(14, 23, 38));
        keyBox.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(new Color(25, 55, 90)),
                "Klavye", 0, 0, null, new Color(180, 215, 255)));
        JTextField typeField = new JTextField(16);
        styleGlassInput(typeField);
        JLabel yazLbl = new JLabel("Yaz:");
        yazLbl.setForeground(new Color(215, 225, 240));
        keyBox.add(yazLbl);
        keyBox.add(typeField);
        keyBox.add(btn("Yaz", () -> app.keyType(typeField.getText())));

        JTextField keyField = new JTextField(8);
        styleGlassInput(keyField);
        keyField.setToolTipText("Örn: ENTER, TAB, F5, CTRL, WIN");
        JLabel tusLbl = new JLabel("Tuş:");
        tusLbl.setForeground(new Color(215, 225, 240));
        keyBox.add(tusLbl);
        keyBox.add(keyField);
        keyBox.add(btn("Tuşa Bas", () -> app.keyPress(keyField.getText())));

        JPanel topArea = new JPanel(new BorderLayout());
        topArea.setOpaque(true);
        topArea.setBackground(new Color(11, 19, 34));
        topArea.add(topRow, BorderLayout.NORTH);
        topArea.add(mouseBox, BorderLayout.CENTER);
        topArea.add(keyBox, BorderLayout.SOUTH);

        screenView = new ScreenFrameView();
        screenView.setFocusable(true);
        JScrollPane scroll = new JScrollPane(screenView);
        scroll.setPreferredSize(new Dimension(760, 460));
        scroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        screenView.setPreferredSize(new Dimension(760, 460));
        makeGlassScroll(scroll);

        terminalArea = new JTextArea(18, 80);
        terminalArea.setOpaque(true);
        terminalArea.setBackground(new Color(10, 17, 28));
        terminalArea.setForeground(new Color(230, 242, 255));
        terminalArea.setCaretColor(Color.WHITE);
        terminalArea.setEditable(false);
        terminalArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        JScrollPane termScroll = new JScrollPane(terminalArea);
        makeGlassScroll(termScroll);

        JTabbedPane area = new JTabbedPane();
        area.setUI(new RetroTabbedPaneUI());
        area.setOpaque(true);
        area.setBackground(new Color(11, 19, 34));
        area.addTab("Ekran", scroll);
        area.addTab("Terminal", termScroll);

        p.add(topArea, BorderLayout.NORTH);
        p.add(area, BorderLayout.CENTER);
        return p;
    }

    private JButton btn(String name, Runnable r) {
        JButton b = new JButton(name);
        styleAero(b);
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
        styleMenuBar(bar);

        JMenu dosya = new JMenu("Dosya");
        styleMenu(dosya);
        JMenuItem mGet = new JMenuItem("Dosya Al (karşı agent'tan)");
        styleMenuItem(mGet);
        mGet.addActionListener(e -> promptAndGet());
        JMenuItem mUp = new JMenuItem("Dosya Gönder...");
        styleMenuItem(mUp);
        mUp.addActionListener(e -> chooseAndSend());
        JMenuItem cik = new JMenuItem("Çıkış");
        styleMenuItem(cik);
        cik.addActionListener(e -> {
            if (frame != null) frame.dispose();
        });
        dosya.add(mGet);
        dosya.add(mUp);
        dosya.addSeparator();
        dosya.add(cik);

        JMenu araclar = new JMenu("Araçlar");
        styleMenu(araclar);
        JMenuItem agent = new JMenuItem("Agent Üret (build)...");
        styleMenuItem(agent);
        agent.addActionListener(e -> app.buildAgent());
        JMenuItem panel = new JMenuItem("Panel Üret...");
        styleMenuItem(panel);
        panel.addActionListener(e -> app.buildPanel());
        JMenuItem piyano = new JMenuItem("Piyano");
        styleMenuItem(piyano);
        piyano.addActionListener(e -> app.pianoWindow());
        JMenuItem kamera = new JMenuItem("Kamera");
        styleMenuItem(kamera);
        kamera.addActionListener(e -> app.cameraWindow());
        JMenuItem sunucu = new JMenuItem("Sunucu Yönetimi");
        styleMenuItem(sunucu);
        sunucu.addActionListener(e -> openServerWindow());
        araclar.add(agent);
        araclar.add(panel);
        araclar.add(piyano);
        araclar.add(kamera);
        araclar.add(sunucu);

        JMenu sekmeler = new JMenu("Sekmeler");
        styleMenu(sekmeler);
        sekmeler.add(menuTab("Genel", 0));
        sekmeler.add(menuTab("Kontrol", 1));
        sekmeler.add(menuTab("Dosya Tarayıcı", 2));
        sekmeler.add(menuTab("Editör", 3));
        sekmeler.add(menuTab("Görev Yöneticisi", 4));
        sekmeler.add(menuTab("Aygıt Yöneticisi", 5));
        sekmeler.add(menuTab("Terminal", 6));

        JMenu shopMenu = new JMenu("DB Shop & PfE");
        styleMenu(shopMenu);
        JMenuItem mWallet = new JMenuItem("PfE Cüzdanı, DB Shop & Canlı Grafik...");
        styleMenuItem(mWallet);
        mWallet.addActionListener(e -> openWalletShopDialog());
        shopMenu.add(mWallet);

        JMenu hesap = new JMenu("Hesap");
        styleMenu(hesap);
        JMenuItem mGiris = new JMenuItem("Giriş / Kayıt Ol...");
        styleMenuItem(mGiris);
        mGiris.addActionListener(e -> openAccountDialog());
        JMenuItem mCikis = new JMenuItem("Çıkış Yap");
        styleMenuItem(mCikis);
        mCikis.addActionListener(e -> {
            app.logout();
            append("Hesap oturumu kapatıldı.");
        });
        hesap.add(mGiris);
        hesap.add(mCikis);

        bar.add(dosya);
        bar.add(araclar);
        bar.add(sekmeler);
        bar.add(shopMenu);
        bar.add(hesap);
        return bar;
    }

    private JMenuItem menuTab(String label, int index) {
        JMenuItem mi = new JMenuItem(label);
        styleMenuItem(mi);
        mi.addActionListener(e -> {
            if (tabs != null) tabs.setSelectedIndex(index);
        });
        return mi;
    }

    /** Görev Yöneticisi sekmesi: süreç listesi + arama + otomatik yenile + sonlandır. */
    private JPanel buildTaskPane() {
        procModel = new DefaultTableModel(new String[]{"PID", "İşlem", "Bellek (MB)", "Pencere"}, 0);
        procTable = new JTable(procModel);
        procTable.setOpaque(true);
        procTable.setBackground(new Color(10, 18, 30));
        procTable.setForeground(new Color(230, 242, 255));
        procTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        taskSorter = new TableRowSorter<>(procModel);
        procTable.setRowSorter(taskSorter);
        procTable.getTableHeader().setOpaque(true);
        procTable.getTableHeader().setBackground(new Color(14, 24, 40));
        procTable.getTableHeader().setForeground(new Color(210, 230, 255));
        procTable.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0, 140, 240, 80)));
        procTable.getTableHeader().setReorderingAllowed(false);

        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setOpaque(false);
        JToolBar tb = new JToolBar();
        tb.setOpaque(false);
        tb.setFloatable(false);
        JButton refresh = new JButton("Yenile");
        refresh.setToolTipText("Süreç listesini yeniden al (Get-Process)");
        refresh.addActionListener(e -> app.requestProcs());
        styleAero(refresh);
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
        styleAero(kill);
        tb.add(kill);
        tb.addSeparator();
        taskAuto = new JCheckBox("Otomatik yenile");
        taskAuto.setOpaque(false);
        taskAuto.setForeground(new Color(220, 235, 255));
        taskAuto.setToolTipText("Sekme görünürken süreç listesini ~3 sn'de bir tazele");
        tb.add(taskAuto);
        tb.addSeparator();
        JLabel araLbl = new JLabel("Ara:");
        araLbl.setForeground(new Color(215, 225, 240));
        tb.add(araLbl);
        taskSearch = new JTextField(14);
        styleGlassInput(taskSearch);
        addFilterListener(taskSearch, () -> applyRowFilter(taskSorter, taskSearch));
        tb.add(taskSearch);
        p.add(tb, BorderLayout.NORTH);

        taskCount = new JLabel("  süreç listesi bekleniyor...");
        taskCount.setForeground(new Color(200, 220, 245));
        taskCount.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        p.add(taskCount, BorderLayout.SOUTH);
        JScrollPane procScroll = new JScrollPane(procTable);
        makeGlassScroll(procScroll);
        p.add(procScroll, BorderLayout.CENTER);
        return p;
    }

    /** Aygıt Yöneticisi sekmesi: aygıt listesi + arama + durum + aygıt eylemleri. */
    private JPanel buildDevicePane() {
        devModel = new DefaultTableModel(new String[]{"Cihaz", "Sınıf", "Durum", "InstanceId"}, 0);
        devTable = new JTable(devModel);
        devTable.setOpaque(true);
        devTable.setBackground(new Color(10, 18, 30));
        devTable.setForeground(new Color(230, 242, 255));
        devTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        devSorter = new TableRowSorter<>(devModel);
        devTable.setRowSorter(devSorter);
        devTable.getTableHeader().setOpaque(true);
        devTable.getTableHeader().setBackground(new Color(14, 24, 40));
        devTable.getTableHeader().setForeground(new Color(210, 230, 255));
        devTable.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0, 140, 240, 80)));
        devTable.getTableHeader().setReorderingAllowed(false);
        devTable.setDefaultRenderer(Object.class, new javax.swing.table.DefaultTableCellRenderer() {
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
                if (!sel && c == 2) {
                    String st = String.valueOf(v);
                    if ("OK".equalsIgnoreCase(st)) comp.setForeground(new Color(0, 230, 90));
                    else if ("Error".equalsIgnoreCase(st)) comp.setForeground(new Color(255, 90, 90));
                    else comp.setForeground(new Color(255, 200, 50));
                }
                return comp;
            }
        });

        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setOpaque(false);
        JToolBar tb = new JToolBar();
        tb.setOpaque(false);
        tb.setFloatable(false);
        JButton refresh = new JButton("Yenile");
        refresh.addActionListener(e -> app.requestDevices());
        styleAero(refresh);
        tb.add(refresh);
        tb.addSeparator();
        devEnableBtn = new JButton("Etkinleştir");
        devEnableBtn.setToolTipText("Aygıtı yeniden etkinleştir (yönetici gerekebilir)");
        devEnableBtn.setEnabled(false);
        devEnableBtn.addActionListener(e -> deviceAction("enable"));
        styleAero(devEnableBtn);
        tb.add(devEnableBtn);
        devDisableBtn = new JButton("Devre Dışı");
        devDisableBtn.setToolTipText("Aygıtı devre dışı bırakır (yönetici gerekebilir)");
        devDisableBtn.setEnabled(false);
        devDisableBtn.addActionListener(e -> deviceAction("disable"));
        styleAero(devDisableBtn);
        tb.add(devDisableBtn);
        devRestartBtn = new JButton("Yeniden Başlat");
        devRestartBtn.setToolTipText("Aygıtı devre dışı bırakıp yeniden etkinleştirir");
        devRestartBtn.setEnabled(false);
        devRestartBtn.addActionListener(e -> deviceAction("restart"));
        styleAero(devRestartBtn);
        tb.add(devRestartBtn);
        JButton detail = new JButton("Ayrıntılar");
        detail.addActionListener(e -> showDeviceDetail());
        styleAero(detail);
        tb.add(detail);
        tb.addSeparator();
        devAuto = new JCheckBox("Otomatik yenile");
        devAuto.setOpaque(false);
        devAuto.setForeground(new Color(220, 235, 255));
        tb.add(devAuto);
        tb.addSeparator();
        JLabel araLbl2 = new JLabel("Ara:");
        araLbl2.setForeground(new Color(215, 225, 240));
        tb.add(araLbl2);
        devSearch = new JTextField(14);
        styleGlassInput(devSearch);
        addFilterListener(devSearch, () -> applyRowFilter(devSorter, devSearch));
        tb.add(devSearch);
        p.add(tb, BorderLayout.NORTH);

        devCount = new JLabel(" ");
        devCount.setForeground(new Color(200, 220, 245));
        devCount.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        p.add(devCount, BorderLayout.SOUTH);
        JScrollPane devScroll = new JScrollPane(devTable);
        makeGlassScroll(devScroll);
        p.add(devScroll, BorderLayout.CENTER);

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

    public void lockPanelForLogin() {
        SwingUtilities.invokeLater(() -> {
            if (frame != null) frame.setEnabled(false);
            openAccountDialog(true);
        });
    }

    public void unlockPanelAfterLogin() {
        SwingUtilities.invokeLater(() -> {
            if (frame != null) frame.setEnabled(true);
            updateButtons();
        });
    }

    /** Faz 4/7 — hesap giriş/kayıt penceresi. */
    public void openAccountDialog() {
        openAccountDialog(!app.isLoggedIn());
    }

    public void openAccountDialog(boolean mandatory) {
        SwingUtilities.invokeLater(() -> {
            if (mandatory && frame != null) frame.setEnabled(false);
            JDialog d = new JDialog(frame, mandatory ? "PFHAE Giriş Yap / Kayıt Ol (Zorunlu)" : "PFHAE Hesap — Giriş / Kayıt", true);
            d.setDefaultCloseOperation(mandatory ? JDialog.DO_NOTHING_ON_CLOSE : JDialog.DISPOSE_ON_CLOSE);
            d.addWindowListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowClosing(java.awt.event.WindowEvent e) {
                    if (mandatory && !app.isLoggedIn()) {
                        System.exit(0);
                    } else {
                        d.dispose();
                    }
                }
            });

            d.getContentPane().setBackground(new Color(11, 19, 34));
            d.setLayout(new BorderLayout(8, 8));
            JPanel form = new JPanel(new GridLayout(6, 2, 6, 6));
            form.setOpaque(true);
            form.setBackground(new Color(11, 19, 34));
            form.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

            JTextField srvField = new JTextField(app.getWsUrl());
            JTextField userField = new JTextField(app.getAcctUser());
            JPasswordField passField = new JPasswordField();
            JTextField displayField = new JTextField();

            styleGlassInput(srvField);
            styleGlassInput(userField);
            styleGlassInput(passField);
            styleGlassInput(displayField);

            JLabel l1 = new JLabel("Sunucu (WS/HTTP):"); l1.setForeground(new Color(215, 225, 240));
            JLabel l2 = new JLabel("Kullanıcı adı:"); l2.setForeground(new Color(215, 225, 240));
            JLabel l3 = new JLabel("Şifre:"); l3.setForeground(new Color(215, 225, 240));
            JLabel l4 = new JLabel("Görünen ad (kayıt):"); l4.setForeground(new Color(215, 225, 240));

            form.add(l1); form.add(srvField);
            form.add(l2); form.add(userField);
            form.add(l3); form.add(passField);
            form.add(l4); form.add(displayField);

            JLabel info = new JLabel("Şifre sunucuda PBKDF2 ile güvenle doğrulanır.");
            info.setForeground(new Color(140, 170, 205));
            form.add(info);
            JLabel status = new JLabel(" ");
            status.setForeground(new Color(255, 90, 90));
            form.add(status);
            d.add(form, BorderLayout.CENTER);

            JPanel btns = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 8));
            btns.setOpaque(true);
            btns.setBackground(new Color(11, 19, 34));
            JButton login = new JButton("Giriş Yap");
            JButton register = new JButton("Kayıt Ol");
            JButton close = new JButton(mandatory ? "Çıkış Yap" : "Kapat");
            styleAero(login);
            styleAero(register);
            styleAero(close);
            btns.add(login); btns.add(register); btns.add(close);
            d.add(btns, BorderLayout.SOUTH);

            Runnable doLogin = () -> {
                String srv = srvField.getText().trim();
                String u = userField.getText().trim();
                String p = new String(passField.getPassword());
                if (u.isEmpty() || p.isEmpty()) { status.setText("Kullanıcı adı ve şifre gerekli."); return; }
                if (!srv.isEmpty()) {
                    app.setWsUrl(srv);
                    refreshWsCombo();
                }
                status.setForeground(new Color(0, 160, 255));
                status.setText("Sunucuya bağlanılıyor...");
                login.setEnabled(false);
                register.setEnabled(false);
                new Thread(() -> {
                    String r = app.accountLogin(u, p);
                    SwingUtilities.invokeLater(() -> {
                        login.setEnabled(true);
                        register.setEnabled(true);
                        if ("OK".equals(r)) {
                            d.dispose();
                            if (frame != null) frame.setEnabled(true);
                            app.append("Hesap ile giriş yapıldı: " + app.getAcctDisplay());
                            app.reconnectNow();
                            updateButtons();
                        } else {
                            String err = r.startsWith("ERR:") ? r.substring(4) : r;
                            status.setForeground(new Color(255, 90, 90));
                            status.setText(err);
                            if (err.toLowerCase().contains("ban")) {
                                JOptionPane.showMessageDialog(d, "Erişim Engellendi!\n\n3 kez hatalı giriş denemesi yapıldığı için IP adresiniz ve hesabınız KALICI OLARAK BANLANDI (Full Ban).\nPanel kapatılıyor.", "ERİŞİM ENGELLENDİ — FULL BAN", JOptionPane.ERROR_MESSAGE);
                                System.exit(0);
                            }
                        }
                    });
                }, "pfhae-login").start();
            };

            Runnable doRegister = () -> {
                String srv = srvField.getText().trim();
                String u = userField.getText().trim();
                String p = new String(passField.getPassword());
                String disp = displayField.getText().trim();
                if (u.isEmpty() || p.isEmpty()) { status.setText("Kullanıcı adı ve şifre gerekli."); return; }
                if (!srv.isEmpty()) {
                    app.setWsUrl(srv);
                    refreshWsCombo();
                }
                status.setForeground(new Color(0, 160, 255));
                status.setText("Hesap sunucuya kaydediliyor...");
                login.setEnabled(false);
                register.setEnabled(false);
                new Thread(() -> {
                    String r = app.accountRegister(u, p, disp);
                    SwingUtilities.invokeLater(() -> {
                        login.setEnabled(true);
                        register.setEnabled(true);
                        if ("OK".equals(r)) {
                            status.setForeground(new Color(0, 230, 90));
                            status.setText("Hesap oluşturuldu! Şimdi 'Giriş Yap'a basın.");
                            app.append("Yeni hesap sunucuya kaydedildi: " + u);
                        } else {
                            status.setForeground(new Color(255, 90, 90));
                            status.setText(r.startsWith("ERR:") ? r.substring(4) : r);
                        }
                    });
                }, "pfhae-register").start();
            };

            login.addActionListener(e -> doLogin.run());
            register.addActionListener(e -> doRegister.run());
            close.addActionListener(e -> {
                if (mandatory && !app.isLoggedIn()) {
                    System.exit(0);
                } else {
                    d.dispose();
                }
            });
            passField.addActionListener(e -> doLogin.run());

            d.setSize(520, 260);
            d.setLocationRelativeTo(frame);
            d.setVisible(true);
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

    public void onBalanceUpdated(long newBalance) {
        SwingUtilities.invokeLater(() -> {
            if (walletDialogBalLbl != null) {
                walletDialogBalLbl.setText(String.format("  Bakiye: %d PfE", newBalance));
            }
            if (walletDialogLedgerArea != null) {
                walletDialogLedgerArea.setText(app.ledger().isEmpty() ? "(Henüz işlem kaydı yok — agent bağlandıkça +20 PfE eklenir)" : app.ledger());
            }
            if (walletBtn != null) {
                walletBtn.setText(String.format("PfE (%d) & DB Shop", newBalance));
                walletBtn.setToolTipText(String.format("PfE Cüzdanı (Bakiye: %d PfE), Canlı Piyasa Grafiği ve Dijital Lisans Pazarı", newBalance));
            }
            updateButtons();
        });
    }

    /** Akıllı ve dinamik buton durum kontrolü (Context-Aware Button States & Tooltips):
     *  - Sunucuya bağlı değilken, hedef seçili değilken veya yetki yokken butonlar devre dışı bırakılır.
     *  - Butonların üzerine gelindiğinde neden devre dışı olduğunu veya ne işe yaradığını açıklayan ipucu (tooltip) gösterilir. */
    public void updateButtons() {
        SwingUtilities.invokeLater(() -> {
            boolean on = app.isConnected();
            boolean c = app.hasControl();
            boolean hasAgent = app.hasTargetAgent();
            String targetId = app.toAgent();
            PanelMain.Machine targetMc = null;
            if (!targetId.isEmpty()) {
                for (PanelMain.Machine m : app.getMachines()) {
                    if (targetId.equals(m.id)) { targetMc = m; break; }
                }
            }
            boolean agentOnline = targetMc != null ? targetMc.online : hasAgent;

            if (connectBtn != null) {
                connectBtn.setText(on ? "Bağlantıyı Kes" : "Sunucuya Bağlan");
                connectBtn.setToolTipText(on ? "Aktif WebSocket sunucu bağlantısını güvenle sonlandırır." : "Yapılandırılan sunucu adresine bağlanır.");
            }

            if (approvalBtn != null) {
                approvalBtn.setEnabled(on && !c && hasAgent && agentOnline);
                if (!on) approvalBtn.setToolTipText("Sunucuya bağlı değilsiniz.");
                else if (!hasAgent) approvalBtn.setToolTipText("Lütfen önce listeden hedef bir agent seçin.");
                else if (!agentOnline) approvalBtn.setToolTipText("Seçili agent çevrimdışı — onay istenemez.");
                else if (c) approvalBtn.setToolTipText("Kontrol yetkisi ve E2E şifreleme zaten devrede.");
                else approvalBtn.setToolTipText("Hedef agent'tan uzaktan kontrol onayı ve erişim yetkisi ister.");
            }

            if (cmdBtn != null) {
                cmdBtn.setEnabled(on && c && agentOnline);
                if (!on) cmdBtn.setToolTipText("Sunucuya bağlı değilsiniz.");
                else if (!hasAgent) cmdBtn.setToolTipText("Hedef agent seçilmedi.");
                else if (!c) cmdBtn.setToolTipText("Komut çalıştırmak için önce Onay İste ile yetki almalısınız.");
                else if (!agentOnline) cmdBtn.setToolTipText("Agent çevrimdışı.");
                else cmdBtn.setToolTipText("Hedef bilgisayarda komut satırı çalıştırır (cmd /c).");
            }

            if (fileUpBtn != null) {
                fileUpBtn.setEnabled(on && c && agentOnline);
                if (!on) fileUpBtn.setToolTipText("Sunucuya bağlı değilsiniz.");
                else if (!hasAgent) fileUpBtn.setToolTipText("Hedef agent seçilmedi.");
                else if (!c) fileUpBtn.setToolTipText("Dosya transferi için önce Onay İste ile yetki almalısınız.");
                else if (!agentOnline) fileUpBtn.setToolTipText("Agent çevrimdışı.");
                else fileUpBtn.setToolTipText("Hedef bilgisayara dosya yükler.");
            }

            if (fileDownBtn != null) {
                fileDownBtn.setEnabled(on && c && agentOnline);
                if (!on) fileDownBtn.setToolTipText("Sunucuya bağlı değilsiniz.");
                else if (!hasAgent) fileDownBtn.setToolTipText("Hedef agent seçilmedi.");
                else if (!c) fileDownBtn.setToolTipText("Dosya indirmek için önce Onay İste ile yetki almalısınız.");
                else if (!agentOnline) fileDownBtn.setToolTipText("Agent çevrimdışı.");
                else fileDownBtn.setToolTipText("Hedef bilgisayardan dosya indirir.");
            }

            for (JButton b : controlButtons) {
                b.setEnabled(on && c && agentOnline);
                if (!on) b.setToolTipText("Sunucuya bağlı değilsiniz.");
                else if (!hasAgent) b.setToolTipText("Lütfen hedef bir agent seçin.");
                else if (!c) b.setToolTipText("Bu özellik için Onay İste ile yetki alınmalıdır.");
                else if (!agentOnline) b.setToolTipText("Agent çevrimdışı.");
            }

            if (refreshBtn != null) {
                refreshBtn.setEnabled(on);
                refreshBtn.setToolTipText(on ? "Sunucudan güncel agent listesini anında tazeleyip çeker." : "Sunucuya bağlı değilsiniz.");
            }

            if (serverBtn != null) {
                serverBtn.setEnabled(on);
                serverBtn.setToolTipText(on ? "Sunucu istatistikleri, aktif oturumlar ve röle trafiğini gösterir." : "Sunucuya bağlı değilsiniz.");
            }

            if (killAgentsBtn != null) {
                killAgentsBtn.setEnabled(on);
                killAgentsBtn.setToolTipText(on ? "Ağdaki ve hedef bilgisayardaki agent süreçlerini tarar ve sonlandırır." : "Sunucuya bağlı değilsiniz.");
            }

            if (walletBtn != null) {
                long bal = app.walletBalance();
                walletBtn.setText(String.format("PfE (%d) & DB Shop", bal));
                walletBtn.setToolTipText(String.format("PfE Cüzdanı (Bakiye: %d PfE), Canlı Piyasa Grafiği ve Dijital Lisans Pazarı", bal));
            }

            if (acctBtn != null) {
                String u = app.getAcctUser();
                acctBtn.setText(u.isEmpty() ? "Giriş / Kayıt" : "Hesap: " + u);
                acctBtn.setToolTipText(u.isEmpty() ? "Sunucu hesap girişi veya yeni kayıt ekranını açar." : "Aktif Kullanıcı: " + u);
            }

            if (fsBrowser != null) fsBrowser.setEnabled(on && c && agentOnline);
            if (taskPane != null) taskPane.setEnabled(on && c && agentOnline);
            if (devicePane != null) devicePane.setEnabled(on && c && agentOnline);
            if (terminalTab != null) terminalTab.setEnabled(on && c && agentOnline);
        });
    }

    public void updateServerThrottle(boolean throttled, String load) {
        SwingUtilities.invokeLater(() -> {
            if (liveWindow != null && liveWindow.isDisplayable()) {
                liveWindow.setServerThrottled(throttled, load);
            }
            if (throttled) {
                status.setText("Sunucu yük uyarısı: ZORLANIYORUM (" + load + ") — canlı yayın otomatik kısıldı.");
            }
        });
    }

    public void updateMarketStats(Map<String, String> m) {
        SwingUtilities.invokeLater(() -> {
            if (activeChart != null) activeChart.updateMarketData(m);
        });
    }

    /**
     * Canlı PfE Coin Piyasa Değeri ve Grafik Tablosu bileşeni.
     * Sunucudaki gerçek toplam arz, kullanıcı ve agent hesaplamalarına göre canlı çizilir.
     */
    public static final class PfeCoinChartPanel extends JPanel {
        private final PanelMain app;
        private final java.util.List<Double> prices = new java.util.ArrayList<>();
        private final java.util.List<Double> volumes = new java.util.ArrayList<>();
        private double currentPrice = 82.50;
        private double high24h = 88.40;
        private double low24h = 76.20;
        private double changePct = 5.2;
        private String volumeStr = "14,200 PfE";
        private String totalSupplyStr = "500 PfE";
        private String marketCapStr = "₺41,250.00";
        private String currencySymbol = "₺";
        private String usersStr = "1";
        private String agentsStr = "1";
        private final javax.swing.Timer timer;

        public PfeCoinChartPanel(PanelMain app) {
            this.app = app;
            setBackground(new Color(7, 13, 24));
            setPreferredSize(new Dimension(740, 420));
            setLayout(new BorderLayout());

            // Alt hızlı eylem ve bilgilendirme çubuğu
            JPanel bottomBar = new JPanel(new BorderLayout(8, 4));
            bottomBar.setOpaque(false);
            bottomBar.setBorder(BorderFactory.createEmptyBorder(6, 12, 10, 12));

            JLabel infoLbl = new JLabel("<html><font color='#00E5FF'><b>[Bilgi] PfE Coin Nasıl Kazanılır?</b></font> <font color='#B0C4DE'>Panel açık kaldıkça (uptime), sağdaki madencilikle veya agent lisansı paylaşarak otomatik kazanırsınız.</font></html>");
            infoLbl.setFont(new Font("SansSerif", Font.PLAIN, 11));
            bottomBar.add(infoLbl, BorderLayout.CENTER);

            JPanel actBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
            actBtns.setOpaque(false);
            JButton mineBtn = new JButton("Hızlı Madencilik (+3 PfE)");
            mineBtn.setToolTipText("40 sn soğuma süreli güvenli ağ madenciliği");
            styleAero(mineBtn);
            mineBtn.addActionListener(e -> {
                if (app != null) {
                    boolean ok = app.mineManualPfe(3, "Grafik üzerinden hızlı madencilik");
                    if (ok) {
                        JOptionPane.showMessageDialog(this, "Madencilik Başarılı!\n+3 PfE cüzdanınıza eklendi.", "Madencilik Tamamlandı", JOptionPane.INFORMATION_MESSAGE);
                        app.requestMarketStats();
                    } else {
                        JOptionPane.showMessageDialog(this, "Madencilik Soğuma Süresinde!\nLütfen 40 saniye bekleyin.", "Soğuma Aktif", JOptionPane.WARNING_MESSAGE);
                    }
                }
            });
            JButton refreshBtn = new JButton("Verileri Yenile");
            styleAero(refreshBtn);
            refreshBtn.addActionListener(e -> {
                if (app != null) app.requestMarketStats();
            });
            actBtns.add(mineBtn);
            actBtns.add(refreshBtn);
            bottomBar.add(actBtns, BorderLayout.EAST);

            add(bottomBar, BorderLayout.SOUTH);

            if (app != null) app.requestMarketStats();

            timer = new javax.swing.Timer(2500, e -> {
                if (app != null) app.requestMarketStats();
            });
            timer.start();
        }

        public void stopTimer() {
            if (timer != null && timer.isRunning()) timer.stop();
        }

        public void updateMarketData(Map<String, String> m) {
            if (m == null) return;
            try {
                if (m.containsKey("currencySymbol")) currencySymbol = m.get("currencySymbol");
                if (m.containsKey("price")) currentPrice = Double.parseDouble(m.get("price"));
                if (m.containsKey("change24h")) changePct = Double.parseDouble(m.get("change24h"));
                if (m.containsKey("high24h")) high24h = Double.parseDouble(m.get("high24h"));
                if (m.containsKey("low24h")) low24h = Double.parseDouble(m.get("low24h"));
                if (m.containsKey("volume24h")) volumeStr = m.get("volume24h") + " PfE";
                if (m.containsKey("totalSupply")) totalSupplyStr = m.get("totalSupply") + " PfE";
                if (m.containsKey("totalUsers")) usersStr = m.get("totalUsers");
                if (m.containsKey("totalAgents")) agentsStr = m.get("totalAgents");
                if (m.containsKey("marketCap")) marketCapStr = currencySymbol + m.get("marketCap");

                String hist = m.get("history");
                if (hist != null && !hist.isEmpty()) {
                    prices.clear();
                    volumes.clear();
                    java.util.Random rnd = new java.util.Random();
                    for (String part : hist.split(",")) {
                        if (!part.isBlank()) {
                            try {
                                double p = Double.parseDouble(part.trim());
                                prices.add(p);
                                volumes.add(rnd.nextDouble() * 50000 + 10000);
                            } catch (Exception ignored) {}
                        }
                    }
                } else if (prices.isEmpty() || Math.abs(prices.get(prices.size() - 1) - currentPrice) > 0.05) {
                    prices.add(currentPrice);
                    volumes.add(new java.util.Random().nextDouble() * 50000 + 10000);
                    if (prices.size() > 60) {
                        prices.remove(0);
                        volumes.remove(0);
                    }
                }
                repaint();
            } catch (Exception ignored) {}
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();

            // Koyu degrade arka plan
            GradientPaint bgGp = new GradientPaint(0, 0, new Color(8, 14, 26), 0, h, new Color(4, 7, 14));
            g2.setPaint(bgGp);
            g2.fillRect(0, 0, w, h);

            // 1. Üst Bilgi Başlığı (Fiyat & 24s Değişim)
            g2.setColor(new Color(12, 20, 36, 230));
            g2.fillRoundRect(8, 8, w - 16, 68, 8, 8);
            g2.setColor(new Color(0, 140, 240, 75));
            g2.drawRoundRect(8, 8, w - 16, 68, 8, 8);

            g2.setFont(new Font("SansSerif", Font.BOLD, 17));
            g2.setColor(new Color(255, 195, 0));
            g2.drawString("PFHAE CANLI COIN PİYASASI (PfE / TRY)", 20, 32);

            g2.setFont(new Font("SansSerif", Font.BOLD, 22));
            boolean isUp = changePct >= 0;
            g2.setColor(isUp ? new Color(0, 240, 130) : new Color(255, 75, 75));
            String priceStr = String.format("%s %.2f", currencySymbol, currentPrice);
            g2.drawString(priceStr, w - 240, 34);

            g2.setFont(new Font("SansSerif", Font.BOLD, 13));
            String chgBadge = String.format("%s%.2f%% [%s]", isUp ? "+" : "", changePct, isUp ? "YÜKSELİŞTE" : "DÜŞÜŞTE");
            g2.drawString(chgBadge, w - 240, 52);

            // 2. 6'lı İstatistik Satırı
            g2.setFont(new Font("SansSerif", Font.PLAIN, 11));
            g2.setColor(new Color(185, 210, 240));
            g2.drawString(String.format("24s Yüksek: %s%.2f   |   24s Düşük: %s%.2f   |   24s Hacim: %s",
                    currencySymbol, high24h, currencySymbol, low24h, volumeStr), 20, 52);
            g2.drawString(String.format("Dolaşımdaki Arz: %s   |   Piyasa Değeri: %s   |   Ağ Katılımcıları: %s Kullanıcı / %s Agent",
                    totalSupplyStr, marketCapStr, usersStr, agentsStr), 20, 68);

            int chartTop = 88;
            int chartBottom = h - 50;
            int chartH = Math.max(20, chartBottom - chartTop);
            int chartW = w - 80;

            if (prices.size() < 2) {
                prices.add(currentPrice);
                volumes.add(25000.0);
            }

            double minP = Double.MAX_VALUE;
            double maxP = Double.MIN_VALUE;
            for (double val : prices) {
                if (val < minP) minP = val;
                if (val > maxP) maxP = val;
            }
            if (maxP <= minP) maxP = minP + 1.0;
            double pRange = maxP - minP;

            // Izgara çizgileri ve Fiyat Etiketleri
            g2.setColor(new Color(22, 38, 60));
            for (int i = 0; i <= 4; i++) {
                int gy = chartTop + (chartH * i / 4);
                g2.drawLine(14, gy, chartW + 14, gy);
                double gridPrice = maxP - (pRange * i / 4.0);
                g2.setFont(new Font("Monospaced", Font.PLAIN, 10));
                g2.setColor(new Color(110, 150, 195));
                g2.drawString(String.format("%.2f %s", gridPrice, currencySymbol), chartW + 20, gy + 4);
            }

            // Hacim çubukları
            int n = prices.size();
            double barW = (double) chartW / n;
            for (int i = 0; i < n; i++) {
                double vol = volumes.get(i);
                int vh = (int) ((vol / 100000.0) * (chartH * 0.22));
                int bx = 14 + (int) (i * barW);
                int by = chartBottom - vh;
                boolean green = (i == 0 || prices.get(i) >= prices.get(i - 1));
                g2.setColor(green ? new Color(0, 200, 100, 45) : new Color(240, 60, 60, 45));
                g2.fillRect(bx, by, Math.max(2, (int) barW - 2), vh);
            }

            // Fiyat çizgisi ve degrade neon dolgu
            java.awt.geom.Path2D.Double path = new java.awt.geom.Path2D.Double();
            java.awt.geom.Path2D.Double fillPath = new java.awt.geom.Path2D.Double();

            for (int i = 0; i < n; i++) {
                double px = 14 + i * barW + barW / 2;
                double py = chartTop + chartH - ((prices.get(i) - minP) / pRange) * chartH;
                if (i == 0) {
                    path.moveTo(px, py);
                    fillPath.moveTo(px, chartBottom);
                    fillPath.lineTo(px, py);
                } else {
                    path.lineTo(px, py);
                    fillPath.lineTo(px, py);
                }
            }
            fillPath.lineTo(14 + (n - 1) * barW + barW / 2, chartBottom);
            fillPath.closePath();

            Color gradStart = isUp ? new Color(0, 230, 130, 70) : new Color(245, 75, 75, 70);
            Color gradEnd = new Color(8, 14, 26, 0);
            g2.setPaint(new GradientPaint(0, chartTop, gradStart, 0, chartBottom, gradEnd));
            g2.fill(fillPath);

            // Parlayan neon çizgi
            g2.setColor(isUp ? new Color(0, 240, 140) : new Color(255, 80, 80));
            g2.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(path);

            // Canlı fener noktası (Pulse beacon)
            double lastX = 14 + (n - 1) * barW + barW / 2;
            double lastY = chartTop + chartH - ((prices.get(n - 1) - minP) / pRange) * chartH;
            g2.setColor(new Color(255, 255, 255, 220));
            g2.fillOval((int) lastX - 4, (int) lastY - 4, 8, 8);
            g2.setColor(isUp ? new Color(0, 240, 140, 180) : new Color(255, 80, 80, 180));
            g2.setStroke(new BasicStroke(1.5f));
            g2.drawOval((int) lastX - 7, (int) lastY - 7, 14, 14);

            g2.dispose();
        }
    }

    /** Faz 7 — PfE Cüzdanı, Canlı Grafik ve .DB Shop penceresi. */
    public void openWalletShopDialog() {
        SwingUtilities.invokeLater(() -> {
            JDialog d = new JDialog(frame, "PFHAE — PfE Cüzdanı, Canlı Coin Piyasası & Dijital Lisans Shop", true);
            d.getContentPane().setBackground(new Color(8, 14, 24));
            d.setLayout(new BorderLayout(8, 8));

            JTabbedPane tabs = new JTabbedPane();
            tabs.setUI(new RetroTabbedPaneUI());
            tabs.setOpaque(true);
            tabs.setBackground(new Color(8, 14, 24));

            // ---- Sekme 1: Cüzdan & Defter ----
            JPanel walletTab = new JPanel(new BorderLayout(8, 8));
            walletTab.setOpaque(true);
            walletTab.setBackground(new Color(8, 14, 24));
            walletTab.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

            JPanel topCard = new JPanel(new GridLayout(2, 1, 4, 4));
            topCard.setOpaque(true);
            topCard.setBackground(new Color(11, 20, 34));
            topCard.setBorder(BorderFactory.createTitledBorder(
                    BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                    "Cüzdan Özeti (PfE Coin & Canlı Değer)", 0, 0, null, new Color(180, 215, 255)));
            JLabel balLbl = new JLabel(String.format("  Bakiye: %d PfE", app.walletBalance()), JLabel.LEFT);
            balLbl.setFont(new Font("SansSerif", Font.BOLD, 18));
            balLbl.setForeground(new Color(255, 195, 0));
            topCard.add(balLbl);

            JLabel noteLbl = new JLabel("  Açık kaynak ve ücretsiz PFHAE: Kesintisiz ağ katkısı, lisans işlemleri ve madencilik ile PfE kazanırsınız.");
            noteLbl.setForeground(new Color(170, 195, 225));
            topCard.add(noteLbl);
            walletTab.add(topCard, BorderLayout.NORTH);

            JTextArea ledgerArea = new JTextArea();
            ledgerArea.setEditable(false);
            ledgerArea.setOpaque(true);
            ledgerArea.setBackground(new Color(10, 18, 30));
            ledgerArea.setForeground(new Color(220, 235, 255));
            ledgerArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            ledgerArea.setText(app.ledger().isEmpty() ? "(Henüz işlem kaydı yok — ağ katkısı ve madencilikle PfE eklenir)" : app.ledger());
            JScrollPane ledgerScroll = new JScrollPane(ledgerArea);
            ledgerScroll.setBorder(BorderFactory.createTitledBorder(
                    BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                    "İşlem Defteri (Ledger Kayıtları)", 0, 0, null, new Color(180, 215, 255)));
            makeGlassScroll(ledgerScroll);
            walletTab.add(ledgerScroll, BorderLayout.CENTER);

            JPanel walletBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            walletBtns.setOpaque(false);
            JButton earnBtn = new JButton("PfE Madenciliği (+3 PfE)");
            earnBtn.setToolTipText("Spam korumalı ve 40sn soğuma süreli madencilik");
            styleAero(earnBtn);
            earnBtn.addActionListener(e -> {
                boolean ok = app.mineManualPfe(3, "Manuel madencilik / ağ katkısı");
                balLbl.setText(String.format("  Bakiye: %d PfE", app.walletBalance()));
                ledgerArea.setText(app.ledger());
                if (ok) {
                    JOptionPane.showMessageDialog(d, "Madencilik Başarılı!\n+3 PfE cüzdanınıza eklendi.", "Madencilik Tamamlandı", JOptionPane.INFORMATION_MESSAGE);
                } else {
                    JOptionPane.showMessageDialog(d, "Madencilik Soğuma Süresinde!\nSpam koruması aktif. Lütfen 40 saniye bekleyin.", "Soğuma Süresi Aktif", JOptionPane.WARNING_MESSAGE);
                }
            });
            JButton dbPassBtn = new JButton("DB Parolası Ayarla/Aç");
            styleAero(dbPassBtn);
            dbPassBtn.addActionListener(e -> {
                String pass = JOptionPane.showInputDialog(d, ".DB şifreleme parolasını girin:");
                if (pass != null && !pass.isEmpty()) {
                    if (app.openDb(pass)) {
                        JOptionPane.showMessageDialog(d, "Şifreli .DB başarıyla açıldı!");
                        balLbl.setText(String.format("  Bakiye: %d PfE", app.walletBalance()));
                        ledgerArea.setText(app.ledger());
                    }
                }
            });
            walletBtns.add(earnBtn);
            walletBtns.add(dbPassBtn);
            walletTab.add(walletBtns, BorderLayout.SOUTH);

            tabs.addTab("PfE Cüzdanı", walletTab);

            walletDialogBalLbl = balLbl;
            walletDialogLedgerArea = ledgerArea;

            // ---- Sekme 2: Canlı PfE / TRY Grafik Tablosu ----
            PfeCoinChartPanel chartPanel = new PfeCoinChartPanel(app);
            activeChart = chartPanel;
            d.addWindowListener(new WindowAdapter() {
                public void windowClosed(WindowEvent e) {
                    chartPanel.stopTimer();
                    activeChart = null;
                    walletDialogBalLbl = null;
                    walletDialogLedgerArea = null;
                }
            });
            tabs.addTab("Canlı Coin Piyasası", chartPanel);

            // ---- Sekme 3: Dijital Lisans & .DB Shop ----
            JPanel shopTab = new JPanel(new BorderLayout(8, 8));
            shopTab.setOpaque(true);
            shopTab.setBackground(new Color(8, 14, 24));
            shopTab.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

            String[] colNames = {"Agent ID", "Görünen Ad", "Sahip / Lisansör", "Durum", "Erişim Türü", "İşlem / Ödül"};
            java.util.List<PanelMain.Machine> realMachines = app.getPublicAndAvailableMachines();
            Object[][] data;
            if (realMachines.isEmpty()) {
                data = new Object[][]{
                    {"(Henüz kayıtlı agent yok)", "-", "-", "Çevrimdışı", "Public / P2P", "ÜCRETSİZ (+20 PfE)"}
                };
            } else {
                data = new Object[realMachines.size()][6];
                for (int i = 0; i < realMachines.size(); i++) {
                    PanelMain.Machine mc = realMachines.get(i);
                    data[i][0] = mc.id;
                    data[i][1] = mc.getDisplayName();
                    data[i][2] = mc.owner.isEmpty() ? "(Genel / Sahipsiz)" : mc.owner;
                    data[i][3] = mc.online ? "Çevrimiçi" : "Çevrimdışı";
                    data[i][4] = mc.isPublic ? "Herkese Açık (Public)" : "Özel (Hesap)";
                    data[i][5] = "ÜCRETSİZ (+20 PfE)";
                }
            }

            JTable shopTable = new JTable(data, colNames);
            shopTable.setOpaque(true);
            shopTable.setBackground(new Color(10, 18, 30));
            shopTable.setForeground(new Color(230, 242, 255));
            shopTable.getTableHeader().setOpaque(true);
            shopTable.getTableHeader().setBackground(new Color(14, 24, 40));
            shopTable.getTableHeader().setForeground(new Color(210, 230, 255));
            shopTable.getTableHeader().setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0, 140, 240, 80)));
            shopTable.setRowHeight(24);
            JScrollPane shopScroll = new JScrollPane(shopTable);
            shopScroll.setBorder(BorderFactory.createTitledBorder(
                    BorderFactory.createLineBorder(new Color(0, 140, 240, 80)),
                    "Gerçek Sunucu Agentları & Dijital Lisans Pazarı", 0, 0, null, new Color(180, 215, 255)));
            makeGlassScroll(shopScroll);
            shopTab.add(shopScroll, BorderLayout.CENTER);

            JPanel shopBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
            shopBtns.setOpaque(false);

            JButton connectBtn = new JButton("Dijital Lisansı Al / Bağlan (+20 PfE)");
            styleAero(connectBtn);
            connectBtn.addActionListener(e -> {
                int row = shopTable.getSelectedRow();
                if (row < 0 || realMachines.isEmpty()) { JOptionPane.showMessageDialog(d, "Lütfen listeden bir agent seçin."); return; }
                PanelMain.Machine mc = realMachines.get(row);
                String myAcct = app.getAcctUser();
                if (!mc.isPublic && !mc.owner.isEmpty() && !mc.owner.equalsIgnoreCase(myAcct)) {
                    JOptionPane.showMessageDialog(d, "HATA: Bu agent [" + mc.owner + "] kullanıcısına özeldir ve kilitlidir.\nSahibi size özel bir lisans kodu vermeden devralamazsınız.", "Özel Agent Kilitli", JOptionPane.ERROR_MESSAGE);
                    return;
                }
                app.setTargetAgent(mc.id);
                app.claimDigitalLicense("PFHAE-LIC-" + mc.id);
                balLbl.setText(String.format("  Bakiye: %d PfE", app.walletBalance()));
                ledgerArea.setText(app.ledger());
                JOptionPane.showMessageDialog(d, "Dijital lisans hesabınıza eklendi ve hedef seçildi:\n" + mc.getDisplayName() + "\n+20 PfE cüzdanınıza işlendi!");
            });

            JButton makeLicBtn = new JButton("Dijital Lisans Üret (P2P)");
            styleAero(makeLicBtn);
            makeLicBtn.addActionListener(e -> {
                int row = shopTable.getSelectedRow();
                String targetId = (row >= 0 && !realMachines.isEmpty()) ? realMachines.get(row).id : (app.hasTargetAgent() ? app.toAgent() : "");
                if (targetId.isEmpty()) { JOptionPane.showMessageDialog(d, "Lütfen lisans üretilecek bir agent seçin."); return; }
                if (!app.isConnected()) { JOptionPane.showMessageDialog(d, "Hata: Sunucuya bağlı değilsiniz."); return; }
                String licCode = "PFHAE-LIC-" + targetId.toUpperCase().replaceAll("[^A-Z0-9]", "") + "-" + (app.getAcctUser().isEmpty() ? "USER" : app.getAcctUser().toUpperCase()) + "-" + Long.toHexString(System.currentTimeMillis() % 0xFFFFFF).toUpperCase();
                app.createDigitalLicense(targetId, "TAM_YETKI");
                java.awt.datatransfer.StringSelection ss = new java.awt.datatransfer.StringSelection(licCode);
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(ss, ss);
                balLbl.setText(String.format("  Bakiye: %d PfE", app.walletBalance()));
                ledgerArea.setText(app.ledger());
                JOptionPane.showMessageDialog(d, "Dijital Lisans Anahtarı üretildi ve panoya kopyalandı:\n" + licCode + "\n\nBu lisansı diğer panellere veya arkadaşlarınıza vererek erişim hakkı tanıyabilirsiniz.");
            });

            JButton redeemLicBtn = new JButton("Lisans Kodu Gir (Redeem)");
            styleAero(redeemLicBtn);
            redeemLicBtn.addActionListener(e -> {
                String input = JOptionPane.showInputDialog(d, "Etkinleştirilecek Dijital Lisans Kodunu (PFHAE-LIC-...) girin:");
                if (input != null && !input.trim().isEmpty()) {
                    app.claimDigitalLicense(input.trim());
                    JOptionPane.showMessageDialog(d, "Lisans doğrulama isteği sunucuya gönderildi.");
                }
            });

            JButton togglePubBtn = new JButton("Public / Private Değiştir");
            styleAero(togglePubBtn);
            togglePubBtn.addActionListener(e -> {
                int row = shopTable.getSelectedRow();
                if (row < 0 || realMachines.isEmpty()) { JOptionPane.showMessageDialog(d, "Lütfen bir agent seçin."); return; }
                if (!app.isConnected()) {
                    JOptionPane.showMessageDialog(d, "Hata: Sunucuya bağlı değilsiniz!\nAgent görünürlüğünü değiştirmek için sunucu bağlantısı gereklidir.", "Sunucu Bağlantısı Yok", JOptionPane.ERROR_MESSAGE);
                    return;
                }
                PanelMain.Machine mc = realMachines.get(row);
                boolean newPub = !mc.isPublic;
                app.toggleAgentPublic(mc.id, newPub);
                JOptionPane.showMessageDialog(d, "Sunucuya görünürlük güncelleme isteği gönderildi.\n[" + mc.id + "] -> " + (newPub ? "Herkese Açık (Public)" : "Özel"));
            });

            JButton exportBtn = new JButton(".DB Paketi Dışa Aktar");
            styleAero(exportBtn);
            exportBtn.addActionListener(e -> {
                int row = shopTable.getSelectedRow();
                String targetId = (row >= 0 && !realMachines.isEmpty()) ? realMachines.get(row).id : (app.hasTargetAgent() ? app.toAgent() : "");
                String transferPass = JOptionPane.showInputDialog(d, "Paket transfer şifresi belirleyin:");
                if (transferPass != null && !transferPass.isEmpty()) {
                    String bundle = app.exportAgentConfig(transferPass, targetId);
                    if (bundle != null) {
                        java.awt.datatransfer.StringSelection ss = new java.awt.datatransfer.StringSelection(bundle);
                        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(ss, ss);
                        JOptionPane.showMessageDialog(d, "Şifreli aktarım paketi panoya kopyalandı!\nSunucuda hiçbir dosya kalmadan diğer panele yapıştırabilirsiniz.");
                        balLbl.setText(String.format("  Bakiye: %d PfE", app.walletBalance()));
                        ledgerArea.setText(app.ledger());
                    } else {
                        JOptionPane.showMessageDialog(d, "Dışa aktarma için önce .DB parolası açılmalı.");
                    }
                }
            });

            JButton importBtn = new JButton(".DB Paketi İçe Aktar");
            styleAero(importBtn);
            importBtn.addActionListener(e -> {
                String transferPass = JOptionPane.showInputDialog(d, "Paket transfer şifresini girin:");
                if (transferPass != null && !transferPass.isEmpty()) {
                    String bundle = JOptionPane.showInputDialog(d, "Şifreli .DB paket metnini yapıştırın:");
                    if (bundle != null && !bundle.isEmpty()) {
                        boolean ok = app.importAgentConfig(transferPass, bundle.trim());
                        if (ok) {
                            JOptionPane.showMessageDialog(d, "Paket başarıyla içe aktarıldı ve +20 PfE kazanıldı!");
                            balLbl.setText(String.format("  Bakiye: %d PfE", app.walletBalance()));
                            ledgerArea.setText(app.ledger());
                        } else {
                            JOptionPane.showMessageDialog(d, "Paket çözülemedi (şifre hatalı veya paket bozuk).");
                        }
                    }
                }
            });

            shopBtns.add(connectBtn);
            shopBtns.add(makeLicBtn);
            shopBtns.add(redeemLicBtn);
            shopBtns.add(togglePubBtn);
            shopBtns.add(exportBtn);
            shopBtns.add(importBtn);
            shopTab.add(shopBtns, BorderLayout.SOUTH);

            tabs.addTab("🛒 Dijital Lisans & .DB Shop", shopTab);

            d.add(tabs, BorderLayout.CENTER);

            JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT));
            bottom.setOpaque(false);
            JButton closeBtn = new JButton("Kapat");
            styleAero(closeBtn);
            closeBtn.addActionListener(e -> d.dispose());
            bottom.add(closeBtn);
            d.add(bottom, BorderLayout.SOUTH);

            d.setSize(840, 530);
            d.setLocationRelativeTo(frame);
            d.setVisible(true);
        });
    }
}
