package pfhae;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * E2E şifreleme katmanı (sunucu kör röle):
 *  - Oturum anahtarı YALNIZCA panel+agent'ta, agent erişim şifresinden türetilir
 *    (sunucu şifreyi/anahtarı görmez).
 *  - Panel, şifreyi açıktan GÖNDERMEZ; şifre bilgisini HMAC kanıtıyla kanıtlar.
 *  - Tüm uygulama mesajları AES-GCM ile sarılır; sunucu yalnızca röle eder.
 */
public final class E2E {

    private static final String HKDF_INFO = "pfhae-e2e-v1";
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private E2E() {}

    /** Panel ve agent nonce'ları + şifre ile oturum anahtarı (HKDF-SHA256). */
    public static byte[] deriveKey(String password, String pNonce, String aNonce) {
        byte[] ikm = (password == null ? "" : password).getBytes(StandardCharsets.UTF_8);
        byte[] salt = ("p=" + (pNonce == null ? "" : pNonce)
                + "|a=" + (aNonce == null ? "" : aNonce)).getBytes(StandardCharsets.UTF_8);
        return hkdf(ikm, salt, HKDF_INFO.getBytes(StandardCharsets.UTF_8), 32);
    }

    /** HMAC-SHA256 kanıtı (panel/agent kimlik kanıtı; şifre açığa çıkmaz). */
    public static String proof(byte[] key, String who, String pNonce, String aNonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal(("pfhae-e2e-proof|" + who + "|" + pNonce + "|" + aNonce)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            return "";
        }
    }

    /** Düz metni AES-GCM ile şifreler; base64(iv||ct||tag). */
    public static String encrypt(byte[] key, String plain) {
        try {
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(all);
        } catch (Exception e) {
            return "";
        }
    }

    /** base64(iv||ct||tag) açar; hata/yanlış anahtarda null. */
    public static String decrypt(byte[] key, String b64) {
        try {
            byte[] all = Base64.getDecoder().decode(b64);
            if (all.length <= IV_LEN) return null;
            byte[] iv = Arrays.copyOfRange(all, 0, IV_LEN);
            byte[] ct = Arrays.copyOfRange(all, IV_LEN, all.length);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** Rastgele nonce (base64). */
    public static String nonce() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    // ---- HKDF (RFC 5869) ----

    private static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int len) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            if (salt == null || salt.length == 0) salt = new byte[32];
            mac.init(new SecretKeySpec(salt, "HmacSHA256"));
            byte[] prk = mac.doFinal(ikm);
            mac.init(new SecretKeySpec(prk, "HmacSHA256"));
            byte[] t = new byte[0];
            byte[] out = new byte[len];
            int off = 0, i = 1;
            while (off < len) {
                mac.update(t);
                mac.update(info);
                mac.update((byte) i++);
                t = mac.doFinal();
                int n = Math.min(t.length, len - off);
                System.arraycopy(t, 0, out, off, n);
                off += n;
            }
            return out;
        } catch (Exception e) {
            // anahtar üretilemezse 1. blok SHA-256'ya düş (güvenlik için değil, bağımlılık koruması)
            return sha256(concat(ikm, info));
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] c = new byte[a.length + b.length];
        System.arraycopy(a, 0, c, 0, a.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }
}
