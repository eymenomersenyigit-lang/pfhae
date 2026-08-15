import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import javax.imageio.ImageIO;

public class Inspect {
    public static void main(String[] a) throws Exception {
        for (String f : a) {
            byte[] bytes = Files.readAllBytes(java.nio.file.Path.of(f));
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null) { System.out.println(f + ": IMAGEIO NULL (cozume hatasi)"); continue; }
            int w = img.getWidth(), h = img.getHeight();
            long sum = 0; int cnt = 0; java.util.Set<Integer> colors = new java.util.HashSet<>();
            int step = Math.max(1, (w * h) / 60000);
            for (int y = 0; y < h; y += step)
                for (int x = 0; x < w; x += step) {
                    int rgb = img.getRGB(x, y);
                    sum += (rgb & 0xff) + ((rgb >> 8) & 0xff) + ((rgb >> 16) & 0xff);
                    colors.add(rgb & 0xffffff);
                    cnt++;
                }
            double avg = sum / 3.0 / cnt;
            System.out.printf("%s: %dx%d avgBrightness=%.0f distinctColors=%d size=%d%n",
                    f, w, h, avg, colors.size(), bytes.length);
            if (avg < 12) System.out.println("  -> KARE SICYAH (ortam / headless).");
            else if (colors.size() < 8) System.out.println("  -> KARE NEREDEYSE TEK RENK (gri/kilit ekrani olabilir).");
            else System.out.println("  -> KARE ICRIGI VAR (kod degil, gosterim/olcek ara).");
        }
    }
}