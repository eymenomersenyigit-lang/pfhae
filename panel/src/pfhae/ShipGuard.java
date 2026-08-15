package pfhae;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Comparator;

/**
 * Faz 4 güvenlik dağıtım yardımcıları (GUI'den bağımsız, test edilebilir):
 * - plaintext taraması (şifre exe içinde düz metin geçiyor mu?)
 * - SHA-256 üretimi
 * - birebir klasör kopyalama
 */
public final class ShipGuard {

    private ShipGuard() {
    }

    /** Tarama sonucu: "TEMIZ" (bulunamadı) veya "SIZINTI" (düz metin geçiyor). */
    public static String scanPlaintext(String secret, byte[] bytes) {
        if (secret == null || secret.isEmpty()) return "SIFRE_YOK";
        byte[] needle = secret.getBytes(StandardCharsets.UTF_8);
        outer:
        for (int i = 0; i <= bytes.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (bytes[i + j] != needle[j]) continue outer;
            }
            return "SIZINTI";
        }
        return "TEMIZ";
    }

    public static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** src klasörünü dst'ye birebir kopyalar (önce dst temizlenir). */
    public static void copyTree(Path src, Path dst) throws Exception {
        if (Files.exists(dst)) {
            java.util.List<Path> old;
            try (var s = Files.walk(dst)) {
                old = s.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList());
            }
            for (Path f : old) {
                try {
                    deleteWithRetry(f);
                } catch (Exception ignored) {
                }
            }
        }
        Files.createDirectories(dst);
        java.util.List<Path> all;
        try (var s = Files.walk(src)) {
            all = s.collect(java.util.stream.Collectors.toList());
        }
        for (Path f : all) {
            Path t = dst.resolve(src.relativize(f).toString());
            if (Files.isDirectory(f)) Files.createDirectories(t);
            else copyWithRetry(f, t);
        }
    }

    private static void deleteWithRetry(Path f) throws Exception {
        for (int i = 0; i < 8; i++) {
            try {
                Files.deleteIfExists(f);
                return;
            } catch (Exception e) {
                if (i == 7) throw e;
                Thread.sleep(250);
            }
        }
    }

    private static void copyWithRetry(Path from, Path to) throws Exception {
        for (int i = 0; i < 8; i++) {
            try {
                Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (Exception e) {
                if (i == 7) throw e;
                Thread.sleep(250);
            }
        }
    }
}