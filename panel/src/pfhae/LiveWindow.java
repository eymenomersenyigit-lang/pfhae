package pfhae;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

/**
 * Canlı yayın penceresi (VirtualBox tarzı, ayrı pencere).
 * Sadece live modda açılır: görüntüye tıklanınca/sürüklenince fare, klavyeyle
 * tuşlar karşı agent'a senkron gönderilir.
 */
public final class LiveWindow extends JFrame {

private final PanelMain app;
    private final LiveView view = new LiveView();
    private final JComboBox<String> monitorBox = new JComboBox<>();
    private final JToggleButton audioBtn = new JToggleButton("Ses: Kapalı");
    private final JComboBox<String> audioSrc = new JComboBox<>(new String[]{"Mikrofon", "Hoparlör"});
    private volatile String audioSource = "mic";
    private final JToggleButton fitBtn = new JToggleButton("Sığdır: Açık", true);
    private final JToggleButton fullBtn = new JToggleButton("Tam Ekran");
    private final JComboBox<String> fpsBox = new JComboBox<>(new String[]{"15", "24", "30", "60"});
    private final JComboBox<String> qualBox = new JComboBox<>(new String[]{"Çok Düşük", "Düşük", "Orta", "Yüksek"});
    private final JLabel status = new JLabel("  yayın hazır");
    private volatile int screenW = 1, screenH = 1;
    private volatile long lastFrameTs = 0;
    private long hoverMs;
    private long hoverX = Long.MIN_VALUE, hoverY = Long.MIN_VALUE;

