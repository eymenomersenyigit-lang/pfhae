package pfhae;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Askeri Savunma Modu — agent'ı hayatta tutmak için çok katmanlı koruma.
 *
 * Nöbetçi (watchdog):
 *  - Heartbeat dosyası her 30sn yazılır.
 *  - Boot + login + her 2dk scheduled task: agent ölüyse canlandırır.
 *
 * Savaş (fortress) — nöbetçiye ek olarak:
 *  - Dosya bütünlüğü: exe hash kontrol + gizli yedekten geri yükleme
 *  - Registry persistence: HKCU Run + HKLM Run
 *  - Task gizleme: svcupdate / RuntimeBroker / SysMainCheck
 */
public final class DefenseManager {

    private final String mode; // none | watchdog | fortress
    private final Path installDir;
    private final Path heartbeatFile;
    private final Path integrityDir;
    private final Path selfExe;
    private String selfHash;
    private volatile boolean running = true;

    private static final String TASK_BASE = "pfhae";
    private static final String HEARTBEAT = "heartbeat.dat";

    public DefenseManager(String mode, Path installDir) {
        this.mode = mode == null ? "none" : mode;
        this.installDir = installDir;
        this.heartbeatFile = installDir.resolve(HEARTBEAT);
        this.integrityDir = installDir.resolve(".integrity");
        this.selfExe = currentExePath();
    }

    public void start() {
        if ("none".equals(mode)) return;
        log("Savunma modu: " + mode);

        // 1) Heartbeat yaz
        writeHeartbeat();

        // 2) Heartbeat döngüsü (30sn aralıkla)
        Thread hbThread = new Thread(() -> {
            while (running) {
                try { Thread.sleep(30_000); } catch (InterruptedException e) { break; }
                writeHeartbeat();
            }
        }, "defense-heartbeat");
        hbThread.setDaemon(true);
        hbThread.start();

        // 3) Scheduled task'leri kaydet (watchdog)
        registerWatchdogTasks();

        if ("fortress".equals(mode)) {
            // 4) Dosya bütünlüğü
            setupFileIntegrity();

            // 5) Registry persistence
            registerRegistryPersistence();

            // 6) Fortress watchdog loop (her 90sn kontrol)
            Thread fortressThread = new Thread(this::fortressLoop, "defense-fortress");
            fortressThread.setDaemon(true);
            fortressThread.start();
        }

        log("Savunma aktif: " + mode);
    }

    public void stop() {
        running = false;
    }

    // ==================== HEARTBEAT ====================

