package pfhae;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * --hardened koruma katmani.
 *
 * Iki süreç birbirini ayakta tutar:
 *  - agent (main) her 2 sn'de agent.heart yazar,
 *  - watchdog (--watchdog <kök> alt süreci) agent.heart bayat olunca ajanı
 *    ayni ayarlarla yeniden başlatir; kendi wd.heart'ını yazar.
 *  - ajan da wd.heart bayat olursa watchdog'u yeniden başlatir.
 * Çalışma alani: %LOCALAPPDATA%\pfhae-hard\<id>\ (launch.json, *.heart, .wd.lock).
 */
public final class Hardened {

    private static final long HEART_MS = 2000L;
    private static final long STALE_MS = 6000L;

    private Hardened() {}

    static String safeId(String id) {
        String s = id == null ? "agent" : id.trim();
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.') sb.append(c);
        }
        String out = sb.toString();
        return out.isEmpty() ? "agent" : (out.length() > 32 ? out.substring(0, 32) : out);
    }

    /** Gözetim kök dizini. */
    public static Path root(String id) {
        String base = System.getenv("LOCALAPPDATA");
        Path b = (base == null || base.isBlank())
                ? Paths.get(System.getProperty("user.home"), "AppData", "Local")
                : Paths.get(base);
        Path p = b.resolve("pfhae-hard").resolve(safeId(id));
        try {
            Files.createDirectories(p);
        } catch (Exception ignored) {
        }
        return p;
    }

    public static void heartbeat(Path root, String tag) {
        try {
            Files.writeString(root.resolve(tag + ".heart"),
                    String.valueOf(System.currentTimeMillis()), StandardCharsets.US_ASCII);
        } catch (Exception ignored) {
        }
    }

    /** Son kalp atı yaşi (ms); dosya yoksa -1. */
    public static long age(Path root, String tag) {
        try {
            Path f = root.resolve(tag + ".heart");
            if (!Files.exists(f)) return -1;
            return System.currentTimeMillis() - Files.getLastModifiedTime(f).toMillis();
        } catch (Exception e) {
            return -1;
        }
    }

    /** Ajan kendi bağlantı ayarlarını kaydeder (yeniden üretim için). */
    private static void writeLaunch(Path root, String[] programArgs) throws Exception {
        String cp = System.getProperty("java.class.path", "");
        String self = cp.isEmpty() ? "agent.jar" : cp.split("[;]")[0].trim();
        StringBuilder sb = new StringBuilder("{\"cp\":\"").append(jsonEscape(self)).append("\",\"args\":[");
        if (programArgs != null) {
            for (int i = 0; i < programArgs.length; i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(jsonEscape(programArgs[i])).append('"');
            }
        }
        sb.append("]}");
        Files.writeString(root.resolve("launch.json"), sb.toString(), StandardCharsets.UTF_8);
    }

    private static String jsonEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** launch.json okuyup (javaw -cp <jar> pfhae.AgentMain <args>) komut listesi üretir. */
    private static List<String> launchCommand(Path root) throws Exception {
        String txt = Files.readString(root.resolve("launch.json"), StandardCharsets.UTF_8);
        int cpPos = txt.indexOf("\"cp\":\"");
        if (cpPos < 0) return null;
        int start = cpPos + 6;
        int end = txt.indexOf('"', start);
        if (end < 0) return null;
        String cp = unjsonEscape(txt.substring(start, end));

        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe());
        cmd.add("-cp");
        cmd.add(cp);
        cmd.add("pfhae.AgentMain");

        int ai = txt.indexOf("\"args\":[");
        if (ai >= 0) {
            String chunk = txt.substring(ai + 8, txt.indexOf(']', ai));
            StringBuilder cur = new StringBuilder();
            boolean inq = false;
            for (int i = 0; i < chunk.length(); i++) {
                char c = chunk.charAt(i);
                if (inq) {
                    if (c == '\\' && i + 1 < chunk.length()) {
                        cur.append(chunk.charAt(++i));
                    } else if (c == '"') {
                        inq = false;
                    } else {
                        cur.append(c);
                    }
                } else if (c == '"') {
                    inq = true;
                } else if (c == ',') {
                    if (cur.length() > 0) { cmd.add(cur.toString()); cur.setLength(0); }
                }
            }
            if (cur.length() > 0) cmd.add(cur.toString());
        }
        return cmd;
    }

    private static String unjsonEscape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                sb.append(s.charAt(++i));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String javaExe() {
        String jh = System.getProperty("java.home", "");
        if (jh.isEmpty()) return "javaw.exe";
        Path javaw = Paths.get(jh, "bin", "javaw.exe");
        if (Files.exists(javaw)) return javaw.toString();
        return Paths.get(jh, "bin", "java.exe").toString();
    }

    private static void spawn(Path root, List<String> cmd) {
        try {
            new ProcessBuilder(cmd).start();
        } catch (Exception ignored) {
        }
    }

    /** Tekil süreç kilidi: süreç ölene kadar FileChannel tutulur; zaten varsa null. */
    public static java.nio.channels.FileChannel acquire(Path root, String tag) {
        try {
            java.nio.channels.FileChannel fc = java.nio.channels.FileChannel.open(
                    root.resolve("." + tag + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            java.nio.channels.FileLock lk;
            try {
                lk = fc.tryLock();
            } catch (Exception e) {
                lk = null;
            }
            if (lk == null) {
                fc.close();
                return null;
            }
            return fc;
        } catch (Exception e) {
            return null;
        }
    }

    /** Ajan ana sürecinin korumasını kurar: tekil olmayan ajan exit eder. */
    public static boolean claimAgent(String id) {
        Path root = root(id);
        if (acquire(root, "agent") == null) {
            return false;
        }
        prepare(id, programArgsOf());
        guardLoop(id, root);
        return true;
    }

    private static String[] programArgsOf() {
        return pfhae.AgentMain.currentProgramArgs();
    }

    /** Ajan ana süreci kurarken çağırır: ayarları sakla + watchdog'u (gerekirse) başlat. */
    public static void prepare(String id, String[] programArgs) {
        Path root = root(id);
        try {
            writeLaunch(root, programArgs);
        } catch (Exception ignored) {
        }
        if (age(root, "wd") < 0 || age(root, "wd") > STALE_MS) {
            spawnWatchdog(id, root);
        }
    }

    private static void spawnWatchdog(String id, Path root) {
        String self = System.getProperty("java.class.path", "").split(";")[0].trim();
        if (self.isEmpty()) return;
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExe());
        cmd.add("-cp");
        cmd.add(self);
        cmd.add("pfhae.AgentMain");
        cmd.add("--watchdog");
        cmd.add(root.toString());
        spawn(root, cmd);
    }

    /** Ajanın kalp atısı + watchdog'ı ayakta tutma döngüsü (daemon). */
    public static void guardLoop(String id, Path root) {
        Thread t = new Thread(() -> {
            while (true) {
                heartbeat(root, "agent");
                if (age(root, "wd") < 0 || age(root, "wd") > STALE_MS) {
                    spawnWatchdog(id, root);
                }
                try {
                    Thread.sleep(HEART_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "pfhae-guard");
        t.setDaemon(true);
        t.start();
    }

    /** --watchdog süreç gövdesi: agent bayatlayınca yeniden başlatir. Sonsuza dek. */
    public static int watchdogMain(String rootArg) {
        Path root = Paths.get(rootArg);
        try (FileChannel fc = FileChannel.open(root.resolve(".wd.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock;
            try {
                lock = fc.tryLock();
            } catch (Exception e) {
                lock = null;
            }
            if (lock == null) {
                return 0; // başka bir watchdog zaten canlı
            }
            boolean everAlive = false;
            long started = System.currentTimeMillis();
            while (true) {
                long now = System.currentTimeMillis();
                long a = age(root, "agent");
                if (a >= 0 && a <= STALE_MS) {
                    everAlive = true;
                } else {
                    // ilk açılışta ajan heartbeat yazana dek 9 sn bekle (duplika önle)
                    if (!everAlive && (now - started) < 9000L) {
                        /* grace */
                    } else {
                        List<String> cmd = launchCommand(root);
                        if (cmd != null) {
                            spawn(root, cmd);
                        } else {
                            return 0; // launch.json yok: dur
                        }
                    }
                }
                heartbeat(root, "wd");
                try {
                    Thread.sleep(HEART_MS);
                } catch (InterruptedException e) {
                    return 0;
                }
            }
        } catch (Exception e) {
            return 1;
        }
    }
}