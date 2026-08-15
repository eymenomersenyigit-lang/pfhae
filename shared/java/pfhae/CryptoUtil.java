package pfhae;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Disk üzerindeki hassas değerlerin (erişim şifresi, WS geçmişi) AES-GCM ile
 * şifrelenmesi. Anahtar kod içinden türetilir (token ile aynı güvenlik modeli);
 * amaç: config/cache dosyalarının düz metin okunmasını engellemek.
 * Dosya biçimi: "enc:" + base64(iv + ciphertext + tag)
 */
public final class CryptoUtil {

    private static final String SECRET = "pfhae-k-7d3f!";
    private static final byte[] KEY = sha256(SECRET);
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private CryptoUtil() {}

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Düz metni şifreler; "enc:base64(iv+cipher+tag)" döner. Hata olursa null. */
    public static String encrypt(String plain) {
        try {
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEY, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(all);
        } catch (Exception e) {
            return null;
        }
    }

    /** Şifreli metni açar; çözülemezse null. */
    public static String decrypt(String b64) {
        try {
            byte[] all = Base64.getDecoder().decode(b64);
            if (all.length <= IV_LEN) return null;
            byte[] iv = Arrays.copyOfRange(all, 0, IV_LEN);
            byte[] ct = Arrays.copyOfRange(all, IV_LEN, all.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(KEY, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** "enc:..." önekli şifreli değeri ya da eski düz metni döndürür. */
    public static String decode(String value) {
        if (value == null) return "";
        String v = value.trim();
        if (v.startsWith("enc:")) {
            String d = decrypt(v.substring(4));
            return d == null ? "" : d;
        }
        return v;
    }

    /** Şifreli olarak şifrelenmiş hale getirir ("enc:..." biçimi). */
    public static String encode(String plain) {
        if (plain == null) return "";
        String e = encrypt(plain);
        return e == null ? "" : "enc:" + e;
    }

    /** Dosyadan "enc:" önekli ya da eski düz metin değeri okur. */
    public static String readSecret(Path p) {
        try {
            if (!Files.exists(p)) return "";
            return decode(Files.readString(p, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "";
        }
    }

    /** Değeri şifreli olarak dosyaya yazar. */
    public static void writeSecret(Path p, String value) {
        try {
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, encode(value), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }
}