    private void writeHeartbeat() {
        try {
            Files.writeString(heartbeatFile, String.valueOf(System.currentTimeMillis()),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (Exception ignored) {}
    }

    // ==================== WATCHDOG SCHEDULED TASKS ====================

    private void registerWatchdogTasks() {
        String exe = selfExe != null ? selfExe.toString() : null;
        if (exe == null || !Files.exists(selfExe)) {
            log("Watchdog: exe yolu bulunamadı — salt heartbeat modu");
            return;
        }

        // Watchdog script: heartbeat dosyasını kontrol et, eskiyse agent'ı başlat
        Path watchdogScript = installDir.resolve("watchdog.ps1");
        try {
            String script = "$hbf = '" + heartbeatFile.toAbsolutePath() + "'\n"
                    + "$exe = '" + exe + "'\n"
                    + "$maxAge = 120000\n"
                    + "if (!(Test-Path $hbf)) { Start-Process $exe; exit }\n"
                    + "$age = [int64]((Get-Date).ToFileTime()/10000 - [int64](Get-Content $hbf))\n"
                    + "if ($age -gt $maxAge) { Start-Process $exe }\n";
            Files.writeString(watchdogScript, script, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (Exception e) {
            log("Watchdog script oluşturulamadı: " + e.getMessage());
            return;
        }

        String psPath = watchdogScript.toAbsolutePath().toString();

        // Boot task — SYSTEM olarak, en yüksek yetkiyle
        runSilent("schtasks", "/create", "/tn", TASK_BASE + "-boot",
                "/tr", "powershell -NoProfile -NonInteractive -WindowStyle Hidden -File \"" + psPath + "\"",
                "/sc", "onstart", "/ru", "SYSTEM", "/rl", "HIGHEST", "/f");

        // Login task — kullanıcı girişinde
        runSilent("schtasks", "/create", "/tn", TASK_BASE + "-login",
                "/tr", "powershell -NoProfile -NonInteractive -WindowStyle Hidden -File \"" + psPath + "\"",
                "/sc", "onlogon", "/rl", "HIGHEST", "/f");

        // Heartbeat check — her 2 dakika
        runSilent("schtasks", "/create", "/tn", TASK_BASE + "-watchdog",
                "/tr", "powershell -NoProfile -NonInteractive -WindowStyle Hidden -File \"" + psPath + "\"",
                "/sc", "minute", "/mo", "2", "/rl", "HIGHEST", "/f");

        log("Watchdog task'ları kaydedildi (boot/login/watchdog)");

        // Fortress modunda task adlarını gizle
        if ("fortress".equals(mode)) {
            disguiseTaskNames();
        }
    }

    /** Task adlarını sistema benzer isimlerle değiştir. */
    private void disguiseTaskNames() {
        String[][] renames = {
            { TASK_BASE + "-boot",    "svcupdate" },
            { TASK_BASE + "-login",   "RuntimeBroker" },
            { TASK_BASE + "-watchdog", "SysMainCheck" }
        };
        for (String[] pair : renames) {
            // Task'ı sil, yeni isimle aynı ayarlarla yeniden oluştur
            runSilent("schtasks", "/delete", "/tn", pair[0], "/f");
            Path psPath = installDir.resolve("watchdog.ps1");
            runSilent("schtasks", "/create", "/tn", pair[1],
                    "/tr", "powershell -NoProfile -NonInteractive -WindowStyle Hidden -File \"" + psPath + "\"",
                    "/sc", "minute", "/mo", "2", "/rl", "HIGHEST", "/f");
            log("Task gizlendi: " + pair[0] + " -> " + pair[1]);
        }
    }

    // ==================== DOSYA BÜTÜNİLİĞİ ====================

    private void setupFileIntegrity() {
        if (selfExe == null || !Files.exists(selfExe)) return;
        try {
            Files.createDirectories(integrityDir);
            selfHash = hashFile(selfExe);

            Path backup = integrityDir.resolve("agent.exe");
            if (!Files.exists(backup) || !hashFile(backup).equals(selfHash)) {
                Files.copy(selfExe, backup, StandardCopyOption.REPLACE_EXISTING);
                log("Dosya yedeklendi (hash=" + selfHash.substring(0, 12) + ")");
            }

            // Integrity check script — 30sn aralıkla hash kontrolü
            Path checkScript = installDir.resolve("integrity_check.ps1");
            String script = "$exe = '" + selfExe.toAbsolutePath() + "'\n"
                    + "$bak = '" + backup.toAbsolutePath() + "'\n"
                    + "$knownHash = '" + selfHash + "'\n"
                    + "while ($true) {\n"
                    + "  Start-Sleep -Seconds 30\n"
                    + "  $h = (Get-FileHash $exe -Algorithm SHA256).Hash\n"
                    + "  if ($h -ne $knownHash) {\n"
                    + "    Copy-Item $bak $exe -Force\n"
                    + "  }\n"
                    + "}\n";
            Files.writeString(checkScript, script, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

            // Integrity check'i arka planda başlat
            new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive",
                    "-WindowStyle", "Hidden", "-File", checkScript.toAbsolutePath().toString())
                    .start();
            log("Dosya bütünlüğü aktif (30sn interval)");

        } catch (Exception e) {
            log("Dosya bütünlüğü kurulumu hatası: " + e.getMessage());
        }
    }

    // ==================== REGISTRY PERSISTENCE ====================

    private void registerRegistryPersistence() {
        if (selfExe == null) return;
        String exe = "\"" + selfExe.toAbsolutePath() + "\"";

        // HKCU Run — svcupdate adıyla
        runSilent("reg", "add", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                "/v", "svcupdate", "/t", "REG_SZ", "/d", exe, "/f");

        // HKLM Run — SysMainCheck adıyla (yönetici ister)
        runSilent("reg", "add", "HKLM\\Software\\Microsoft\\Windows\\CurrentVersion\\Run",
                "/v", "SysMainCheck", "/t", "REG_SZ", "/d", exe, "/f");

        log("Registry persistence kaydedildi");
    }

    // ==================== FORTRESS LOOP ====================

    private void fortressLoop() {
        while (running) {
            try { Thread.sleep(90_000); } catch (InterruptedException e) { break; }
            writeHeartbeat();

            // Heartbeat task'larının hâlâ var olup olmadığını kontrol et
            try {
                Process p = new ProcessBuilder("schtasks", "/query", "/tn", TASK_BASE + "-watchdog")
                        .redirectErrorStream(true).start();
                String out = readStream(p.getInputStream());
                p.waitFor(5, TimeUnit.SECONDS);
                if (out.contains("ERROR") || out.isEmpty()) {
                    log("Watchdog task silinmiş — yeniden kaydediliyor");
                    registerWatchdogTasks();
                }
            } catch (Exception ignored) {}
        }
    }

    // ==================== YARDIMCILAR ====================

    private Path currentExePath() {
        try {
            String cmd = ProcessHandle.current().info().command().orElse(null);
            if (cmd != null && !cmd.toLowerCase().endsWith("java.exe")
                    && !cmd.toLowerCase().endsWith("javaw.exe")) {
                return Paths.get(cmd).toAbsolutePath();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String hashFile(Path path) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] data = Files.readAllBytes(path);
        byte[] hash = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private void runSilent(String... cmd) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            readStream(p.getInputStream());
            p.waitFor(10, TimeUnit.SECONDS);
        } catch (Exception ignored) {}
    }

    private static String readStream(InputStream in) throws Exception {
        byte[] buf = new byte[4096];
        StringBuilder sb = new StringBuilder();
        int n;
        while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
        return sb.toString();
    }

    private void log(String msg) {
        try {
            Path logFile = installDir.resolve("defense.log");
            Files.writeString(logFile,
                    java.time.Instant.now() + " " + msg + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {}
    }
}
