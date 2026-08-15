package pfhae;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * PFHAE çalışma konumu doğrulama tokeni.
 * Token, koddan düz metin olarak bulunmaz; XOR + Base64 ile şifreli saklanır.
 * Doğrulanamayan token => agent kendini imha eder.
 */
public final class Token {

    private Token() {}

    /** XOR anahtarı (derleme sırasında sabit). */
    private static final String KEY = "pfhae24";

    /** Şifreli token (Base64). Düz metin burada yer almaz. */
    private static final String ENCRYPTED =
            "FwcAPlQDBUFHVUZfCA5RW09ATQoMQl9B";

    /** Şifreyi çözüp gerçek token değerini üretir. */
    public static String raw() {
        byte[] enc = Base64.getDecoder().decode(ENCRYPTED);
        byte[] key = KEY.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(enc.length);
        for (int i = 0; i < enc.length; i++) {
            char c = (char) (enc[i] ^ key[i % key.length]);
            sb.append(c);
        }
        return sb.toString();
    }

    /** Zaman-sabit karşılaştırma ile doğrular. */
    public static boolean check(String candidate) {
        if (candidate == null) return false;
        byte[] a = raw().getBytes(StandardCharsets.UTF_8);
        byte[] b = candidate.getBytes(StandardCharsets.UTF_8);
        if (a.length != b.length) return false;
        int diff = 0;
        for (int i = 0; i < a.length; i++) diff |= (a[i] ^ b[i]);
        return diff == 0;
    }

    /** Doğrulama başarısızsa agent'ın kendini imha edip etmeyeceğini kontrol eder. */
    public static boolean valid(String candidate) {
        return check(candidate);
    }
}