    public LiveWindow(PanelMain app, String target) {
        super("PFHAE Canlı — hedef: " + target + "  (fare/klavye senkron)");
        this.app = app;
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {
                app.stopLive();
            }
        });
        getContentPane().setBackground(new Color(11, 19, 34));
        setLayout(new BorderLayout());

        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        bar.setOpaque(true);
        bar.setBackground(new Color(14, 23, 38));

        JLabel monLbl = new JLabel(" Monitör: ");
        monLbl.setForeground(new Color(215, 225, 240));
        bar.add(monLbl);
        monitorBox.setMaximumSize(new Dimension(240, 28));
        PanelUI.styleGlassInput(monitorBox);
        monitorBox.addActionListener(e -> {
            Object sel = monitorBox.getSelectedItem();
            if (sel != null && !sel.toString().isEmpty()) {
                app.setMonitor(sel.toString().split("\\|", 2)[0].trim());
            }
        });
        bar.add(monitorBox);
        bar.addSeparator();

        PanelUI.styleAero(audioBtn);
        audioBtn.addActionListener(e -> {
            if (audioBtn.isSelected()) {
                audioSource = "Hoparlör".equals(audioSrc.getSelectedItem()) ? "speaker" : "mic";
            }
            app.audioToggle(audioBtn.isSelected(), audioSource);
        });
        bar.add(audioBtn);
        audioSrc.setMaximumSize(new Dimension(110, 26));
        PanelUI.styleGlassInput(audioSrc);
        bar.add(audioSrc);
        bar.addSeparator();

        PanelUI.styleAero(fitBtn);
        fitBtn.addActionListener(e -> { view.setFitScale(fitBtn.isSelected()); });
        bar.add(fitBtn);
        PanelUI.styleAero(fullBtn);
        fullBtn.addActionListener(e -> toggleFullscreen());
        bar.add(fullBtn);
        bar.addSeparator();

        JLabel fpsLbl = new JLabel(" fps:");
        fpsLbl.setForeground(new Color(215, 225, 240));
        bar.add(fpsLbl);
        PanelUI.styleGlassInput(fpsBox);
        fpsBox.addActionListener(e -> applyAdjust());
        bar.add(fpsBox);

        JLabel qualLbl = new JLabel(" kalite:");
        qualLbl.setForeground(new Color(215, 225, 240));
        bar.add(qualLbl);
        PanelUI.styleGlassInput(qualBox);
        qualBox.addActionListener(e -> applyAdjust());
        bar.add(qualBox);
        add(bar, BorderLayout.NORTH);

        view.setBackground(new Color(6, 10, 18));
        add(view, BorderLayout.CENTER);
        status.setOpaque(true);
        status.setBackground(new Color(11, 19, 34));
        status.setForeground(new Color(180, 210, 245));
        status.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
        add(status, BorderLayout.SOUTH);
        setSize(980, 620);
        setLocationRelativeTo(null);
        app.requestMonitors();

        view.setFocusable(true);
        view.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                view.requestFocusInWindow();
                int mx = mapX(e.getX());
                int my = mapY(e.getY());
                app.mouseMove(mx, my);
                String btn = SwingUtilities.isRightMouseButton(e) ? "right"
                        : SwingUtilities.isMiddleMouseButton(e) ? "middle" : "left";
                app.mousePress(btn);   // basılı tut (sürükleme için)
            }
            public void mouseReleased(MouseEvent e) {
                int mx = mapX(e.getX());
                int my = mapY(e.getY());
                app.mouseMove(mx, my);
                String btn = SwingUtilities.isRightMouseButton(e) ? "right"
                        : SwingUtilities.isMiddleMouseButton(e) ? "middle" : "left";
                app.mouseRelease(btn); // bırak
            }
        });
        view.addMouseMotionListener(new MouseAdapter() {
            public void mouseDragged(MouseEvent e) {
                // sürüklerken karşı cihazda fareyi birebir taşı
                int mx = mapX(e.getX());
                int my = mapY(e.getY());
                app.mouseMove(mx, my);
            }

            // gezinirken de karşı cihazın faresini senkronla (akıcı)
            public void mouseMoved(MouseEvent e) {
                long x = mapX(e.getX());
                long y = mapY(e.getY());
                long now = System.currentTimeMillis();
                if (now - hoverMs >= 30 && (x != hoverX || y != hoverY)) {
                    hoverMs = now;
                    hoverX = x;
                    hoverY = y;
                    app.mouseMove((int) x, (int) y);
                }
            }
        });
        view.addMouseWheelListener(e -> app.mouseWheel(e.getWheelRotation() * 3));

        view.addKeyListener(new KeyAdapter() {
            public void keyTyped(KeyEvent e) {
                char c = e.getKeyChar();
                // Gerçek yazılabilir karakterler (Türkçe ç, ğ, ı, ö, ş, ü ve tüm Unicode karakterler)
                if (c != KeyEvent.CHAR_UNDEFINED && !e.isControlDown() && !e.isAltDown()
                        && c != '\n' && c != '\t' && c != '\b' && c != '\r') {
                    app.keyType(String.valueOf(c));
                }
            }

            public void keyPressed(KeyEvent e) {
                String name = KEY_NAMES.get(e.getKeyCode());
                if (name != null) app.keyPress(name);
            }
        });
    }

    private int mapX(int mx) {
        Rectangle r = view.imageRect();
        if (r == null || r.width <= 0) return 0;
        return (int) ((long) (mx - r.x) * screenW / r.width);
    }

    private int mapY(int my) {
        Rectangle r = view.imageRect();
        if (r == null || r.height <= 0) return 0;
        return (int) ((long) (my - r.y) * screenH / r.height);
    }

    private volatile boolean serverThrottled = false;
    private volatile String serverLoadInfo = "";

    public void setServerThrottled(boolean throttled, String loadInfo) {
        this.serverThrottled = throttled;
        this.serverLoadInfo = loadInfo == null ? "" : loadInfo;
        SwingUtilities.invokeLater(() -> {
            if (throttled) {
                status.setForeground(new Color(220, 80, 0));
            } else {
                status.setForeground(Color.DARK_GRAY);
            }
        });
    }

    public void showFrame(BufferedImage img, int sw, int sh, boolean blank, boolean headless, int mx, int my) {
        screenW = sw;
        screenH = sh;
        view.setFrame(img, blank, headless, mx, my);
        long now = System.currentTimeMillis();
        long dt = lastFrameTs == 0 ? 0 : now - lastFrameTs;
        lastFrameTs = now;
        String throttleStr = serverThrottled ? "  ·  [Sunucu: ZORLANIYORUM (" + serverLoadInfo + ") — Kısma Aktif]" : "";
        status.setText(String.format("  %dx%d  ·  kare süresi %d ms%s%s",
                sw, sh, dt, blank ? "  [BOŞ]" : "", throttleStr));
    }

    /** Agent'ın monitör listesini toolbar'a doldurur ("0|Ekran 1 — 1920x1080"). */
    public void setMonitors(java.util.List<String> names, String current) {
        SwingUtilities.invokeLater(() -> {
            monitorBox.removeAllItems();
            for (String n : names) monitorBox.addItem(n);
            if (monitorBox.getItemCount() == 0) monitorBox.addItem("0|Birincil ekran");
            if (current != null && !current.isEmpty()) {
                for (int i = 0; i < monitorBox.getItemCount(); i++) {
                    if (monitorBox.getItemAt(i).startsWith(current + "|")) {
                        monitorBox.setSelectedIndex(i);
                        break;
                    }
                }
            }
        });
    }

    public void setMonitorSelected(String current) {
        SwingUtilities.invokeLater(() -> {
            for (int i = 0; i < monitorBox.getItemCount(); i++) {
                if (monitorBox.getItemAt(i).startsWith(current + "|")) {
                    monitorBox.setSelectedIndex(i);
                    return;
                }
            }
        });
    }

    public void setAudioState(boolean on) {
        SwingUtilities.invokeLater(() -> {
            audioBtn.setSelected(on);
            audioBtn.setText(on ? "Ses: Açık" : "Ses: Kapalı");
        });
    }

    private boolean fullscreen = false;
    private Rectangle savedBounds;

    /** fps/kalite seçimini agent'a canlı iletir. */
    private void applyAdjust() {
        Object f = fpsBox.getSelectedItem();
        Object q = qualBox.getSelectedItem();
        int fps = f instanceof String ? Integer.parseInt(((String) f).trim()) : 24;
        float quality = "Çok Düşük".equals(q) ? 0.1f : "Düşük".equals(q) ? 0.35f : "Yüksek".equals(q) ? 0.85f : 0.6f;
        app.adjustLive(fps, 1920, quality);
    }

    /** Pencereyi tam ekran / pencere modunda aç/kapat. */
    public void toggleFullscreen() {
        SwingUtilities.invokeLater(() -> {
            fullscreen = !fullscreen;
            boolean vis = isVisible();
            setVisible(false);
            setUndecorated(fullscreen);
            if (fullscreen) {
                savedBounds = getBounds();
                setExtendedState(JFrame.MAXIMIZED_BOTH);
            } else {
                setExtendedState(JFrame.NORMAL);
                if (savedBounds != null) setBounds(savedBounds);
            }
            setVisible(vis || !vis);
            toFront();
            fullBtn.setSelected(fullscreen);
            view.requestFocusInWindow();
        });
    }

    private static final Map<Integer, String> KEY_NAMES = new HashMap<>();

    static {
        KEY_NAMES.put(KeyEvent.VK_ENTER, "ENTER");
        KEY_NAMES.put(KeyEvent.VK_TAB, "TAB");
        KEY_NAMES.put(KeyEvent.VK_SPACE, "SPACE");
        KEY_NAMES.put(KeyEvent.VK_BACK_SPACE, "BACKSPACE");
        KEY_NAMES.put(KeyEvent.VK_DELETE, "DELETE");
        KEY_NAMES.put(KeyEvent.VK_ESCAPE, "ESCAPE");
        KEY_NAMES.put(KeyEvent.VK_UP, "UP");
        KEY_NAMES.put(KeyEvent.VK_DOWN, "DOWN");
        KEY_NAMES.put(KeyEvent.VK_LEFT, "LEFT");
        KEY_NAMES.put(KeyEvent.VK_RIGHT, "RIGHT");
        KEY_NAMES.put(KeyEvent.VK_HOME, "HOME");
        KEY_NAMES.put(KeyEvent.VK_END, "END");
        KEY_NAMES.put(KeyEvent.VK_PAGE_UP, "PAGE_UP");
        KEY_NAMES.put(KeyEvent.VK_PAGE_DOWN, "PAGE_DOWN");
        KEY_NAMES.put(KeyEvent.VK_F1, "F1");
        KEY_NAMES.put(KeyEvent.VK_F2, "F2");
        KEY_NAMES.put(KeyEvent.VK_F3, "F3");
        KEY_NAMES.put(KeyEvent.VK_F4, "F4");
        KEY_NAMES.put(KeyEvent.VK_F5, "F5");
        KEY_NAMES.put(KeyEvent.VK_F6, "F6");
        KEY_NAMES.put(KeyEvent.VK_F7, "F7");
        KEY_NAMES.put(KeyEvent.VK_F8, "F8");
        KEY_NAMES.put(KeyEvent.VK_F9, "F9");
        KEY_NAMES.put(KeyEvent.VK_F10, "F10");
        KEY_NAMES.put(KeyEvent.VK_F11, "F11");
        KEY_NAMES.put(KeyEvent.VK_F12, "F12");
        KEY_NAMES.put(KeyEvent.VK_SHIFT, "SHIFT");
        KEY_NAMES.put(KeyEvent.VK_CONTROL, "CTRL");
        KEY_NAMES.put(KeyEvent.VK_ALT, "ALT");
        KEY_NAMES.put(KeyEvent.VK_WINDOWS, "WIN");
    }

    /** Son kareyi orantılı büyütüp ortalanmış çizen görünüm. */
    private static final class LiveView extends JComponent {
        private BufferedImage img;
        private int imgW = 1, imgH = 1;
        private boolean blank = false;
        private boolean headless = false;
        private boolean fitScale = true;
        private int cursorX = -1, cursorY = -1;

        void setFitScale(boolean fit) {
            this.fitScale = fit;
            repaint();
        }

        /** 1:1'de 0,0 köşesinden; sığdırmada ortalanmış olarak ölçülmüş çizim dikdörtgeni. */
        private Rectangle computeRect() {
            if (img == null) return new Rectangle(0, 0, getWidth(), getHeight());
            if (fitScale) {
                double s = Math.min((double) getWidth() / imgW, (double) getHeight() / imgH);
                int dw = (int) (imgW * s);
                int dh = (int) (imgH * s);
                if (dw < 1) dw = 1;
                if (dh < 1) dh = 1;
                return new Rectangle((getWidth() - dw) / 2, (getHeight() - dh) / 2, dw, dh);
            }
            return new Rectangle(0, 0, imgW, imgH);
        }

        void setFrame(BufferedImage image, boolean blank, boolean headless, int mx, int my) {
            this.img = image;
            this.blank = blank;
            this.headless = headless;
            this.cursorX = mx;
            this.cursorY = my;
            if (image != null) {
                imgW = image.getWidth();
                imgH = image.getHeight();
            }
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, getWidth(), getHeight());
            if (img == null) return;
            Rectangle r = computeRect();
            g.drawImage(img, r.x, r.y, r.width, r.height, this);
            if (blank) {
                g.setColor(new Color(0, 0, 0, 160));
                g.fillRect(r.x, r.y, r.width, r.height);
                g.setColor(Color.WHITE);
                g.setFont(new Font("SansSerif", Font.BOLD, 16));
                String t1 = "BOŞ EKRAN (içerik yok)";
                String t2 = headless
                        ? "agent headless oturumda — etkileşimli masaüstü yok"
                        : "agent masaüstü içeriği yakalayamıyor";
                FontMetrics fm = g.getFontMetrics();
                int cx = getWidth() / 2;
                int cy = getHeight() / 2;
                g.drawString(t1, cx - fm.stringWidth(t1) / 2, cy - 6);
                g.setFont(new Font("SansSerif", Font.PLAIN, 12));
                g.drawString(t2, cx - fm.stringWidth(t2) / 2, cy + 18);
            }
            if (cursorX >= 0 && cursorY >= 0) {
                int pxc = r.x + (int) ((long) cursorX * r.width / imgW);
                int pyc = r.y + (int) ((long) cursorY * r.height / imgH);
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(pxc, pyc);
                int[] xs = {0, 0, 9, 14, 7, 8, 4};
                int[] ys = {0, 18, 13, 9, 5, 11, 3};
                int[] ox = {0, 0, 9, 14, 7, 8, 4};
                int[] oy = {1, 19, 14, 10, 6, 12, 4};
                g2.setColor(new Color(0, 0, 0, 150));
                g2.fillPolygon(new Polygon(ox, oy, 7));
                g2.setColor(Color.WHITE);
                g2.fillPolygon(new Polygon(xs, ys, 7));
                g2.setColor(Color.BLACK);
                g2.drawPolygon(new Polygon(xs, ys, 7));
                g2.setColor(Color.RED);
                g2.fillOval(-2, -2, 5, 5);
                g2.dispose();
            }
        }

        /** Çizilen görüntü dikdörtgeni (koordinat eşleme için). */
        Rectangle imageRect() {
            if (img == null) return null;
            return computeRect();
        }
    }
}
