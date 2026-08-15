package pfhae;

import java.util.HashMap;
import java.util.Map;

/**
 * Faz 1-2 için yeterli, alıntıları sayan minik JSON yardımcıları.
 * Dizi/iç içe nesne desteklemez; düz {k:v} yapısı için yeterlidir.
 */
public final class Msg {

    private Msg() {}

    /** {k:v, k:v} sözlük biçiminde JSON nesnesi üretir (string değerler kaçışlanır). */
    public static String object(Object... kv) {
        StringBuilder s = new StringBuilder("{");
        boolean first = true;
        for (int i = 0; i < kv.length; i += 2) {
            String key = String.valueOf(kv[i]);
            Object val = kv[i + 1];
            if (!first) s.append(',');
            first = false;
            if (val instanceof Boolean) {
                s.append('"').append(key).append("\":").append(val);
            } else if (val instanceof Number) {
                s.append('"').append(key).append("\":").append(val);
            } else {
                s.append('"').append(key).append("\":\"").append(escape(String.valueOf(val))).append('"');
            }
        }
        return s.append('}').toString();
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> b.append("\\\\");
                case '"' -> b.append("\\\"");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.toString();
    }

    private static String unescape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r');
                    case 't' -> b.append('\t');
                    case 'u' -> {
                        if (i + 4 < s.length()) {
                            b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> b.append(n);
                }
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** Alıntıları sayarak düz JSON nesnesini Map'e çevirir. */
    public static Map<String, String> parse(String json) {
        Map<String, String> m = new HashMap<>();
        if (json == null) return m;
        String t = json.trim();
        if (t.startsWith("\uFEFF")) t = t.substring(1);
        if (t.startsWith("{")) t = t.substring(1, t.length() - 1);
        int i = 0;
        while (i < t.length()) {
            int ci = nextColon(t, i);
            if (ci < 0) break;
            String key = unescape(t.substring(i, ci).trim().replace("\"", ""));
            int valStart = ci + 1;
            int comma = nextComma(t, valStart);
            if (comma < 0) comma = t.length();
            String val = t.substring(valStart, comma).trim();
            if (val.startsWith("\"") && val.length() >= 2) {
                val = unescape(val.substring(1, val.length() - 1));
            }
            m.put(key, val);
            i = comma + 1;
        }
        return m;
    }

    private static int nextColon(String s, int from) {
        boolean inQ = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') inQ = !inQ;
            else if (c == ':' && !inQ) return i;
        }
        return -1;
    }

    private static int nextComma(String s, int from) {
        boolean inQ = false;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') inQ = !inQ;
            else if (c == ',' && !inQ) return i;
        }
        return -1;
    }

    /** Map'ten güvenli okuma. */
    public static String get(Map<String, String> m, String key, String dflt) {
        String v = m.get(key);
        return v == null ? dflt : v;
    }
}
