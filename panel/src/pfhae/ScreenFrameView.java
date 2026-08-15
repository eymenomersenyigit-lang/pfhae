package pfhae;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;

/**
 * Tek bir ekran karesini orantılı büyütüp ortalanmış gösteren, boş/headless
 * durumunu üzerine bindiren görünüm. Hem Kontrol sekmesindeki "Ekran" sekmesi
 * hem canlı pencere tarafından kullanılabilir (kare verisi gelince güncellenir).
 */
public final class ScreenFrameView extends JComponent {

    private BufferedImage img;
    private int sw = 1, sh = 1;
    private boolean blank = false;
    private boolean headless = false;
    private int cursorX = -1, cursorY = -1;

    /** Yeni kare besler (agent'tan gelen çözülmüş görüntü). */
    public void update(BufferedImage frame, int frameW, int frameH, boolean blank, boolean headless) {
        this.img = frame;
        this.sw = frameW;
        this.sh = frameH;
        this.blank = blank;
        this.headless = headless;
        revalidate();
        repaint();
    }

    /** Karşı cihazdaki imlecin ekran koordinatını çizer (negatif = gizle). */
    public void setCursor(int x, int y) {
        this.cursorX = x;
        this.cursorY = y;
        repaint();
    }

    public void clear() {
        this.img = null;
        repaint();
    }

    public boolean hasImage() {
        return img != null;
    }

    public int screenWidth() {
        return sw;
    }

    public int screenHeight() {
        return sh;
    }

    @Override
    public Dimension getPreferredSize() {
        // Kare görüntüsü yokken de kaybolmasın; viewport'u doldurssun.
        if (img != null) return new Dimension(img.getWidth(), img.getHeight());
        Dimension c = getParent() == null ? null : getParent().getSize();
        int base = c != null && c.width > 0 ? c.width : 760;
        return new Dimension(base, base * 3 / 4);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        int W = getWidth(), H = getHeight();
        g.setColor(Color.DARK_GRAY);
        g.fillRect(0, 0, W, H);
        if (img == null) {
            g.setColor(Color.LIGHT_GRAY);
            g.setFont(new Font("SansSerif", Font.PLAIN, 14));
            String t = "Ekran yok — 'Ekranı Al' veya Canlı yayın başlatın.";
            FontMetrics fm = g.getFontMetrics();
            g.drawString(t, (W - fm.stringWidth(t)) / 2, H / 2);
            return;
        }
        double s = Math.min((double) W / img.getWidth(), (double) H / img.getHeight());
        int dw = (int) (img.getWidth() * s);
        int dh = (int) (img.getHeight() * s);
        int x = (W - dw) / 2, y = (H - dh) / 2;
        g.drawImage(img, x, y, dw, dh, this);
        if (blank) {
            g.setColor(new Color(0, 0, 0, 160));
            g.fillRect(x, y, dw, dh);
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 16));
            String t1 = "BOŞ EKRAN (içerik yok)";
            String t2 = headless
                    ? "agent headless oturumda — etkileşimli masaüstü yok"
                    : "agent masaüstü içeriği yakalayamıyor";
            String t3 = headless
                    ? "Agent'ı kullanıcının oturumunda / yüksek GPU'lı oturumda başlatın"
                    : "Agent'ın oturumunu açın: masaüstünde çalıştır, kilitliyse kilidi aç, RDP bağlıyken yakala";
            FontMetrics fm = g.getFontMetrics();
            g.drawString(t1, (W - fm.stringWidth(t1)) / 2, H / 2 - 6);
            FontMetrics fm2 = g.getFontMetrics(new Font("SansSerif", Font.PLAIN, 12));
            g.setFont(new Font("SansSerif", Font.PLAIN, 12));
            g.drawString(t2, (W - fm2.stringWidth(t2)) / 2, H / 2 + 16);
            g.drawString(t3, (W - fm2.stringWidth(t3)) / 2, H / 2 + 32);
        }
        if (cursorX >= 0 && cursorY >= 0) {
            int dwc = dw, dhc = dh, xc = x, yc = y;
            paintCursor(g, xc + (int) ((long) cursorX * dwc / sw),
                    yc + (int) ((long) cursorY * dhc / sh));
        }
    }

    /** Standart ok biçimli imleç işareti (karşı cihazın faresini gösterir). */
    private void paintCursor(Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.translate(x, y);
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

    /** Görüntü alanı üzerindeki panel koordinatını ekran koordinatına çevirir. */
    public int mapX(int px) {
        if (img == null) return 0;
        double s = Math.min((double) getWidth() / img.getWidth(), (double) getHeight() / img.getHeight());
        int dw = (int) (img.getWidth() * s);
        int x = (getWidth() - dw) / 2;
        if (dw <= 0) return 0;
        return (int) ((long) (px - x) * sw / dw);
    }

    public int mapY(int py) {
        if (img == null) return 0;
        double s = Math.min((double) getWidth() / img.getWidth(), (double) getHeight() / img.getHeight());
        int dh = (int) (img.getHeight() * s);
        int y = (getHeight() - dh) / 2;
        if (dh <= 0) return 0;
        return (int) ((long) (py - y) * sh / dh);
    }
}