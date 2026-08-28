package pfhae;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Fare/klavye simülasyonu + ekran görüntüsü (Faz 3).
 * Yalnızca onay (control) sonrası çağrılır (AgentMain tarafından denetlenir).
 */
public final class InputController {

    /** Ekran görüntüsünde en büyük genişlik sınırı. */
    private static final int MAX_WIDTH = 1280;

    private final AgentLog ui;
    private Robot robot;
    private int monX = 0, monY = 0; // seçili monitörün ekran koordinat orijini
    private long lastGdiTry = Long.MIN_VALUE;

    public InputController(AgentLog ui) {
        this.ui = ui;
    }

    /** Ekran yakalama sonucu; blank=true ise kare içerikten yoksun (tek renk/boş). */
    public static final class Shot {
        public final String b64;
        public final boolean blank;
        public Shot(String b64, boolean blank) { this.b64 = b64; this.blank = blank; }
    }

    private Robot robot() throws Exception {
        if (robot == null) robot = new Robot();
        return robot;
    }

    // ---------- fare ----------

    public void move(int x, int y) throws Exception {
        robot().mouseMove(x + monX, y + monY);
    }

    public void click(String button, boolean dbl) throws Exception {
        int btn;
        switch (button == null ? "left" : button) {
            case "right" -> btn = InputEvent.BUTTON3_DOWN_MASK;
            case "middle" -> btn = InputEvent.BUTTON2_DOWN_MASK;
            default -> btn = InputEvent.BUTTON1_DOWN_MASK;
        }
        Robot r = robot();
        int times = dbl ? 2 : 1;
        if (dbl) {
            r.setAutoDelay(60);
            r.mousePress(btn);
            r.mouseRelease(btn);
            r.mousePress(btn);
            r.mouseRelease(btn);
        } else {
            r.setAutoDelay(20);
            r.mousePress(btn);
            r.mouseRelease(btn);
        }
    }

    /** Sürükleme/uzun basma için: butonu basılı tutar (move sonrasında release gelene dek). */
    public void press(String button) throws Exception {
        Robot r = robot();
        switch (button == null ? "left" : button) {
            case "right" -> r.mousePress(InputEvent.BUTTON3_DOWN_MASK);
            case "middle" -> r.mousePress(InputEvent.BUTTON2_DOWN_MASK);
            default -> r.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        }
    }

    public void release(String button) throws Exception {
        Robot r = robot();
        switch (button == null ? "left" : button) {
            case "right" -> r.mouseRelease(InputEvent.BUTTON3_DOWN_MASK);
            case "middle" -> r.mouseRelease(InputEvent.BUTTON2_DOWN_MASK);
            default -> r.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
        }
    }

    public void wheel(int amount) throws Exception {
        robot().mouseWheel(amount);
        ui.append("tekerlek: " + amount);
    }

    // ---------- klavye ----------

    public void type(String text) throws Exception {
        if (text == null || text.isEmpty()) return;
        Robot r = robot();
        boolean hasComplex = false;
        for (char c : text.toCharArray()) {
            if (!CHAR_MAP.containsKey(c)) {
                hasComplex = true;
                break;
            }
        }
        if (!hasComplex) {
            for (char c : text.toCharArray()) {
                KeySpec spec = CHAR_MAP.get(c);
                if (spec != null) {
                    if (spec.shift) r.keyPress(KeyEvent.VK_SHIFT);
                    r.keyPress(spec.code);
                    r.keyRelease(spec.code);
                    if (spec.shift) r.keyRelease(KeyEvent.VK_SHIFT);
                }
            }
        } else {
            // Türkçe / Unicode karakterler (ç, ğ, ı, ö, ş, ü, İ vb.) için pano (clipboard) + Ctrl+V aktarımı
            // Robot.keyPress geçersiz karakter kodu (Invalid key code) hatası vermez; metin anında doğru yazılır.
            try {
                java.awt.datatransfer.StringSelection sel = new java.awt.datatransfer.StringSelection(text);
                Toolkit.getDefaultToolkit().getSystemClipboard().setContents(sel, sel);
                r.setAutoDelay(10);
                r.keyPress(KeyEvent.VK_CONTROL);
                r.keyPress(KeyEvent.VK_V);
                r.keyRelease(KeyEvent.VK_V);
                r.keyRelease(KeyEvent.VK_CONTROL);
            } catch (Exception e) {
                for (char c : text.toCharArray()) {
                    KeySpec spec = CHAR_MAP.get(c);
                    if (spec != null) {
                        if (spec.shift) r.keyPress(KeyEvent.VK_SHIFT);
                        r.keyPress(spec.code);
                        r.keyRelease(spec.code);
                        if (spec.shift) r.keyRelease(KeyEvent.VK_SHIFT);
                    }
                }
            }
        }
    }

