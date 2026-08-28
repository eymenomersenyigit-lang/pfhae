package pfhae;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Panelin şifrelenmiş `.db` deposu (Faz 7a).
 *
 * Güvenlik modeli — anahtar yalnızca kullanıcının panel .DB'sinde:
 *   - AES-256-GCM ana anahtarı, kullanıcının GİRDİĞİ paroladan PBKDF2-HMAC-SHA256
 *     ile türetilir. Parola KODDA YOKTUR, sunucu/"create server" tarafında asla
 *     bulunmaz; yalnızca paneli açan kişi bilir.
 *   - .db dosyası: salt + (paroladan türetilen KEK ile sarılmış) master + şifreli
 *     yük. Yanlış parola => GCM tag doğrulaması başarısız (otantikasyon).
 *   - Kayıtlar "key=value" satırlarında tutulur; tamamı master ile şifrelenir.
 *
 * Dosya biçimi (tab ayrılmış):
 *   pfe8  saltB64  wrappedMasterB64  ivB64  payloadCipherB64
 */
public final class PfDb {

    private static final String MAGIC = "pfe8";
    private static final int ITER = 150000;
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private final Path file;
    private final Map<String, String> data = new ConcurrentHashMap<>();
    private byte[] master;          // AES-256 ana anahtar (yalnızca bellek içi)
    private byte[] salt;
    private byte[] wrapped;
    private boolean open = false;
    private String status = "";

    public PfDb(Path file) { this.file = file; }

    public boolean isOpen() { return open; }
    public String status() { return status; }
    public Path file() { return file; }

    public boolean exists() { return file != null && Files.exists(file); }

    /** Parola ile açar; dosya yoksa yeni depo kurar. Yanlış girişte false. */
    public boolean open(String password) {
        if (password == null || password.isEmpty()) { status = "Parola boş olamaz."; return false; }
        try {
            if (exists() && Files.size(file) > 0) {
                String[] p = Files.readString(file, StandardCharsets.UTF_8).trim().split("\t", -1);
                if (p.length < 3) { status = "Geçersiz depo biçimi."; return false; }
                salt = Base64.getDecoder().decode(p[1]);
                wrapped = Base64.getDecoder().decode(p[2]);
            } else {
                salt = new byte[16];
                new SecureRandom().nextBytes(salt);
                byte[] kek = pbkdf(password, salt);
                byte[] newMaster = new byte[32];
                new SecureRandom().nextBytes(newMaster);
                wrapped = gcmSeal(kek, newMaster);
            }
            byte[] kek = pbkdf(password, salt);
            master = gcmOpen(kek, wrapped);
            if (master == null) { status = "Parola yanlış (çözümleme başarısız)."; return false; }
            open = true;

            if (exists() && Files.size(file) > 0) {
                String[] p = Files.readString(file, StandardCharsets.UTF_8).trim().split("\t", -1);
                if (p.length >= 5 && MAGIC.equals(p[0])) {
                    byte[] iv = Base64.getDecoder().decode(p[3]);
                    byte[] ct = Base64.getDecoder().decode(p[4]);
                    String plain = gcmOpenStr(master, iv, ct);
                    if (plain != null) {
                        for (String kv : plain.split("\n")) {
                            int eq = kv.indexOf('=');
                            if (eq > 0) data.put(kv.substring(0, eq), kv.substring(eq + 1));
                        }
                    }
                }
            }
            persist();
            status = "açık";
            return true;
        } catch (Exception e) {
            status = "Depo açılamadı: " + e.getMessage();
            return false;
        }
    }

    /** Açık depoyu diske yazar (değişiklik sonrası çağrılır). */
    public void persist() {
        if (!open) return;
        try {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : data.entrySet()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            byte[] ct = gcmSealStr(master, iv, sb.toString());
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            String line = MAGIC + "\t" + Base64.getEncoder().encodeToString(salt)
                    + "\t" + Base64.getEncoder().encodeToString(wrapped)
                    + "\t" + Base64.getEncoder().encodeToString(iv)
                    + "\t" + Base64.getEncoder().encodeToString(ct);
            Files.writeString(file, line, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    public void put(String k, String v) { if (open) { data.put(k, v); } }
    public String get(String k, String def) { return open ? data.getOrDefault(k, def) : def; }
    public void remove(String k) { if (open) data.remove(k); }
    public Map<String, String> snapshot() { return new ConcurrentHashMap<>(data); }
    public long getLong(String k, long def) { try { return Long.parseLong(get(k, "")); } catch (Exception e) { return def; } }
    public void putLong(String k, long v) { put(k, Long.toString(v)); }
    public void close() { master = null; open = false; data.clear(); }

    /** Belirli anahtar öneki ile başlayan verileri dışa aktarılmak üzere şifreli paket yapar. */
    public String exportBundle(String transferPass, String prefix) {
        if (!open) return null;
        try {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : data.entrySet()) {
                if (prefix == null || prefix.isEmpty() || e.getKey().startsWith(prefix)) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(e.getKey()).append('=').append(e.getValue());
                }
            }
            byte[] bSalt = new byte[16];
            new SecureRandom().nextBytes(bSalt);
            byte[] kek = pbkdf(transferPass, bSalt);
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            byte[] ct = gcmSealStr(kek, iv, sb.toString());
            return "pfe_pkg\t" + Base64.getEncoder().encodeToString(bSalt)
                    + "\t" + Base64.getEncoder().encodeToString(iv)
                    + "\t" + Base64.getEncoder().encodeToString(ct);
        } catch (Exception e) {
            return null;
        }
    }

    /** Şifreli aktarım paketini depoya aktarır. */
    public boolean importBundle(String transferPass, String bundle) {
        if (!open || bundle == null) return false;
        try {
            String[] p = bundle.trim().split("\t", -1);
            if (p.length < 4 || !"pfe_pkg".equals(p[0])) return false;
            byte[] bSalt = Base64.getDecoder().decode(p[1]);
            byte[] iv = Base64.getDecoder().decode(p[2]);
            byte[] ct = Base64.getDecoder().decode(p[3]);
            byte[] kek = pbkdf(transferPass, bSalt);
            String plain = gcmOpenStr(kek, iv, ct);
            if (plain == null) return false;
            for (String kv : plain.split("\n")) {
                int eq = kv.indexOf('=');
                if (eq > 0) data.put(kv.substring(0, eq), kv.substring(eq + 1));
            }
            persist();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- kripto yardımcıları ----

    private static byte[] pbkdf(String pw, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pw.toCharArray(), salt, ITER, 256);
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        return f.generateSecret(spec).getEncoded();
    }

    private static byte[] gcmSeal(byte[] key, byte[] plain) throws Exception {
        byte[] iv = new byte[IV_LEN];
        new SecureRandom().nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        byte[] ct = c.doFinal(plain);
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        return all;
    }

    private static byte[] gcmOpen(byte[] key, byte[] wrapped) throws Exception {
        byte[] iv = Arrays.copyOfRange(wrapped, 0, IV_LEN);
        byte[] ct = Arrays.copyOfRange(wrapped, IV_LEN, wrapped.length);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        return c.doFinal(ct);
    }

    private static byte[] gcmSealStr(byte[] key, byte[] iv, String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        return c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static String gcmOpenStr(byte[] key, byte[] iv, byte[] ct) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        return new String(c.doFinal(ct), StandardCharsets.UTF_8);
    }
}