    public void pressKeyName(String name) throws Exception {
        String n = name == null ? "" : name.trim().toUpperCase();
        Integer code = NAME_MAP.get(n);
        if (code != null) {
            Robot r = robot();
            r.keyPress(code);
            r.keyRelease(code);
            return;
        }
        if (n.length() == 1) {
            type(n);
        }
    }

    private static void typeChar(Robot r, char c) {
        try {
            if (Character.isUpperCase(c)) {
                r.keyPress(KeyEvent.VK_SHIFT);
                r.keyPress(c);
                r.keyRelease(c);
                r.keyRelease(KeyEvent.VK_SHIFT);
            } else {
                r.keyPress(c);
                r.keyRelease(c);
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- ekran ----------

    public Shot screenshot() throws Exception {
        return screenshot(0, MAX_WIDTH, 0.72f);
    }

    /** maxW: en geniş genişlik (1080p için 1920), quality: JPEG kalitesi (0-1). */
    public Shot screenshot(int maxW, float quality) throws Exception {
        return screenshot(0, maxW, quality);
    }

    /** Canlı akış karesi: GDI fallback'i ATLAR (blank oturumda periyodik süreç yaratması fps'i düşürür). */
    public Shot screenshotLive(int monitorIndex, int maxW, float quality) throws Exception {
        return shot(monitorIndex, maxW, quality, false);
    }

    /** Seçilen monitörün (dizin) ekranını yakalar; yoksa ana ekrana düşer. */
    public Shot screenshot(int monitorIndex, int maxW, float quality) throws Exception {
        return shot(monitorIndex, maxW, quality, true);
    }

    private Shot shot(int monitorIndex, int maxW, float quality, boolean allowGdi) throws Exception {
        java.awt.GraphicsDevice[] devs = java.awt.GraphicsEnvironment
                .getLocalGraphicsEnvironment().getScreenDevices();
        // Sanal görüntü: hiç ekran yoksa (headless / kilitli oturum) yazılımsal sanal masaüstü üret.
        if (devs == null || devs.length == 0) {
            return virtualShot(maxW, quality);
        }
        Robot r = robot();
        int idx = Math.max(0, monitorIndex);
        java.awt.GraphicsDevice gd = (idx < devs.length) ? devs[idx] : devs[0];
        Rectangle rect = gd.getDefaultConfiguration().getBounds();
        monX = rect.x;
        monY = rect.y;
        BufferedImage raw = r.createScreenCapture(rect);
        // Robot bazen GPU compositor/overlay yüzünden tamamen siyah döner.
        // Bu durumda (interaktif oturumda) GDI BitBlt ile gerçek içeriği dene.
        if (isBlank(raw) && allowGdi) {
            // GDI denemesini 2 sn'de en fazla bir kez yap (kalıcı siyah oturumda spam'i önler)
            long now = System.currentTimeMillis();
            if (now - lastGdiTry > 2000) {
                lastGdiTry = now;
                BufferedImage gdi = gdiCapture(rect);
                if (gdi != null && !isBlank(gdi)) raw = gdi;
            }
        }
        BufferedImage img = raw;
        int ow = raw.getWidth(), oh = raw.getHeight();
        int sw = ow, sh = oh;
        if (ow > maxW) {
            sh = (int) ((long) oh * maxW / ow);
            sw = maxW;
            BufferedImage scaled = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = scaled.createGraphics();
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                    java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(img, 0, 0, sw, sh, null);
            g.dispose();
            img = scaled;
        }
        boolean blank = isBlank(img);
        String b64 = encodeJpeg(img, quality);
        return new Shot(b64, blank);
    }

    /**
     * Sanal görüntü: fiziksel monitör yoksa (headless oturum) operatörün görmesi için
     * yazılımsal bir sanal masaüstü üretilir. İçeriği saat ve durumla çizilir; böylece
     * canlı yayın hiçbir zaman tamamen boş kalmaz.
     */
    public static boolean isHeadless() {
        try {
            var devs = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
            return devs == null || devs.length == 0;
        } catch (Throwable t) {
            return true;
        }
    }

    private Shot virtualShot(int maxW, float quality) throws Exception {
        int sw = Math.min(maxW, 1280);
        int sh = Math.max(320, sw * 9 / 16);
        BufferedImage img = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        java.awt.RenderingHints rh = new java.awt.RenderingHints(
                java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHints(rh);
        java.awt.LinearGradientPaint bg = new java.awt.LinearGradientPaint(
                new java.awt.geom.Point2D.Float(0, 0), new java.awt.geom.Point2D.Float(sw, sh),
                new float[]{0f, 1f},
                new java.awt.Color[]{new java.awt.Color(18, 22, 36), new java.awt.Color(30, 42, 72)});
        g.setPaint(bg);
        g.fillRect(0, 0, sw, sh);
        g.setColor(new java.awt.Color(90, 160, 255));
        g.setFont(new java.awt.Font("Segoe UI", java.awt.Font.BOLD, Math.max(22, sw / 28)));
        g.drawString("PFHAE — Sanal Görüntü (headless)", 24, 56);
        g.setColor(new java.awt.Color(200, 210, 230));
        g.setFont(new java.awt.Font("Segoe UI", java.awt.Font.PLAIN, Math.max(13, sw / 55)));
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        g.drawString("Fiziksel monitör yok. Yazılımsal sanal masaüstü etkin.", 24, 96);
        g.drawString("Zaman: " + sdf.format(new java.util.Date()), 24, 124);
        g.drawString("Agent çalışıyor — komutlar, dosya işlemi ve terminal kullanılabilir.", 24, 152);
        g.setColor(new java.awt.Color(255, 90, 110));
        g.fillRoundRect(24, sh - 60, 220, 34, 10, 10);
        g.setColor(java.awt.Color.WHITE);
        g.drawString("SANAL MASAÜSTÜ (yalnızca yazılımsal)", 40, sh - 36);
        g.dispose();
        String b64 = encodeJpeg(img, quality);
        return new Shot(b64, false);
    }

    /** Matematiksel monitör sayısı (1'den az değil). */
    public static int screenCount() {
        java.awt.GraphicsDevice[] devs = java.awt.GraphicsEnvironment
                .getLocalGraphicsEnvironment().getScreenDevices();
        return Math.max(1, devs.length);
    }

    /** İndex'teki monitörün genişlik/yüksekliği; geçersizse ana ekran. */
    public static int monitorWidth(int i) {
        try {
            var devs = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
            int idx = i < devs.length ? Math.max(0, i) : 0;
            return devs[idx].getDefaultConfiguration().getBounds().width;
        } catch (Exception e) {
            return Toolkit.getDefaultToolkit().getScreenSize().width;
        }
    }

    public static int monitorHeight(int index) {
        try {
            var devs = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
            int idx = index < devs.length ? Math.max(0, index) : 0;
            return devs[idx].getDefaultConfiguration().getBounds().height;
        } catch (Exception e) {
            return Toolkit.getDefaultToolkit().getScreenSize().height;
        }
    }

    /** İndex'teki monitör hakkında kısa açıklama ("Ekran" veya boyut). */
    public static String screenName(int i) {
        try {
            var devs = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices();
            if (i >= 0 && i < devs.length) {
                Rectangle b = devs[i].getDefaultConfiguration().getBounds();
                return "Ekran " + (i + 1) + " — " + b.width + "x" + b.height;
            }
        } catch (Exception ignored) {
        }
        return "Birincil ekran";
    }

    /** Windows GDI BitBlt ile bölgeyi yakalar; başarısız olursa null (yalnızca Windows). */
    private BufferedImage gdiCapture(Rectangle rect) {
        try {
            java.nio.file.Path tmp = java.nio.file.Files.createTempFile("pfhae_gdi_", ".png");
            String tmpWin = tmp.toString().replace("\\", "/");
            String ps = "Add-Type -AssemblyName System.Drawing;"
                    + "Add-Type -AssemblyName System.Windows.Forms;"
                    + "$b=[System.Drawing.Bitmap]::new(" + rect.width + "," + rect.height + ");"
                    + "$g=[System.Drawing.Graphics]::FromImage($b);"
                    + "$g.CopyFromScreen(" + rect.x + "," + rect.y + ",0,0,$b.Size);"
                    + "$g.Dispose();"
                    + "$b.Save('" + tmpWin + "',[System.Drawing.Imaging.ImageFormat]::Png);"
                    + "$b.Dispose();";
            Process p = new ProcessBuilder("powershell",
                    "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-Command", ps).redirectErrorStream(true).start();
            p.getOutputStream().close();
            long start = System.currentTimeMillis();
            while (p.isAlive() && System.currentTimeMillis() - start < 8000) {
                Thread.sleep(50);
            }
            if (!tmp.toFile().exists()) return null;
            BufferedImage img = javax.imageio.ImageIO.read(tmp.toFile());
            tmp.toFile().delete();
            return img;
        } catch (Exception e) {
            return null;
        }
    }

    /** Kare, içerikten yoksun (neredeyse tek renk: siyah/GDİ/kilit ekranı) ise true. */
    public static boolean isBlank(BufferedImage img) {
        if (img == null) return true;
        int w = img.getWidth(), h = img.getHeight();
        if (w < 1 || h < 1) return true;
        int step = Math.max(1, (w * h) / 60000);
        int total = 0;
        long[] counts = new long[65536];
        int best = 0;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int rgb = img.getRGB(x, y);
                // renk ayrışımı: yüksek ve düşük kanal hassasiyetini koruyan 16-bit anahtar
                int key = (((rgb >> 16) & 0xff) & 0xf8) << 8
                        | (((rgb >> 8) & 0xff) & 0xfc)
                        | ((rgb & 0xff) >> 3);
                counts[key]++;
                total++;
                if (counts[key] > counts[best]) best = key;
            }
        }
        if (total == 0) return true;
        double dominant = (double) counts[best] / total;
        // Gerçek masaüstünde (görev çubuğu, simgeler, pencereler) en çok renk bile
        // %99,5'ten az kaplar. Yalnızca tek/hemen-tek renk ekran %100 idiya dominant çıkar.
        return dominant >= 0.995;
    }

    /** BufferedImage'i JPEG'e çevirir (kalite 0.3-0.95). */
    private static String encodeJpeg(BufferedImage img, float quality) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        javax.imageio.ImageWriter w = javax.imageio.ImageIO.getImageWritersByFormatName("jpg").next();
        javax.imageio.ImageWriteParam prm = w.getDefaultWriteParam();
        prm.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
        prm.setCompressionQuality(Math.max(0.3f, Math.min(0.95f, quality)));
        try (javax.imageio.stream.ImageOutputStream ios =
                     javax.imageio.ImageIO.createImageOutputStream(bos)) {
            w.setOutput(ios);
            w.write(null, new javax.imageio.IIOImage(img, null, null), prm);
            w.setOutput(null);
        }
        w.dispose();
        return Base64.getEncoder().encodeToString(bos.toByteArray());
    }

    public static int screenWidth() {
        return (int) Toolkit.getDefaultToolkit().getScreenSize().getWidth();
    }

    public static int screenHeight() {
        return (int) Toolkit.getDefaultToolkit().getScreenSize().getHeight();
    }

    // ---------- karakter/sınıf eşlemeler ----------

    private record KeySpec(int code, boolean shift) {}

    private static final Map<Character, KeySpec> CHAR_MAP = new HashMap<>();

    static {
        addChar('a', KeyEvent.VK_A);
        addChar('b', KeyEvent.VK_B);
        addChar('c', KeyEvent.VK_C);
        addChar('d', KeyEvent.VK_D);
        addChar('e', KeyEvent.VK_E);
        addChar('f', KeyEvent.VK_F);
        addChar('g', KeyEvent.VK_G);
        addChar('h', KeyEvent.VK_H);
        addChar('i', KeyEvent.VK_I);
        addChar('j', KeyEvent.VK_J);
        addChar('k', KeyEvent.VK_K);
        addChar('l', KeyEvent.VK_L);
        addChar('m', KeyEvent.VK_M);
        addChar('n', KeyEvent.VK_N);
        addChar('o', KeyEvent.VK_O);
        addChar('p', KeyEvent.VK_P);
        addChar('q', KeyEvent.VK_Q);
        addChar('r', KeyEvent.VK_R);
        addChar('s', KeyEvent.VK_S);
        addChar('t', KeyEvent.VK_T);
        addChar('u', KeyEvent.VK_U);
        addChar('v', KeyEvent.VK_V);
        addChar('w', KeyEvent.VK_W);
        addChar('x', KeyEvent.VK_X);
        addChar('y', KeyEvent.VK_Y);
        addChar('z', KeyEvent.VK_Z);
        for (char d = '0'; d <= '9'; d++) addChar(d, KeyEvent.VK_0 + (d - '0'));
        addChar(' ', KeyEvent.VK_SPACE);
        addChar('\n', KeyEvent.VK_ENTER);
        addChar('\r', KeyEvent.VK_ENTER);
        addChar('.', KeyEvent.VK_PERIOD);
        addChar(',', KeyEvent.VK_COMMA);
        addChar('-', KeyEvent.VK_MINUS);
        addChar('=', KeyEvent.VK_EQUALS);
        addChar('/', KeyEvent.VK_SLASH);
        addChar('\\', KeyEvent.VK_BACK_SLASH);
        addChar(';', KeyEvent.VK_SEMICOLON);
        addChar('\'', KeyEvent.VK_QUOTE);
        addChar('[', KeyEvent.VK_OPEN_BRACKET);
        addChar(']', KeyEvent.VK_CLOSE_BRACKET);
        // büyük harfler shift'li
        addShift('A', KeyEvent.VK_A);
        addShift('B', KeyEvent.VK_B);
        addShift('C', KeyEvent.VK_C);
        addShift('D', KeyEvent.VK_D);
        addShift('E', KeyEvent.VK_E);
        addShift('F', KeyEvent.VK_F);
        addShift('G', KeyEvent.VK_G);
        addShift('H', KeyEvent.VK_H);
        addShift('I', KeyEvent.VK_I);
        addShift('J', KeyEvent.VK_J);
        addShift('K', KeyEvent.VK_K);
        addShift('L', KeyEvent.VK_L);
        addShift('M', KeyEvent.VK_M);
        addShift('N', KeyEvent.VK_N);
        addShift('O', KeyEvent.VK_O);
        addShift('P', KeyEvent.VK_P);
        addShift('Q', KeyEvent.VK_Q);
        addShift('R', KeyEvent.VK_R);
        addShift('S', KeyEvent.VK_S);
        addShift('T', KeyEvent.VK_T);
        addShift('U', KeyEvent.VK_U);
        addShift('V', KeyEvent.VK_V);
        addShift('W', KeyEvent.VK_W);
        addShift('X', KeyEvent.VK_X);
        addShift('Y', KeyEvent.VK_Y);
        addShift('Z', KeyEvent.VK_Z);
        addShift('!', KeyEvent.VK_1);
        addShift('@', KeyEvent.VK_2);
        addShift('#', KeyEvent.VK_3);
        addShift('$', KeyEvent.VK_4);
        addShift('%', KeyEvent.VK_5);
        addShift('^', KeyEvent.VK_6);
        addShift('&', KeyEvent.VK_7);
        addShift('*', KeyEvent.VK_8);
        addShift('(', KeyEvent.VK_9);
        addShift(')', KeyEvent.VK_0);
        addShift('_', KeyEvent.VK_MINUS);
        addShift('+', KeyEvent.VK_EQUALS);
        addShift(':', KeyEvent.VK_SEMICOLON);
        addShift('"', KeyEvent.VK_QUOTE);
        addShift('<', KeyEvent.VK_COMMA);
        addShift('>', KeyEvent.VK_PERIOD);
        addShift('?', KeyEvent.VK_SLASH);
        addShift('|', KeyEvent.VK_BACK_SLASH);
        addShift('{', KeyEvent.VK_OPEN_BRACKET);
        addShift('}', KeyEvent.VK_CLOSE_BRACKET);
        addShift('~', KeyEvent.VK_BACK_QUOTE);
    }

    private static void addChar(char c, int code) {
        CHAR_MAP.put(c, new KeySpec(code, false));
    }

    private static void addShift(char c, int code) {
        CHAR_MAP.put(c, new KeySpec(code, true));
    }

    private static final Map<String, Integer> NAME_MAP = new HashMap<>();

    static {
        NAME_MAP.put("ENTER", KeyEvent.VK_ENTER);
        NAME_MAP.put("TAB", KeyEvent.VK_TAB);
        NAME_MAP.put("SPACE", KeyEvent.VK_SPACE);
        NAME_MAP.put("BACKSPACE", KeyEvent.VK_BACK_SPACE);
        NAME_MAP.put("DELETE", KeyEvent.VK_DELETE);
        NAME_MAP.put("ESCAPE", KeyEvent.VK_ESCAPE);
        NAME_MAP.put("UP", KeyEvent.VK_UP);
        NAME_MAP.put("DOWN", KeyEvent.VK_DOWN);
        NAME_MAP.put("LEFT", KeyEvent.VK_LEFT);
        NAME_MAP.put("RIGHT", KeyEvent.VK_RIGHT);
        NAME_MAP.put("HOME", KeyEvent.VK_HOME);
        NAME_MAP.put("END", KeyEvent.VK_END);
        NAME_MAP.put("PAGE_UP", KeyEvent.VK_PAGE_UP);
        NAME_MAP.put("PAGE_DOWN", KeyEvent.VK_PAGE_DOWN);
        NAME_MAP.put("SHIFT", KeyEvent.VK_SHIFT);
        NAME_MAP.put("CTRL", KeyEvent.VK_CONTROL);
        NAME_MAP.put("CTL", KeyEvent.VK_CONTROL);
        NAME_MAP.put("ALT", KeyEvent.VK_ALT);
        NAME_MAP.put("WIN", KeyEvent.VK_WINDOWS);
        NAME_MAP.put("F1", KeyEvent.VK_F1);
        NAME_MAP.put("F2", KeyEvent.VK_F2);
        NAME_MAP.put("F3", KeyEvent.VK_F3);
        NAME_MAP.put("F4", KeyEvent.VK_F4);
        NAME_MAP.put("F5", KeyEvent.VK_F5);
        NAME_MAP.put("F6", KeyEvent.VK_F6);
        NAME_MAP.put("F7", KeyEvent.VK_F7);
        NAME_MAP.put("F8", KeyEvent.VK_F8);
        NAME_MAP.put("F9", KeyEvent.VK_F9);
        NAME_MAP.put("F10", KeyEvent.VK_F10);
        NAME_MAP.put("F11", KeyEvent.VK_F11);
        NAME_MAP.put("F12", KeyEvent.VK_F12);
    }
}