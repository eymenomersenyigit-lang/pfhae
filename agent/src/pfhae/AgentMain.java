package pfhae;

import java.io.ByteArrayOutputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * PFHAE Agent (App 2) — test bilgisayarında çalışan, GUI'siz (headless) istemci.
 *
 * - Açılışta otomatik sunucuya bağlanır (token yok).
 * - Agent'ın kullanıcısı yoktur: erişim şifresi PANEL tarafından girilir.
 *   Agent, approval_request içindeki şifreyi agent.json "pass" ile karşılaştırır.
 * - Doğrulanınca: konsol komutu, dosya gönder/al, fare/klavye, ekran.
 * - Tüm yetkiler şifre doğrulaması olmadan KAPALI.
 */
public final class AgentMain {

    private final String url;
    private final String id;
    private final boolean autoApprove;
    private final AgentLog ui;
    private final AtomicReference<WebSocket> wsRef = new AtomicReference<>();
    private volatile boolean approved = false;
    private final Path sandbox;
    private final InputController input;
    private final String pass;
    private final String token;
    private final String group;
    private volatile boolean live = false;
    private Thread liveThread;
    private volatile int monitorIndex = 0;
    private volatile boolean audio = false;
    private volatile String audioSource = "mic";
    private final AudioStream audioStream = new AudioStream();
    private Thread audioThread;
    private final PianoPlayer piano = new PianoPlayer();
    private final boolean e2e;
    private volatile boolean e2eActive = false;
    private byte[] e2eKey;
    private String e2ePNonce;
    private String e2eANonce;
    private boolean hardened = false;
    // Bağlantı canlılığı: son alınan sinyal zamanı.
    private volatile long lastRxMs = 0;
    private volatile boolean authed = false;
    private volatile boolean retryLoopRunning = false;
    private final Object retryLock = new Object();

    private String startCmd = "";
    private String startB64 = "";
    private final String autostart;
    private final String defense;
    private final String acctToken;
    private volatile String acctOwner;

    // ---------- interaktif terminal oturumları ----------
    private static final class TermSession {
        final String id;
        final Process process;
        final Thread stdoutThread;
        volatile boolean closed = false;
        TermSession(String id, Process process, Thread stdoutThread) {
            this.id = id;
            this.process = process;
            this.stdoutThread = stdoutThread;
        }
    }
    private final ConcurrentHashMap<String, TermSession> terminals = new ConcurrentHashMap<>();

    /** Install dizini: %ProgramData%\pfhae (tüm kullanıcılar ve SYSTEM için ortak klasör).
     *  Eğer ProgramData kullanılamazsa %LOCALAPPDATA%\pfhae veya ~/.pfhae'ye düşer. */
    private static Path installDir() {
        String pd = System.getenv("ProgramData");
        if (pd == null || pd.isBlank()) pd = System.getenv("ALLUSERSPROFILE");
        if (pd != null && !pd.isBlank()) {
            Path p = Paths.get(pd, "pfhae");
            try {
                Files.createDirectories(p);
                return p;
            } catch (Exception ignored) {
            }
        }
        String la = System.getenv("LOCALAPPDATA");
        return (la != null && !la.isBlank())
                ? Paths.get(la, "pfhae")
                : Paths.get(System.getProperty("user.home", "."), ".pfhae");
    }

    /** İlk çalıştırmada kendini install dizinine kopyalar, argümanlarla yeniden başlatır.
     *  Zaten install dizinindeyse nothing yapar. */
    private static boolean selfInstall(String[] args) {
        try {
            String cmd = ProcessHandle.current().info().command().orElse(null);
            Path dir = installDir();
            Files.createDirectories(dir);

            // --- EXE modu ---
            if (cmd != null && !cmd.toLowerCase().endsWith("java.exe")
                    && !cmd.toLowerCase().endsWith("javaw.exe")) {
                Path current = Paths.get(cmd).toAbsolutePath();
                Path target = dir.resolve("pfhae-agent.exe");
                if (current.equals(target)) {
                    // Zaten install dizininde; yan-dosya agent.json'u kontrol et
                    ensureSidecarInInstallDir(current);
                    return false;
                }
                Files.copy(current, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Path sidecar = current.getParent().resolve("agent.json");
                if (Files.exists(sidecar)) {
                    Files.copy(sidecar, dir.resolve("agent.json"),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                // --- yeniden başlat ---
                List<String> cmdList = new ArrayList<>();
                cmdList.add(target.toString());
                for (String a : args) {
                    if (a != null) cmdList.add(a);
                }
                new ProcessBuilder(cmdList).directory(dir.toFile())
                        .redirectErrorStream(true).start();
                return true;
            }

            // --- JAR modu ---
            String cp = System.getProperty("java.class.path", "");
            if (!cp.isEmpty()) {
                Path jarPath = Paths.get(cp.split(java.io.File.pathSeparator)[0]).toAbsolutePath();
                if (jarPath.getFileName().toString().toLowerCase().endsWith(".jar")) {
                    Path targetJar = dir.resolve(jarPath.getFileName().toString());
                    if (jarPath.equals(targetJar)) {
                        // Zaten install dizininde
                        return false;
                    }
                    Files.copy(jarPath, targetJar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    // yan-dosya agent.json varsa onu da kopyala
                    Path sidecar = jarPath.getParent().resolve("agent.json");
                    if (Files.exists(sidecar)) {
                        Files.copy(sidecar, dir.resolve("agent.json"),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                    // --- yeniden başlat (javaw -jar) ---
                    String javaExe = System.getProperty("java.home", "")
                            + java.io.File.separator + "bin" + java.io.File.separator + "javaw.exe";
                    List<String> cmdList = new ArrayList<>();
                    cmdList.add(javaExe);
                    cmdList.add("-jar");
                    cmdList.add(targetJar.toString());
                    for (String a : args) {
                        if (a != null) cmdList.add(a);
                    }
                    new ProcessBuilder(cmdList).directory(dir.toFile())
                            .redirectErrorStream(true).start();
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            System.err.println("[self-install] Kurulum başarısız: " + e.getMessage());
            return false;
        }
    }

    /** EXE install dizinindeyken yan-dosya agent.json'un da orada olduğundan emin ol. */
    private static void ensureSidecarInInstallDir(Path currentExe) {
        try {
            Path sidecar = currentExe.getParent().resolve("agent.json");
            Path installSidecar = installDir().resolve("agent.json");
            if (!Files.exists(installSidecar) && Files.exists(sidecar)) {
                Files.copy(sidecar, installSidecar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) {
        }
    }

    public AgentMain(String url, String id, boolean autoApprove) {
        this(url, id, autoApprove, null, null);
    }

    /** Eklenti: mod-a-gömü ya da betik tarafı şifreyi dosya yerine argümanla verebilir. */
    public AgentMain(String url, String id, boolean autoApprove, String passPlain, String passEncoded) {
        this.ui = new ConsoleAgentLog();
        Map<String, String> cfg = readSidecarConfig();
        this.url = (url == null || url.isBlank())
                ? (cfg.getOrDefault("ws", "ws://webwss.gelistiriyoruz.com/ws"))
                : url.trim();
        // Kalıcı kimlik: aynı makinede kullanıcı değişse / işlem yeniden başlasa da
        // aynı id ile kaydolur (sunucu/panel agent'ı 'unutmasın'). Açıkça --id
        // verildiyse o kullanılır; yoksa (default "T1" yerine) install dizinindeki
        // agent.id dosyasından okunur/yeni üretilip saklanır.
        this.id = (id == null || id.isBlank())
                ? persistentId()
                : id.trim();
        this.autoApprove = autoApprove;
        this.sandbox = resolveSandbox();
        this.input = new InputController(ui);
        String p = (passEncoded != null && !passEncoded.isBlank())
                ? CryptoUtil.decode(passEncoded)
                : CryptoUtil.decode(cfg.get("pass"));
        if (p == null || p.isBlank()) p = passPlain;
        this.pass = (p == null || p.isBlank()) ? "" : p.trim();
        this.token = (cfg.get("token") == null || cfg.get("token").isBlank())
                ? Token.raw() : cfg.get("token").trim();
        this.e2e = "1".equals(cfg.get("e2e"));
        this.group = System.getProperty("pfhae.group",
                (cfg.get("group") == null || cfg.get("group").isBlank())
                        ? "default" : cfg.get("group").trim());
        this.startCmd = (cfg.get("start") == null || cfg.get("start").isBlank())
                ? "" : cfg.get("start").trim();
        this.startB64 = (cfg.get("startb64") == null || cfg.get("startb64").isBlank())
                ? "" : cfg.get("startb64").trim();
        this.autostart = (cfg.get("autostart") == null || cfg.get("autostart").isBlank())
                ? "login" : cfg.get("autostart").trim().toLowerCase();
        this.defense = (cfg.get("defense") == null || cfg.get("defense").isBlank())
                ? "none" : cfg.get("defense").trim().toLowerCase();
        this.acctToken = (cfg.get("acct") == null || cfg.get("acct").isBlank())
                ? "" : cfg.get("acct").trim();
        this.acctOwner = (cfg.get("owner") == null || cfg.get("owner").isBlank())
                ? "" : cfg.get("owner").trim();
        try {
            Files.createDirectories(sandbox);
        } catch (IOException e) {
            ui.append("sandbox oluşturulamadı: " + e.getMessage());
        }
    }

    /** Headless başlat: otomatik bağlan, ana thread'i kilitle. */
    public void start() {
        // Opt-in: yalnızca --elevate parametresiyle yöneticiye geç (UAC). Otomatik değil.
        if (hasArg("--elevate") && !isElevated()) {
            ui.append("--elevate: yönetici olarak yeniden başlatılıyor (UAC).");
            try {
                if (elevateToAdmin()) {
                    new Thread(() -> {
                        try { Thread.sleep(800); } catch (InterruptedException ignoredNo) { }
                        System.exit(0);
                    }, "pfhae-elevate-exit").start();
                } else {
                    ui.append("Yönetici yükseltilemedi; normal modda sürüyor.");
                }
            } catch (Throwable t) {
                ui.append("Yükseltilemedi: " + t.getMessage());
            }
        }
        ui.append("PFHAE agent başlatıldı (headless). WS: " + url + " id: " + id
                + (isElevated() ? " [yönetici]" : ""));
        if (!pass.isEmpty()) {
            ui.append("Erişim şifresi yapılandırıldı — panel doğru şifreyle açabilir.");
        } else {
            ui.append("UYARI: agent.json içinde 'pass' yok — panel şifreyle açamaz.");
        }
        if (!isElevated()) {
            ui.append("Not: yönetici değil; ekran yakalama engellenirse '--elevate' ile"
                    + " yeniden başlatın (UAC ister).");
        }
        // oturum şifresiyle yükseltme doğrulaması: yükseltilmiş kopya marker yazar
        String ec = argValue(programArgs, "--elev-confirm");
        if (ec != null && !ec.isBlank() && isElevated()) {
            try {
                Files.write(Paths.get(ec), "OK".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
        }
if (hardened) {
            if (!Hardened.claimAgent(id)) {
                ui.append("Koruma: baska bir ajan zaten aktif — bu kopya kapanıyor.");
                System.exit(0);
            }
            ui.append("Koruma etkin (--hardened): watchdog ayakta tutacak.");
        }
        if (!startCmd.isBlank() || !startB64.isBlank()) {
            new Thread(this::launchStart, "pfhae-startcmd").start();
        }
        // Oto başlatma her modda değerlendirilir: yönetici modundayken hangi modda
        // üretilirse üretilsin kendini boot (SYSTEM) başlatmaya alır.
        new Thread(this::applyAutostart, "pfhae-autostart").start();
        // Askeri savunma modu
        if (!"none".equals(defense)) {
            try {
                DefenseManager dm = new DefenseManager(defense, installDir());
                dm.start();
            } catch (Exception e) {
                ui.append("Savunma başlatılamadı: " + e.getMessage());
            }
        }
        new Thread(() -> {
            try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            connect();
        }).start();
        startKeepalive();
        startConnectionGuard();
        startNetworkWatcher();
        try {
            Thread.currentThread().join();
        } catch (InterruptedException ignored) {
        }
    }

    /** Sağlıklı ama sessiz bağlantıları korumak ve ölü soketleri hızlıca fark etmek için
     *  10 sn'de bir keepalive sinyali gönderilir; gönderim hata verirse soket anında kapatılır. */
    private void startKeepalive() {
        Thread k = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(10000);
                } catch (InterruptedException e) {
                    return;
                }
                WebSocket w = wsRef.get();
                if (w != null) {
                    try {
                        w.sendText(Msg.object("type", "keepalive", "from", "agent"), true);
                    } catch (Exception e) {
                        try { w.abort(); } catch (Exception ignored) {}
                        wsRef.set(null);
                        scheduleRetry();
                    }
                }
            }
        }, "pfhae-keepalive");
        k.setDaemon(true);
        k.start();
    }

    /** Zombie soket / donma koruması: Bağlantı kurulmuşken 25 sn boyunca sunucudan
     *  hiçbir bayt/mesaj alınmadıysa soket zombie kalmış demektir — hemen abort edip
     *  sıfır gecikmeyle yeniden bağlanırız. (2 saatlik TCP beklemesini engeller). */
    private void startConnectionGuard() {
        Thread g = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
                long now = System.currentTimeMillis();
                if (wsRef.get() != null && lastRxMs != 0 && (now - lastRxMs > 25000)) {
                    ui.append("Sunucu yanıt vermiyor (zombie bağlantı) — bağlantı anında yenileniyor...");
                    resetRetryDelay();
                    try {
                        WebSocket w = wsRef.get();
                        if (w != null) w.abort();
                    } catch (Exception ignored) {
                    }
                    wsRef.set(null);
                    scheduleRetry();
                }
            }
        }, "pfhae-wsguard");
        g.setDaemon(true);
        g.start();
    }

    private boolean hasArg(String flag) {
        for (String a : programArgs) {
            if (flag.equals(a)) return true;
        }
        return false;
    }

    /** Başlangıçtaki yönetici göstergeci bağlamı kaldırıldı; yükseltme --elevate ile yapılır. */

    public Path getSandbox() {
        return sandbox;
    }

    public boolean isApproved() {
        return approved;
    }

    public void append(String line) {
        ui.append(line);
    }

    public void send(String text) {
        WebSocket ws = wsRef.get();
        if (ws != null) ws.sendText(text, true);
    }

    /** Agent->panel uygulama mesajı: E2E aktifse şifrelenip "e_app" sarmalına çevrilir. */
    private void sendApp(String innerText) {
        if (e2eActive && e2eKey != null) {
            send(Msg.object("type", "e_app", "from", "agent", "to", "panel",
                    "seq", e2eSeq++, "data", E2E.encrypt(e2eKey, innerText)));
        } else {
            send(innerText);
        }
    }
    private long e2eSeq = 0;

    /** Onay sonucunu sunucuya iletir. */
    public void answerApproval(boolean ok) {
        approved = ok;
        send(Msg.object(
                "type", "approval_response",
                "ver", 1,
                "from", "agent",
                "to", "panel",
                "approved", ok,
                "session", id));
        ui.notify(ok ? "Şifre doğrulandı — kontrol arayüze devredildi." : "Şifre eşleşmedi — kontrol kapalı.");
    }

    public void connect() {
        String eff = url;
        if (url.startsWith("http://")) eff = "ws://" + url.substring(7);
        else if (url.startsWith("https://")) eff = "wss://" + url.substring(8);
        try {
            HttpClient.Builder hb = HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(6));
            if (WssTrust.isLocalWss(eff)) {
                hb.sslContext(WssTrust.context());
            }
            HttpClient client = hb.build();
            Listener listener = new Listener();
            WebSocket ws = client.newWebSocketBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(6))
                    .buildAsync(URI.create(eff), listener)
                    .join();
            wsRef.set(ws);
            lastRxMs = System.currentTimeMillis();
        } catch (Throwable t) {
            ui.append("Bağlantı kurulamadı: " + t.getMessage());
            scheduleRetry();
        }
    }

    /** Makine (bilgisayar) adı. */
    private static String hostName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return System.getenv("COMPUTERNAME") == null ? "?" : System.getenv("COMPUTERNAME");
        }
    }

    /** Yerel (LAN, IPv4, loopback değil) IP adreslerini virgülle birleştirir. */
    private static String lanIPs() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            var nets = java.net.NetworkInterface.getNetworkInterfaces();
            while (nets.hasMoreElements()) {
                var net = nets.nextElement();
                var addrs = net.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    var a = addrs.nextElement();
                    if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out.isEmpty() ? "?" : String.join(", ", out);
    }

    /** Yeniden bağlanma gecikmesi (backoff) — ağ değişimi / uyanma / başarılı
     *  handshake sonrası sıfırlanır, böylece agent eski (büyümüş) gecikmeye takılıp
     *  saatlerce beklemez. Varsayılan üst sınır 10 sn'dir. */
    private volatile int retryDelayMs = 2000;

    private void resetRetryDelay() {
        retryDelayMs = 1500;
        // Uyuyan retry döngüsünü anında uyandır (beklemeyi sıfırlar).
        synchronized (retryLock) { retryLock.notifyAll(); }
    }

    /** Bağlantı yoksa geri çekmeli (backoff) sürekli yeniden dener — çevrimdışı
     *  açılışta da çıkmaz, internet gelene kadar bekler. Tek döngü (birikme yok).
     *  delay resetRetryDelay()/ağ izleyicisi tarafından sıfırlanınca anında
     *  yeniden dener; böylece ağ değişiminde/es kleminde beklemez. */
    private void scheduleRetry() {
        synchronized (retryLock) {
            if (retryLoopRunning) return;
            retryLoopRunning = true;
        }
        new Thread(() -> {
            int delay = retryDelayMs;
            try {
                while (true) {
                    long until = System.currentTimeMillis() + delay;
                    try {
                        // Hem süreli hem ağ-sıfırlamasından anında uyanabilen bekleme.
                        synchronized (retryLock) {
                            long remain = Math.max(0, until - System.currentTimeMillis());
                            if (remain > 0) retryLock.wait(remain);
                        }
                    } catch (InterruptedException ignored) {
                        break;
                    }
                    if (wsRef.get() != null) break;
                    // Ağ değiştiyse gecikme zaten sıfırlanmış olabilir; güncelle.
                    delay = retryDelayMs;
                    ui.append("Bağlantı yok — " + (delay / 1000) + " sn sonra yeniden deneniyor...");
                    connect();
                    // connect başarısızsa doğrudan döner; büyüyen gecikme kullan (üst sınır 10 sn).
                    delay = Math.min(Math.max(delay * 2, retryDelayMs), 10000);
                    retryDelayMs = delay;
                }
            } finally {
                synchronized (retryLock) {
                    retryLoopRunning = false;
                }
            }
        }, "pfhae-retry").start();
    }

    /** Ağ değişimini ve uyku/uyanma olaylarını izler. Değişiklik görünce ölü
     *  bağlantıyı koparır ve retry gecikmesini sıfırlar — agent saatlerce
     *  beklemek yerine anında yeniden bağlanır. */
    private void startNetworkWatcher() {
        Thread nw = new Thread(() -> {
            java.util.List<String> last = null;
            long lastUptime = System.nanoTime();
            long lastStable = System.currentTimeMillis();
            while (true) {
                try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
                try {
                    // 1) Ağ arayüzleri ve IP listesi değişti mi?
                    java.util.List<String> sig = new java.util.ArrayList<>();
                    var nets = java.net.NetworkInterface.getNetworkInterfaces();
                    while (nets.hasMoreElements()) {
                        var net = nets.nextElement();
                        if (!net.isUp()) continue;
                        var addrs = net.getInetAddresses();
                        while (addrs.hasMoreElements()) {
                            var a = addrs.nextElement();
                            if (!a.isLoopbackAddress()) {
                                sig.add(net.getName() + "=" + a.getHostAddress());
                            }
                        }
                    }
                    java.util.Collections.sort(sig);
                    boolean mismatch = (last != null && !sig.equals(last));
                    if (mismatch && !last.isEmpty()) {
                        ui.append("Ağ arayüzü/IP değişti (" + sig.size() + " aktif IP) — bağlantı hemen yenileniyor...");
                        resetRetryDelay();
                        WebSocket w = wsRef.get();
                        if (w != null) {
                            try { w.abort(); } catch (Exception ignored) {}
                            wsRef.set(null);
                        }
                        scheduleRetry();
                    }
                    last = new java.util.ArrayList<>(sig);

                    // 2) Laptop uyku/uyanma algılama:
                    //    Sistem uyuduğunda nanoTime duraklar veya wall-clock ileri fırlar.
                    //    Fark görünce ölü soketi kopar ve anında yeniden bağlan.
                    long nowNanos = System.nanoTime();
                    long nowMs = System.currentTimeMillis();
                    if (lastUptime != 0) {
                        long nanoDelta = (nowNanos - lastUptime) / 1_000_000L;
                        long realDelta = nowMs - lastStable;
                        if (realDelta > 20_000 && realDelta - nanoDelta > 5_000) {
                            ui.append("Sistem uykudan uyandı — bağlantı hemen yenileniyor...");
                            resetRetryDelay();
                            WebSocket w = wsRef.get();
                            if (w != null) {
                                try { w.abort(); } catch (Exception ignored) {}
                                wsRef.set(null);
                            }
                            scheduleRetry();
                            lastStable = nowMs;
                        }
                    }
                    lastUptime = nowNanos;
                    if (lastStable < nowMs - 30_000) lastStable = nowMs;
                } catch (Exception ignored) {}
            }
        }, "pfhae-netwatch");
        nw.setDaemon(true);
        nw.start();
    }

    private final class Listener implements WebSocket.Listener {
        @Override
        public void onOpen(WebSocket webSocket) {
            lastRxMs = System.currentTimeMillis();
            webSocket.sendText(Msg.object(
                    "type", "handshake",
                    "ver", 1,
                    "from", "agent",
                    "role", "agent",
                    "id", id,
                    "token", token,
                    "group", group,
                    "host", hostName(),
                    "ip", lanIPs(),
                    "acct", acctToken != null ? acctToken : "",
                    "owner", acctOwner != null ? acctOwner : ""), true);
            WebSocket.Listener.super.onOpen(webSocket);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            lastRxMs = System.currentTimeMillis();
            if (last) dispatch(data.toString());
            return WebSocket.Listener.super.onText(webSocket, data, last);
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, java.nio.ByteBuffer message) {
            lastRxMs = System.currentTimeMillis();
            return WebSocket.Listener.super.onPing(webSocket, message);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            ui.append("Bağlantı hatası: " + error.getMessage());
            scheduleRetry();
            WebSocket.Listener.super.onError(webSocket, error);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            approved = false;
            authed = false;
            live = false;
            audio = false;
            audioStream.stop();
            e2eActive = false;
            e2eKey = null;
            wsRef.set(null);
            lastRxMs = 0;
            ui.append("Bağlantı kapandı — onay sıfırlandı. Yeniden bağlanılıyor...");
            WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
            scheduleRetry();
            return null;
        }
    }

    private void dispatch(String text) {
        Map<String, String> m = Msg.parse(text);
        String type = Msg.get(m, "type", "");
        if ("e_app".equals(type) && e2eKey != null) {
            String inner = E2E.decrypt(e2eKey, Msg.get(m, "data", ""));
            if (inner == null) { ui.append("E2E çözülemedi (paket reddedildi)."); return; }
            dispatch(inner);
            return;
        }
        switch (type) {
            case "handshake_ok" -> {
                authed = true;
                resetRetryDelay();
                ui.append("Handshake başarılı. Panel şifresi bekleniyor.");
            }
            case "handshake_denied" -> ui.append("Bağlantı reddedildi (versiyon/sunucu).");
            case "agent_handover" -> {
                String msg = Msg.get(m, "message", "");
                String owner = Msg.get(m, "owner", "");
                String isPub = Msg.get(m, "is_public", "0");
                ui.append("🔔 Sunucu Bildirimi: " + (msg.isEmpty() ? "Yeni sahiplik devralındı." : msg));
                if ("1".equals(isPub) || "everyone".equalsIgnoreCase(owner)) {
                    ui.append("Agent artık herkese açık (everyone) modunda.");
                } else if (!owner.isEmpty()) {
                    this.acctOwner = owner;
                    ui.append("Agent sahibi güncellendi: " + owner);
                }
            }
            case "keepalive" -> {
            }
            case "notify" -> ui.append("[notify] " + Msg.get(m, "message", ""));
            case "account_bind" -> { /* Faz 4: sunucu rölede zaten hesaba bağlar; agent sessiz onaylar. */ }
            case "e_hello" -> handleE2eHello(m);
            case "e_auth" -> handleE2eAuth(m);
            case "approval_request" -> handleApprovalRequest(m);
            case "cmd" -> handleCmd(m);
            case "file_put" -> handleFilePut(m);
            case "file_get" -> handleFileGet(m);
            case "screen_get" -> handleScreenGet();
            case "monitor_list" -> handleMonitorList();
            case "monitor_set" -> handleMonitorSet(m);
            case "audio_start" -> handleAudioStart(m);
            case "audio_stop" -> handleAudioStop();
            case "live_start" -> handleLiveStart(m);
            case "live_adjust" -> handleLiveAdjust(m);
            case "live_throttle" -> handleLiveThrottle(m);
            case "live_stop" -> handleLiveStop();
            case "piano_note" -> handlePianoNote(m);
            case "midi_play" -> handleMidiPlay(m);
            case "midi_stop" -> handleMidiStop();
            case "mouse_move" -> handleMouseMove(m);
            case "mouse_click" -> handleMouseClick(m);
            case "mouse_press" -> handleMousePress(m);
            case "mouse_release" -> handleMouseRelease(m);
            case "mouse_wheel" -> handleMouseWheel(m);
            case "key_type" -> handleKeyType(m);
            case "key_press" -> handleKeyPress(m);
            case "fs_root" -> handleFsRoots();
            case "fs_list" -> handleFsList(m);
            case "proc_list" -> handleProcList();
            case "proc_kill" -> handleProcKill(m);
            case "device_list" -> handleDeviceList();
            case "device_set" -> handleDeviceSet(m);
            case "fs_places" -> handleFsPlaces();
            case "fs_delete" -> handleFsDelete(m);
            case "fs_mkdir" -> handleFsMkdir(m);
            case "cam_list" -> handleCamList();
            case "cam_start" -> handleCamStart(m);
            case "cam_stop" -> handleCamStop();
            case "cam_photo" -> handleCamPhoto(m);
            case "admin_elevate" -> handleAdminElevate(m);
            case "file_pull" -> handleFilePull(m);
            case "terminal_open" -> handleTerminalOpen(m);
            case "terminal_input" -> handleTerminalInput(m);
            case "terminal_close" -> handleTerminalClose(m);
            case "agent_scan" -> handleAgentScan();
            case "agent_kill" -> handleAgentKill(m);
            default -> ui.append("[msg] " + text);
        }
    }

    // ---------- E2E el sıkışması (şifre sunucudan geçmeden doğrulanır) ----------

    private void handleE2eHello(Map<String, String> m) {
        e2ePNonce = Msg.get(m, "pnonce", "");
        e2eANonce = E2E.nonce();
        send(Msg.object("type", "e_hello_r", "from", "agent", "to", "panel",
                "anonce", e2eANonce, "admin", isElevated() ? "true" : "false"));
        ui.append("E2E el sıkışması başladı (parola doğrulaması).");
    }

    private void handleE2eAuth(Map<String, String> m) {
        String pnonce = Msg.get(m, "pnonce", "");
        String proof = Msg.get(m, "proof", "");
        e2ePNonce = pnonce;
        if (e2eANonce == null || e2eANonce.isEmpty()) e2eANonce = E2E.nonce();
        byte[] key = E2E.deriveKey(pass, pnonce, e2eANonce);
        String expect = E2E.proof(key, "panel", pnonce, e2eANonce);
        boolean ok = !expect.isEmpty() && constantTimeEquals(expect, proof);
        // Yönetici agent: panel şifre istemeden de açabilir (boş şifre yolu).
        if (!ok && isElevated()) {
            byte[] k0 = E2E.deriveKey("", pnonce, e2eANonce);
            String e0 = E2E.proof(k0, "panel", pnonce, e2eANonce);
            if (!e0.isEmpty() && constantTimeEquals(e0, proof)) {
                key = k0;
                ok = true;
            }
        }
        if (ok) {
            e2eKey = key;
            e2eActive = true;
            approved = true;
            ui.append("E2E kimlik doğrulandı — kontrol açıldı (şifre sunucudan geçilmedi).");
            send(Msg.object("type", "e_auth_ok", "from", "agent", "to", "panel",
                    "approved", "true", "proof", E2E.proof(key, "agent", pnonce, e2eANonce)));
            selfElevateAfterApproval();
        } else {
            ui.append("E2E şifre doğrulaması başarısız — reddedildi.");
            send(Msg.object("type", "e_auth_ok", "from", "agent", "to", "panel", "approved", "false"));
        }
    }

    /** Panelden gelen şifreyi doğrular; eşleşirse kontrolü açar. */
    private void handleApprovalRequest(Map<String, String> m) {
        if (autoApprove) {
            ui.append("[auto-approve] onay verildi.");
            answerApproval(true);
            return;
        }
        // Faz 2 güvenliği: erişim şifresi düz metin ağ üzerinden asla kabul edilmez.
        // Onay yalnızca E2E el sıkışmasındaki HMAC kanıtı ile açılır (e_hello/e_auth).
        ui.append("Düz 'approval_request' reddedildi — şifre doğrulaması E2E (e_hello/e_auth) ile yapılır.");
        answerApproval(false);
    }

    /** agent.json içindeki güncel "pass" değeri (şifreli ise çözülür). */
    private static String readConfiguredPass() {
        try {
            String p = CryptoUtil.decode(readSidecarConfig().get("pass"));
            return (p == null || p.isBlank()) ? "" : p.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void handleCmd(Map<String, String> m) {
        String cmd = Msg.get(m, "cmd", "");
        if (!approved) {
            sendApp(Msg.object("type", "cmd_result", "from", "agent", "to", "panel",
                    "ok", false, "output", "Onay yok — önce şifre ile erişim açılmalı."));
            return;
        }
        ui.append("Komut: " + cmd);
        try {
            ProcessBuilder pb = new ProcessBuilder("cmd.exe", "/c", cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            boolean done = p.waitFor(15, TimeUnit.SECONDS);
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!done) {
                p.destroyForcibly();
                out += "\n[zaman aşımı — süreç zorla kapatıldı]";
            }
            sendApp(Msg.object("type", "cmd_result", "from", "agent", "to", "panel",
                    "ok", true, "cmd", cmd, "exit", p.exitValue(), "output", out));
        } catch (Exception e) {
            sendApp(Msg.object("type", "cmd_result", "from", "agent", "to", "panel",
                    "ok", false, "output", String.valueOf(e)));
        }
    }

    private void handleFilePut(Map<String, String> m) {
        String name = sanitize(Msg.get(m, "name", "file.bin"));
        String dest = Msg.get(m, "dest", "").trim();
        if (!approved) {
            sendApp(Msg.object("type", "file_ack", "from", "agent", "to", "panel",
                    "ok", false, "error", "Onay yok — önce şifre ile erişim açılmalı."));
            return;
        }
        try {
            byte[] data = Base64.getDecoder().decode(Msg.get(m, "data", ""));
            Path target;
            if (!dest.isEmpty()) {
                target = Paths.get(dest).resolve(name).normalize();
            } else {
                target = sandbox.resolve(name).normalize();
            }
            Files.createDirectories(target.getParent());
            Files.write(target, data);
            ui.append("Dosya alındı: " + target.toAbsolutePath() + " (" + data.length + " bayt)");
            sendApp(Msg.object("type", "file_ack", "from", "agent", "to", "panel",
                    "ok", true, "name", name, "size", data.length, "path", target.toAbsolutePath().toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "file_ack", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    private void handleFileGet(Map<String, String> m) {
        String name = sanitize(Msg.get(m, "name", ""));
        if (!approved) {
            sendApp(Msg.object("type", "file_data", "from", "agent", "to", "panel",
                    "ok", false, "error", "Onay yok — önce şifre ile erişim açılmalı."));
            return;
        }
        Path target = sandbox.resolve(name).normalize();
        if (!Files.exists(target)) {
            sendApp(Msg.object("type", "file_data", "from", "agent", "to", "panel",
                    "ok", false, "error", "Dosya yok: " + name));
            return;
        }
        try {
            byte[] data = Files.readAllBytes(target);
            if (data.length > 20 * 1024 * 1024) {
                sendApp(Msg.object("type", "file_data", "from", "agent", "to", "panel",
                        "ok", false, "error", "Dosya 20MB sınırının üstünde."));
                return;
            }
            ui.append("Dosya gönderildi: " + name + " (" + data.length + " bayt)");
            sendApp(Msg.object("type", "file_data", "from", "agent", "to", "panel",
                    "ok", true, "name", name, "size", data.length,
                    "data", Base64.getEncoder().encodeToString(data)));
        } catch (Exception e) {
            sendApp(Msg.object("type", "file_data", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    // ---------- Faz 2.5: uzak dosya çekme (tam yol; klasör zip) ----------

    private static final int PULL_CHUNK = 1_400_000;

    private void handleFilePull(Map<String, String> m) {
        if (!requireControl("file_pull")) return;
        String name = Msg.get(m, "name", "");
        if (name.isEmpty()) {
            ackPullMsg(false, "error", "yol boş");
            return;
        }
        Path src = null;
        boolean isDir = false;
        try {
            src = Paths.get(name).normalize();
            if (!Files.exists(src)) {
                ackPullMsg(false, "error", "Yok: " + name);
                return;
            }
            isDir = Files.isDirectory(src);
            Path f = src;
            if (isDir) f = zipTree(src);
            long size = Files.size(f);
            if (size > 60L * 1024 * 1024) {
                if (isDir) Files.deleteIfExists(f);
                ackPullMsg(false, "error", "60MB üstü — çekilmedi: " + name);
                return;
            }
            byte[] data = Files.readAllBytes(f);
            if (isDir) Files.deleteIfExists(f);
            sendApp(Msg.object("type", "file_pull_ack", "from", "agent", "to", "panel",
                    "ok", true, "name", name, "leaf", new File(name).getName(),
                    "total", data.length, "isdir", isDir ? "1" : "0"));
            int count = (int) Math.ceil((double) data.length / PULL_CHUNK);
            if (count < 1) count = 1;
            for (int idx = 0; idx < count; idx++) {
                int off = idx * PULL_CHUNK;
                int end = Math.min(data.length, off + PULL_CHUNK);
                String b64 = Base64.getEncoder()
                        .encodeToString(Arrays.copyOfRange(data, off, end));
                sendApp(Msg.object("type", "file_pull_chunk", "from", "agent", "to", "panel",
                        "name", name, "idx", idx, "count", count, "data", b64));
            }
        } catch (Exception e) {
            if (isDir && src != null) {
                try { Files.deleteIfExists(src); } catch (Exception ignored) {}
            }
            ackPullMsg(false, "error", String.valueOf(e));
        }
    }

    private void ackPullMsg(boolean ok, String key, String val) {
        sendApp(Msg.object("type", "file_pull_ack", "from", "agent", "to", "panel",
                "ok", ok, key, val));
    }

    /** Klasörü geçici bir .zip'e kapatır; yolu döndürür. */
    private static Path zipTree(Path dir) throws Exception {
        Path zip = Files.createTempFile("pfhae_pull_", ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(
                new BufferedOutputStream(Files.newOutputStream(zip)))) {
            java.util.Iterator<Path> it;
            try (java.util.stream.Stream<Path> s = Files.walk(dir)) {
                it = s.filter(p -> !p.equals(dir)).iterator();
                while (it.hasNext()) {
                    Path p = it.next();
                    String rel = dir.relativize(p).toString().replace('\\', '/');
                    if (Files.isDirectory(p)) {
                        zos.putNextEntry(new ZipEntry(rel + "/"));
                        zos.closeEntry();
                    } else {
                        zos.putNextEntry(new ZipEntry(rel));
                        Files.copy(p, zos);
                        zos.closeEntry();
                    }
                }
            }
        }
        return zip;
    }

    private boolean requireControl(String action) {
        if (approved) return true;
        sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                "ok", false, "action", action, "error", "Onay yok — önce şifre ile erişim açılmalı."));
        return false;
    }

    private void handleAudioStart(Map<String, String> m) {
        if (!requireControl("audio_start")) return;
        String source = Msg.get(m, "source", "mic");
        if (audio) {
            // zaten çalışıyor: kaynağı değiştirmek isteniyorsa kapatıp yeniyle aç
            if (source.equals(audioSource)) return;
            handleAudioStop();
        }
        if (!audioStream.start(source)) {
            sendApp(Msg.object("type", "audio_ack", "from", "agent", "to", "panel",
                    "ok", false, "error", "Ses aygıtı bulunamadı (" + source + ")."));
            return;
        }
        audio = true;
        audioSource = source;
        audioThread = new Thread(this::audioLoop, "pfhae-audio");
        audioThread.setDaemon(true);
        audioThread.start();
        ui.append("Ses yayını başladı (" + source + ", 16kHz mono PCM).");
        sendApp(Msg.object("type", "audio_ack", "from", "agent", "to", "panel",
                "ok", true, "state", "on", "rate", 16000, "ch", 1, "source", source));
    }

    private void handleAudioStop() {
        audio = false;
        audioStream.stop();
        if (audioThread != null) {
            try {
                audioThread.join(300);
            } catch (InterruptedException ignored) {
            }
            audioThread = null;
        }
        ui.append("Ses yayını durduruldu.");
        sendApp(Msg.object("type", "audio_ack", "from", "agent", "to", "panel",
                "ok", true, "state", "off"));
    }

    private void audioLoop() {
        while (audio) {
            try {
                byte[] chunk = audioStream.readChunk();
                if (chunk == null) continue;
                sendApp(Msg.object("type", "audio_data", "from", "agent", "to", "panel",
                        "ok", true, "rate", 16000, "ch", 1, "source", audioSource,
                        "data", Base64.getEncoder().encodeToString(chunk)));
            } catch (Exception e) {
                if (audio) {
                    ui.append("ses parçası hatası: " + e.getMessage());
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }
    }

    private void handleMonitorList() {
        if (!requireControl("monitor_list")) return;
        int n = InputController.screenCount();
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) names.add(i + "|" + InputController.screenName(i));
        sendApp(Msg.object("type", "monitor_list_r", "from", "agent", "to", "panel",
                "ok", true, "count", n, "current", monitorIndex,
                "headless", InputController.isHeadless(),
                "monitors", String.join(";", names)));
    }

    private void handleMonitorSet(Map<String, String> m) {
        if (!requireControl("monitor_set")) return;
        int idx = clampInt(Msg.get(m, "monitor", "0"), 0, InputController.screenCount() - 1);
        monitorIndex = idx;
        ui.append("Monitör seçildi: " + idx + " — " + InputController.screenName(idx));
        sendApp(Msg.object("type", "monitor_set_r", "from", "agent", "to", "panel",
                "ok", true, "monitor", idx, "name", InputController.screenName(idx)));
    }

    private void handleScreenGet() {
        if (!requireControl("screen_get")) return;
        try {
            InputController.Shot shot = input.screenshot(monitorIndex, InputController.monitorWidth(monitorIndex), 0.72f);
            sendApp(Msg.object("type", "screen_data", "from", "agent", "to", "panel",
                    "ok", true, "sw", InputController.monitorWidth(monitorIndex), "sh", InputController.monitorHeight(monitorIndex),
                    "monitor", monitorIndex, "blank", shot.blank, "headless", java.awt.GraphicsEnvironment.isHeadless(),
                    "mx", cursorX(), "my", cursorY(), "data", shot.b64));
        } catch (Exception e) {
            ui.append("ekran alınamadı: " + e.getMessage());
            sendApp(Msg.object("type", "screen_data", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    // ---------- canlı yayın (frame gönderen thread) ----------

    private volatile int liveFps = 24;
    private volatile int liveMaxW = 1920;
    private volatile float liveQuality = 0.6f;
    // 8c: sunucu yükü tabanlı kısma — temel (kullanıcı) değerler ile geçici kısma.
    private volatile int baseLiveFps = 24;
    private volatile int baseLiveMaxW = 1920;
    private volatile float baseLiveQuality = 0.6f;
    private volatile long throttleUntil = 0;

    private void handleLiveStart(Map<String, String> m) {
        if (!requireControl("live_start")) return;
        if (live) return;
        liveFps = clampInt(Msg.get(m, "fps", String.valueOf(liveFps)), 5, 60);
        liveMaxW = clampInt(Msg.get(m, "maxW", String.valueOf(liveMaxW)), 80, 2560);
        liveQuality = clampFloat(Msg.get(m, "quality", String.valueOf(liveQuality)), 0.05f, 0.95f);
        baseLiveFps = liveFps;
        baseLiveMaxW = liveMaxW;
        baseLiveQuality = liveQuality;
        live = true;
        liveAdaptW = liveMaxW;
        liveAdaptQuality = liveQuality;
        liveThread = new Thread(this::liveLoop, "pfhae-live");
        liveThread.setDaemon(true);
        liveThread.start();
        ui.append("Canlı yayın başladı: " + liveFps + "fps, maxW=" + liveMaxW);
    }

    /** Canlı yayın sürerken fps/kalite/maxW ayarını anında değiştirir. */
    private void handleLiveAdjust(Map<String, String> m) {
        if (!requireControl("live_adjust")) return;
        synchronized (this) {
            liveFps = clampInt(Msg.get(m, "fps", String.valueOf(liveFps)), 5, 60);
            liveMaxW = clampInt(Msg.get(m, "maxW", String.valueOf(liveMaxW)), 80, 2560);
            liveQuality = clampFloat(Msg.get(m, "quality", String.valueOf(liveQuality)), 0.05f, 0.95f);
            baseLiveFps = liveFps;
            baseLiveMaxW = liveMaxW;
            baseLiveQuality = liveQuality;
            liveAdaptW = liveMaxW;
            liveAdaptQuality = liveQuality;
        }
        sendApp(Msg.object("type", "live_adjust_ack", "from", "agent", "to", "panel",
                "ok", true, "fps", liveFps, "maxW", liveMaxW, "quality", liveQuality));
        ui.append("Canlı ayar: " + liveFps + "fps, maxW=" + liveMaxW + ", kalite=" + liveQuality);
    }

    /** Sunucu yükü düşükken röle sunucusunun emri: geçici olarak fps/kaliteyi kıs. */
    private void handleLiveThrottle(Map<String, String> m) {
        boolean active = !"0".equals(Msg.get(m, "active", "0"));
        synchronized (this) {
            if (active && live) {
                throttleUntil = System.currentTimeMillis() + 15000; // 15 sn kıs
                int tfps = clampInt(Msg.get(m, "fps", String.valueOf(liveFps)), 5, 60);
                float tq = clampFloat(Msg.get(m, "quality", String.valueOf(liveQuality)), 0.05f, 0.95f);
                liveFps = Math.min(liveFps, tfps);
                liveQuality = Math.min(liveQuality, tq);
                liveAdaptW = liveMaxW;
                liveAdaptQuality = liveQuality;
            } else if (!live) {
                // canlı değilken dahi kısmayı anında sıfırla ki sıradaki akış temiz başlasın
                liveFps = baseLiveFps;
                liveQuality = baseLiveQuality;
                throttleUntil = 0;
            }
        }
    }

    private volatile int liveAdaptW = 0;
    private volatile float liveAdaptQuality = 0f;

    private void liveLoop() {
        synchronized (this) {
            liveAdaptW = liveMaxW;
            liveAdaptQuality = liveQuality;
        }
        while (live) {
            int fps;
            int maxW;
            float quality;
            synchronized (this) {
                // 8c: sunucu yükü düşünce kısma penceresi bittiyse temel değerlere dön.
                if (throttleUntil != 0 && System.currentTimeMillis() > throttleUntil) {
                    throttleUntil = 0;
                    liveFps = baseLiveFps;
                    liveMaxW = baseLiveMaxW;
                    liveQuality = baseLiveQuality;
                    liveAdaptW = liveMaxW;
                    liveAdaptQuality = liveQuality;
                }
                fps = liveFps;
                maxW = liveMaxW;
                quality = liveQuality;
            }
            long frameMs = 1000L / fps;
            if (liveAdaptW <= 0 || liveAdaptW > maxW) liveAdaptW = maxW;
            if (liveAdaptQuality <= 0) liveAdaptQuality = quality;
            int curMaxW = liveAdaptW;
            float curQuality = liveAdaptQuality;
            long t0 = System.currentTimeMillis();
            try {
                InputController.Shot shot = input.screenshotLive(monitorIndex, curMaxW, curQuality);
                int vivW = InputController.monitorWidth(monitorIndex);
                int vivH = InputController.monitorHeight(monitorIndex);
                if (InputController.isHeadless()) { vivW = 1280; vivH = 720; }
                sendApp(Msg.object("type", "screen_stream", "from", "agent", "to", "panel",
                        "ok", true, "sw", vivW, "sh", vivH,
                        "monitor", monitorIndex, "blank", shot.blank, "fps", fps,
                        "headless", InputController.isHeadless(),
                        "mx", cursorX(), "my", cursorY(), "data", shot.b64));
            } catch (Exception e) {
                if (live) ui.append("canlı kare hatası: " + e.getMessage());
            }
            long dt = System.currentTimeMillis() - t0;
            int floor = Math.max(80, maxW / 10);
            if (dt > frameMs) {
                if (curMaxW > floor) {
                    curMaxW = Math.max(floor, (int) (curMaxW * 0.75));
                } else if (curQuality > 0.05f) {
                    curQuality = Math.max(0.05f, curQuality * 0.7f);
                }
            } else if (dt < frameMs / 2 && curMaxW < maxW) {
                curMaxW = Math.min(maxW, (int) (curMaxW * 1.15));
                if (curQuality < quality) curQuality = Math.min(quality, curQuality * 1.1f);
            }
            liveAdaptW = curMaxW;
            liveAdaptQuality = curQuality;
            long wait = frameMs - dt;
            if (wait > 0) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException ie) {
                    break;
                }
            }
        }
    }

    private void handleLiveStop() {
        if (!live) return;
        live = false;
        if (liveThread != null) liveThread.interrupt();
        liveThread = null;
        boolean wasAudio = audio;
        audio = false;
        audioStream.stop();
        ui.append("Canlı yayın durduruldu.");
        sendApp(Msg.object("type", "live_stop_ack", "from", "agent", "to", "panel", "ok", true));
        if (wasAudio) {
            sendApp(Msg.object("type", "audio_ack", "from", "agent", "to", "panel",
                    "ok", true, "state", "off"));
        }
    }

    // ---------- piyano (karşı tarafta ses) ----------

    private void handlePianoNote(Map<String, String> m) {
        if (!requireControl("piano_note")) return;
        try {
            int note = clampInt(Msg.get(m, "note", "60"), 0, 127);
            int vel = clampInt(Msg.get(m, "vel", "90"), 0, 127);
            boolean on = !"false".equalsIgnoreCase(Msg.get(m, "on", "true"));
            piano.note(note, vel, on);
            sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                    "ok", true, "action", "piano_note", "detail", note + (on ? " ON" : " OFF")));
        } catch (Exception e) {
            sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                    "ok", false, "action", "piano_note", "error", String.valueOf(e)));
        }
    }

    private void handleMidiPlay(Map<String, String> m) {
        if (!requireControl("midi_play")) return;
        try {
            byte[] bytes = Base64.getDecoder().decode(Msg.get(m, "data", ""));
            String name = sanitize(Msg.get(m, "name", "song.mid"));
            Path target = sandbox.resolve(name).normalize();
            Files.write(target, bytes);
            piano.play(bytes);
            ui.append("MIDI çalınıyor: " + name);
            sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                    "ok", true, "action", "midi_play", "detail", name));
        } catch (Exception e) {
            sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                    "ok", false, "action", "midi_play", "error", String.valueOf(e)));
        }
    }

    private void handleMidiStop() {
        try {
            piano.stop();
            sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                    "ok", true, "action", "midi_stop", "detail", "durduruldu"));
        } catch (Exception e) {
            sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                    "ok", false, "action", "midi_stop", "error", String.valueOf(e)));
        }
    }

    private static int clampInt(String s, int min, int max) {
        try {
            int v = Integer.parseInt(s.trim());
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return min;
        }
    }

    private static float clampFloat(String s, float min, float max) {
        try {
            float v = Float.parseFloat(s.trim());
            return Math.max(min, Math.min(max, v));
        } catch (Exception e) {
            return min;
        }
    }

    private void handleMouseMove(Map<String, String> m) {
        if (!requireControl("mouse_move")) return;
        try {
            int x = Integer.parseInt(Msg.get(m, "x", "0"));
            int y = Integer.parseInt(Msg.get(m, "y", "0"));
            input.move(x, y);
            sendInputAck("mouse_move", true, "fare taşındı (" + x + "," + y + ")");
        } catch (Exception e) {
            sendInputAck("mouse_move", false, String.valueOf(e));
        }
    }

    private void handleMouseClick(Map<String, String> m) {
        if (!requireControl("mouse_click")) return;
        try {
            String button = Msg.get(m, "button", "left");
            boolean dbl = "true".equals(Msg.get(m, "double", "false"));
            input.click(button, dbl);
            sendInputAck("mouse_click", true, button + (dbl ? " çift tık" : " tık"));
        } catch (Exception e) {
            sendInputAck("mouse_click", false, String.valueOf(e));
        }
    }

    private void handleMousePress(Map<String, String> m) {
        if (!requireControl("mouse_press")) return;
        try {
            String button = Msg.get(m, "button", "left");
            input.press(button);
            sendInputAck("mouse_press", true, button + " basılı");
        } catch (Exception e) {
            sendInputAck("mouse_press", false, String.valueOf(e));
        }
    }

    private void handleMouseRelease(Map<String, String> m) {
        if (!requireControl("mouse_release")) return;
        try {
            String button = Msg.get(m, "button", "left");
            input.release(button);
            sendInputAck("mouse_release", true, button + " bırakıldı");
        } catch (Exception e) {
            sendInputAck("mouse_release", false, String.valueOf(e));
        }
    }

    private void handleMouseWheel(Map<String, String> m) {
        if (!requireControl("mouse_wheel")) return;
        try {
            int amount = Integer.parseInt(Msg.get(m, "amount", "0"));
            input.wheel(amount);
            sendInputAck("mouse_wheel", true, "tekerlek " + amount);
        } catch (Exception e) {
            sendInputAck("mouse_wheel", false, String.valueOf(e));
        }
    }

    private void handleKeyType(Map<String, String> m) {
        if (!requireControl("key_type")) return;
        try {
            String text = Msg.get(m, "text", "");
            input.type(text);
            sendInputAck("key_type", true, "yazıldı: " + text);
        } catch (Exception e) {
            sendInputAck("key_type", false, String.valueOf(e));
        }
    }

    private void handleKeyPress(Map<String, String> m) {
        if (!requireControl("key_press")) return;
        try {
            String key = Msg.get(m, "key", "");
            input.pressKeyName(key);
            sendInputAck("key_press", true, "tuş: " + key);
        } catch (Exception e) {
            sendInputAck("key_press", false, String.valueOf(e));
        }
    }

    private void sendInputAck(String action, boolean ok, String detail) {
        sendApp(Msg.object("type", "input_ack", "from", "agent", "to", "panel",
                "ok", ok, "action", action, "detail", detail));
    }

    // ---------- başlangıç komutu (.bat içeriği "startb64" veya metin "start") ----------

    private void launchStart() {
        if (!startB64.isBlank()) {
            try {
                byte[] data = batToCmdBytes(Base64.getDecoder().decode(startB64));
                Path bat = Paths.get(System.getProperty("user.dir", ".")).resolve("start.bat");
                Files.write(bat, data);
                launchStartCmd("start.bat");
                return;
            } catch (Exception e) {
                ui.append("start.bat yazılamadı: " + e.getMessage());
            }
        }
        if (!startCmd.isBlank()) launchStartCmd(startCmd);
    }

    /**
     * .bat baytlarını cmd'in çalıştırabileceği hale getirir.
     * UTF-16 (Unicode) kaydedilmiş bir .bat'ı cmd asla çalıştıramaz;
     * dosya oluşur ama hiçbir satır koşmaz. BOM'lu UTF-16'yı UTF-8'e çevirir.
     */
    private static byte[] batToCmdBytes(byte[] data) {
        if (data == null || data.length < 2) return data;
        boolean utf16Le = (data[0] == (byte) 0xFF && data[1] == (byte) 0xFE);
        boolean utf16Be = (data[0] == (byte) 0xFE && data[1] == (byte) 0xFF);
        if (!utf16Le && !utf16Be) return data;
        try {
            String text = new String(data, StandardCharsets.UTF_16);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            text = text.replace("\r\n", "\n").replace("\n", "\r\n");
            return text.getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            return data;
        }
    }

    private void launchStartCmd(String cmd) {
        try {
            // Agent arka planda (penceresiz) calistigi icin komut/start.bat kendi
            // ayri ve GORUNUR bir konsol penceresinde acilir; boylece calistigi belli olur.
            String dir = System.getProperty("user.dir", ".");
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "start", "PFHAE start",
                    "/D", dir, "cmd", "/c", cmd);
            pb.start();
            ui.append("Başlangıç komutu çalıştırıldı: " + cmd);
        } catch (Exception e) {
            ui.append("Başlangıç komutu başlatılamadı: " + e.getMessage());
        }
    }

    private int cursorX() {
        return cursorCoord(true);
    }

    private int cursorY() {
        return cursorCoord(false);
    }

    private int cursorCoord(boolean x) {
        try {
            java.awt.PointerInfo pi = java.awt.MouseInfo.getPointerInfo();
            if (pi == null) return -1;
            java.awt.Point p = pi.getLocation();
            return x ? p.x : p.y;
        } catch (Throwable t) {
            return -1;
        }
    }

    // ---------- interaktif terminal ----------

    private void handleTerminalOpen(Map<String, String> m) {
        String id = Msg.get(m, "id", "");
        String shell = Msg.get(m, "shell", "cmd");
        autostartLog("terminal_open alındı: id=" + id + " shell=" + shell + " approved=" + approved);
        if (!approved) {
            autostartLog("terminal_open RED: approved=false");
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", false, "id", id, "error", "Onay yok — önce şifre ile erişim açılmalı."));
            return;
        }
        if (id.isEmpty()) {
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", false, "id", "", "error", "id eksik"));
            return;
        }
        if (terminals.containsKey(id)) {
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", false, "id", id, "error", "oturum zaten açık"));
            return;
        }
        try {
            ProcessBuilder pb;
            if ("powershell".equalsIgnoreCase(shell)) {
                pb = new ProcessBuilder("powershell.exe", "-NoLogo", "-NoProfile",
                        "-ExecutionPolicy", "Bypass");
            } else {
                pb = new ProcessBuilder("cmd.exe");
            }
            pb.redirectErrorStream(false);
            pb.environment().put("TERM", "dumb");
            pb.environment().put("PFHAE_TERMINAL", "1");
            Process proc = pb.start();
            Thread stdoutThread = new Thread(() -> {
                byte[] buf = new byte[8192];
                try {
                    InputStream in = proc.getInputStream();
                    while (!Thread.currentThread().isInterrupted()) {
                        int n = in.read(buf);
                        if (n < 0) break;
                        String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                        sendApp(Msg.object("type", "terminal_output", "from", "agent", "to", "panel",
                                "id", id, "stream", "stdout", "data", chunk));
                    }
                } catch (Exception e) {
                    if (!terminals.containsKey(id)) return;
                } finally {
                    closeTerminalQuiet(id);
                }
            }, "term-stdout-" + id);
            stdoutThread.setDaemon(true);
            Thread stderrThread = new Thread(() -> {
                byte[] buf = new byte[8192];
                try {
                    InputStream in = proc.getErrorStream();
                    while (!Thread.currentThread().isInterrupted()) {
                        int n = in.read(buf);
                        if (n < 0) break;
                        String chunk = new String(buf, 0, n, StandardCharsets.UTF_8);
                        sendApp(Msg.object("type", "terminal_output", "from", "agent", "to", "panel",
                                "id", id, "stream", "stderr", "data", chunk));
                    }
                } catch (Exception e) {
                    if (!terminals.containsKey(id)) return;
                }
            }, "term-stderr-" + id);
            stderrThread.setDaemon(true);
            TermSession session = new TermSession(id, proc, stdoutThread);
            terminals.put(id, session);
            stdoutThread.start();
            stderrThread.start();
            boolean admin = isElevated();
            autostartLog("terminal_ack gönderiliyor: id=" + id + " ok=true admin=" + admin + " e2e=" + e2eActive);
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", true, "id", id, "shell", shell, "admin", admin));
            autostartLog("terminal_ack gönderildi: id=" + id);
        } catch (Exception e) {
            autostartLog("terminal_open hata: " + e);
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", false, "id", id, "error", String.valueOf(e)));
        }
    }

    private void handleTerminalInput(Map<String, String> m) {
        String id = Msg.get(m, "id", "");
        String data = Msg.get(m, "data", "");
        TermSession session = terminals.get(id);
        if (session == null || session.closed) {
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", false, "id", id, "error", "oturum bulunamadı"));
            return;
        }
        try {
            session.process.getOutputStream().write((data + "\r\n").getBytes(StandardCharsets.UTF_8));
            session.process.getOutputStream().flush();
        } catch (Exception e) {
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", false, "id", id, "error", "yazma hatası: " + e.getMessage()));
        }
    }

    private void handleTerminalClose(Map<String, String> m) {
        String id = Msg.get(m, "id", "");
        TermSession session = terminals.remove(id);
        if (session == null) {
            sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                    "ok", true, "id", id, "action", "close"));
            return;
        }
        session.closed = true;
        session.stdoutThread.interrupt();
        try { session.process.destroyForcibly(); } catch (Exception ignored) {}
        sendApp(Msg.object("type", "terminal_ack", "from", "agent", "to", "panel",
                "ok", true, "id", id, "action", "close"));
    }

    private void closeTerminalQuiet(String id) {
        TermSession session = terminals.remove(id);
        if (session == null) return;
        session.closed = true;
        try {
            boolean done = session.process.waitFor(3, TimeUnit.SECONDS);
            int exit = done ? session.process.exitValue() : -1;
            sendApp(Msg.object("type", "terminal_output", "from", "agent", "to", "panel",
                    "id", id, "stream", "system", "data", "\n[Oturum sonlandı — çıkış kodu: " + exit + "]"));
        } catch (Exception e) {
            sendApp(Msg.object("type", "terminal_output", "from", "agent", "to", "panel",
                    "id", id, "stream", "system", "data", "\n[Oturum sonlandı]"));
        }
    }

    // ---------- agent tarama ve imha ----------

    private void handleAgentScan() {
        if (!approved) {
            sendApp(Msg.object("type", "agent_scan_r", "from", "agent", "to", "panel",
                    "ok", false, "error", "Onay yok"));
            return;
        }
        try {
            long myPid = ProcessHandle.current().pid();
            String selfCmd = ProcessHandle.current().info().command().orElse("").toLowerCase();

            // PowerShell ile tüm processleri tara
            String psScript = "Get-Process | ForEach-Object { "
                    + "$p = $_; try { $cmd = $p.MainModule.FileName } catch { $cmd = $p.ProcessName + '.exe' }; "
                    + "$p.Id.ToString() + [char]9 + $p.ProcessName + [char]9 + $cmd + [char]9 + $p.StartTime.ToString('yyyy-MM-dd HH:mm:ss') }";
            String out = ps(psScript);

            StringBuilder sb = new StringBuilder();
            if (out != null && !out.isBlank()) {
                for (String line : out.split("\r?\n")) {
                    if (line.isBlank()) continue;
                    String[] parts = line.split("\t", -1);
                    if (parts.length < 4) continue;
                    String pid = parts[0].trim();
                    String procName = parts[1].trim();
                    String cmdPath = parts[2].trim().toLowerCase();
                    String startTime = parts[3].trim();

                    boolean isPfhae = false;
                    // EXE agent
                    if (cmdPath.contains("pfhae-agent") || cmdPath.contains("pfhae_panel")
                            || procName.toLowerCase().contains("pfhae")) {
                        isPfhae = true;
                    }
                    // Java agent: cmdPath contains pfhae AND it's java.exe
                    if (cmdPath.contains("pfhae") && (cmdPath.endsWith("java.exe") || cmdPath.endsWith("javaw.exe"))) {
                        isPfhae = true;
                    }
                    // Also check if parent is pfhae (cmd/spawned processes)
                    if (!isPfhae) continue;

                    boolean isSelf = pid.equals(String.valueOf(myPid));
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(pid).append("\t").append(procName).append("\t")
                      .append("user").append("\t").append(startTime).append("\t")
                      .append(isSelf ? "SELF" : "other").append("\t").append(cmdPath);
                }
            }
            sendApp(Msg.object("type", "agent_scan_r", "from", "agent", "to", "panel",
                    "ok", true, "lines", sb.toString(), "self_pid", String.valueOf(myPid)));
        } catch (Exception e) {
            sendApp(Msg.object("type", "agent_scan_r", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    private void handleAgentKill(Map<String, String> m) {
        if (!approved) {
            sendApp(Msg.object("type", "agent_kill_r", "from", "agent", "to", "panel",
                    "ok", false, "error", "Onay yok"));
            return;
        }
        String pids = Msg.get(m, "pids", "");
        StringBuilder results = new StringBuilder();
        long myPid = ProcessHandle.current().pid();
        for (String tok : pids.split(",")) {
            String pidStr = tok.trim();
            if (pidStr.isEmpty()) continue;
            try {
                int pid = Integer.parseInt(pidStr);
                if (pid == myPid) {
                    if (results.length() > 0) results.append("\n");
                    results.append(pid).append("\t").append("atlanıldı (kendim)");
                    continue;
                }
                // taskkill ile sonlandır
                ProcessBuilder pb = new ProcessBuilder("taskkill", "/PID", pidStr, "/F");
                pb.redirectErrorStream(true);
                Process p = pb.start();
                String killOut = readAll(p.getInputStream());
                p.waitFor();
                boolean alive = ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
                if (alive) {
                    if (results.length() > 0) results.append("\n");
                    results.append(pid).append("\tBAŞARISIZ: ").append(killOut.trim());
                } else {
                    if (results.length() > 0) results.append("\n");
                    results.append(pid).append("\t").append("sonlandırıldı");
                }
            } catch (Exception e) {
                if (results.length() > 0) results.append("\n");
                results.append(pidStr).append("\thata: ").append(e.getMessage());
            }
        }
        sendApp(Msg.object("type", "agent_kill_r", "from", "agent", "to", "panel",
                "ok", true, "results", results.toString()));
    }

    // ---------- uzak dosya sistemi (dizin-dizin tarayıcı) ----------

    private void handleFsRoots() {
        if (!requireControl("fs_list")) return;
        try {
            StringBuilder sb = new StringBuilder();
            for (File r : File.listRoots()) {
                if (sb.length() > 0) sb.append("\n");
                sb.append("D\t").append(r.getPath()).append("\t0\t").append(r.getPath());
            }
            sendApp(Msg.object("type", "fs_list_r", "from", "agent", "to", "panel",
                    "ok", true, "path", "", "parent", "", "entries", sb.toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "fs_list_r", "from", "agent", "to", "panel",
                    "ok", false, "path", "", "error", String.valueOf(e)));
        }
    }

    private void handleFsList(Map<String, String> m) {
        if (!requireControl("fs_list")) return;
        String p = Msg.get(m, "path", "");
        try {
            File dir = new File(p);
            File[] files = dir.listFiles();
            if (files == null) {
                sendApp(Msg.object("type", "fs_list_r", "from", "agent", "to", "panel",
                        "ok", false, "path", p, "error", "okunamıyor: " + p));
                return;
            }
            List<File> list = new ArrayList<>();
            for (File f : files) list.add(f);
            list.sort((a, b) -> {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            });
            StringBuilder sb = new StringBuilder();
            for (File f : list) {
                if (sb.length() > 0) sb.append("\n");
                sb.append(f.isDirectory() ? "D" : "F").append("\t")
                  .append(f.getName()).append("\t")
                  .append(f.isDirectory() ? 0 : f.length()).append("\t")
                  .append(f.getAbsolutePath());
            }
            File par = dir.getParentFile();
            sendApp(Msg.object("type", "fs_list_r", "from", "agent", "to", "panel",
                    "ok", true, "path", p, "parent", par == null ? "" : par.getAbsolutePath(),
                    "entries", sb.toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "fs_list_r", "from", "agent", "to", "panel",
                    "ok", false, "path", p, "error", String.valueOf(e)));
        }
    }

    private void handleFsDelete(Map<String, String> m) {
        if (!approved) {
            sendFsOpResult(false, Msg.get(m, "path", ""), "Onay yok — önce şifre ile erişim açılmalı.");
            return;
        }
        String path = Msg.get(m, "path", "");
        try {
            if (path.isBlank()) {
                sendFsOpResult(false, path, "boş yol");
                return;
            }
            File target = new File(path).getCanonicalFile();
            String tp = target.getAbsolutePath().toLowerCase();
            if (tp.equals("c:\\windows") || tp.equals("c:\\program files")
                    || tp.equals("c:\\program files (x86)") || tp.equals("c:\\")
                    || tp.equals("d:\\") || tp.equals("e:\\")
                    || tp.equals("c:\\windows\\system32")
                    || tp.equals("c:\\windows\\syswow64")) {
                sendFsOpResult(false, path, "sistem klasörü silinemez: " + path);
                return;
            }
            if (!target.exists()) {
                sendFsOpResult(false, path, "bulunamadı: " + path);
                return;
            }
            boolean deleted = false;
            String err = "";
            try {
                if (target.isDirectory()) {
                    deleteRecursive(target);
                    deleted = !target.exists();
                } else {
                    Files.deleteIfExists(target.toPath());
                    deleted = !target.exists();
                }
            } catch (Exception e1) {
                err = String.valueOf(e1);
            }
            if (!deleted) {
                try {
                    String psCmd = "Remove-Item -Path '"
                            + path.replace("'", "''") + "' -Recurse -Force -ErrorAction Stop";
                    String out = ps(psCmd);
                    deleted = !target.exists();
                    if (!deleted) err = out == null ? "PowerShell başarısız" : out.trim();
                } catch (Exception e2) {
                    err = "Java+PowerShell başarısız: " + e2.getMessage();
                }
            }
            if (deleted) {
                sendFsOpResult(true, path, null);
            } else {
                sendFsOpResult(false, path, "silemedi: " + (err.isEmpty() ? path : err));
            }
        } catch (Exception e) {
            sendFsOpResult(false, path, String.valueOf(e));
        }
    }

    private void deleteRecursive(File file) throws Exception {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        Files.deleteIfExists(file.toPath());
    }

    private void handleFsMkdir(Map<String, String> m) {
        if (!approved) {
            sendFsOpResult(false, Msg.get(m, "path", ""), "Onay yok — önce şifre ile erişim açılmalı.");
            return;
        }
        String path = Msg.get(m, "path", "");
        try {
            if (path.isBlank()) {
                sendFsOpResult(false, path, "boş yol");
                return;
            }
            File dir = new File(path);
            if (dir.exists()) {
                sendFsOpResult(false, path, "zaten mevcut: " + path);
                return;
            }
            boolean ok = dir.mkdirs();
            if (ok) {
                sendFsOpResult(true, path, null);
            } else {
                sendFsOpResult(false, path, "klasör oluşturulamadı: " + path);
            }
        } catch (Exception e) {
            sendFsOpResult(false, path, String.valueOf(e));
        }
    }

    private void sendFsOpResult(boolean ok, String path, String error) {
        if (error != null) {
            sendApp(Msg.object("type", "fs_op_r", "from", "agent", "to", "panel",
                    "ok", ok, "path", path, "error", error));
        } else {
            sendApp(Msg.object("type", "fs_op_r", "from", "agent", "to", "panel",
                    "ok", ok, "path", path));
        }
    }

    private void handleProcList() {
        if (!requireControl("proc_list")) return;
        try {
            String out = ps("Get-Process | Select-Object Id, ProcessName, @{N='MemMB';E={[math]::Round($_.WorkingSet64/1MB,1)}}, MainWindowTitle | "
                    + "ConvertTo-Json -Compress");
            StringBuilder sb = new StringBuilder();
            if (out != null && !out.isBlank()) {
                String json = out.trim();
                if (json.startsWith("[") && json.endsWith("]"))
                    json = json.substring(1, json.length() - 1);
                for (String obj : splitJsonObjects(json)) {
                    String id = j(obj, "Id");
                    String nm = j(obj, "ProcessName");
                    String mem = j(obj, "MemMB");
                    String title = j(obj, "MainWindowTitle");
                    if (id.isEmpty() || nm.isEmpty()) continue;
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(id).append("\t").append(nm).append("\t")
                      .append(mem).append("\t").append(title);
                }
            }
            sendApp(Msg.object("type", "proc_list", "from", "agent", "to", "panel",
                    "ok", true, "lines", sb.toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "proc_list", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    private void handleProcKill(Map<String, String> m) {
        if (!requireControl("proc_kill")) return;
        String pid = Msg.get(m, "pid", "");
        try {
            ProcessBuilder pb = new ProcessBuilder("taskkill", "/PID", pid, "/F");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            p.waitFor();
            sendInputAck("proc_kill", true, out.trim().isEmpty() ? "pid=" + pid + " sonlandırıldı" : out.trim());
        } catch (Exception e) {
            sendInputAck("proc_kill", false, String.valueOf(e));
        }
    }

    // ---------- aygıt yöneticisi ----------

    private void handleDeviceList() {
        if (!requireControl("device_list")) return;
        try {
            String out = ps("Get-PnpDevice | Where-Object { $_.Status -eq 'OK' } | "
                    + "ForEach-Object { $_.FriendlyName + [char]9 + $_.Class + [char]9 + $_.Status + [char]9 + $_.InstanceId }");
            StringBuilder sb = new StringBuilder();
            if (out != null) {
                for (String line : out.split("\r?\n")) {
                    if (line.isBlank()) continue;
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(line);
                }
            }
            sendApp(Msg.object("type", "device_list_r", "from", "agent", "to", "panel",
                    "ok", true, "lines", sb.toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "device_list_r", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    /** Aygıt eylemi: etkinleştir / devre dışı / yeniden başlat (yönetici yetkisi gerekebilir). */
    private void handleDeviceSet(Map<String, String> m) {
        if (!requireControl("device_set")) return;
        String inst = Msg.get(m, "instance", "");
        String action = Msg.get(m, "action", "");
        if (inst.isEmpty()) {
            sendInputAck("device_set", false, "instanceId eksik");
            return;
        }
        String safeInst = inst.replace("'", "''");
        String inner;
        switch (action) {
            case "disable" -> inner = "Disable-PnpDevice -InstanceId '" + safeInst + "' -Confirm:$false -ErrorAction Stop";
            case "enable" -> inner = "Enable-PnpDevice -InstanceId '" + safeInst + "' -Confirm:$false -ErrorAction Stop";
            case "restart" -> inner = "Disable-PnpDevice -InstanceId '" + safeInst + "' -Confirm:$false -ErrorAction Stop; "
                    + "Start-Sleep -Milliseconds 900; Enable-PnpDevice -InstanceId '" + safeInst + "' -Confirm:$false -ErrorAction Stop";
            default -> {
                sendInputAck("device_set", false, "geçersiz eylem: " + action);
                return;
            }
        }
        try {
            String script = "try { " + inner + "; 'device-set-ok' } catch { 'device-set-FAIL: ' + $_.Exception.Message }";
            String out = ps(script);
            boolean okS = out != null && out.contains("device-set-ok");
            String detail = okS ? "aygıt " + action + " tamam"
                    : "yapılamadı (yönetici yetkisi gerekebilir): " + (out == null ? "" : out.trim());
            sendInputAck("device_set", okS, detail);
        } catch (Exception e) {
            sendInputAck("device_set", false, String.valueOf(e));
        }
    }

    /** Sık kullanılan yerler: Masaüstü, Belgeler, İndirilenler, resim/müzik/video, Program Files, Windows. */
    private void handleFsPlaces() {
        if (!requireControl("fs_list")) return;
        try {
            String out = ps("$places = @(); "
                    + "foreach ($pair in @('Masaüstü;Desktop','Belgeler;MyDocuments','Resimler;MyPictures','Müzik;MyMusic','Videolar;MyVideos')) { "
                    + "$lab, $key = $pair.Split(';'); "
                    + "$p = [Environment]::GetFolderPath([Environment+SpecialFolder]::$key); "
                    + "if (($p -ne '') -and (Test-Path -LiteralPath $p)) { $places += ($lab + [char]9 + $p) } }; "
                    + "$dl = Join-Path $env:USERPROFILE 'Downloads'; "
                    + "if (Test-Path -LiteralPath $dl) { $places += ('İndirilenler' + [char]9 + $dl) }; "
                    + "if ($env:ProgramFiles) { $places += ('Program Files' + [char]9 + $env:ProgramFiles) }; "
                    + "if ($env:ProgramW6432) { $places += ('Program Files (x86)' + [char]9 + $env:ProgramW6432) }; "
                    + "if ($env:windir) { $places += ('Windows' + [char]9 + $env:windir) }; "
                    + "$places | Sort-Object -Unique");
            StringBuilder sb = new StringBuilder();
            if (out != null) {
                for (String line : out.split("\r?\n")) {
                    if (line.isBlank()) continue;
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(line);
                }
            }
            sendApp(Msg.object("type", "fs_places_r", "from", "agent", "to", "panel",
                    "ok", true, "places", sb.toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "fs_places_r", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    // ---------- uzak kamera (ffmpeg üzerinden) ----------

    private void handleCamList() {
        if (!requireControl("cam_list")) return;
        try {
            String out = ps("Get-PnpDevice | Where-Object { $_.Class -in @('Camera','Image') -and $_.Status -eq 'OK' } | "
                    + "Select-Object -ExpandProperty FriendlyName -Unique");
            StringBuilder sb = new StringBuilder();
            if (out != null) {
                for (String line : out.split("\r?\n")) {
                    if (line.isBlank()) continue;
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(line);
                }
            }
            sendApp(Msg.object("type", "cam_list_r", "from", "agent", "to", "panel",
                    "ok", true, "cameras", sb.toString()));
        } catch (Exception e) {
            sendApp(Msg.object("type", "cam_list_r", "from", "agent", "to", "panel",
                    "ok", false, "error", String.valueOf(e)));
        }
    }

    private static final Object CAM_LOCK = new Object();
    private static volatile boolean camThreaded = false;
    private static Thread camThread;

    private void handleCamStart(Map<String, String> m) {
        if (!requireControl("cam_start")) return;
        String name = Msg.get(m, "name", "");
        synchronized (CAM_LOCK) {
            if (camThread != null) return;
            camThreaded = true;
            camThread = new Thread(() -> cameraLoop(name), "pfhae-cam");
            camThread.setDaemon(true);
            camThread.start();
        }
        ui.append("Kamera akışı başladı: " + (name.isEmpty() ? "(ilk bulunan)" : name));
    }

    private void handleCamStop() {
        if (!requireControl("cam_stop")) return;
        synchronized (CAM_LOCK) {
            camThreaded = false;
            if (camThread != null) camThread.interrupt();
            camThread = null;
        }
        ui.append("Kamera akışı durduruldu.");
    }

    private void cameraLoop(String name) {
        while (camThreaded) {
            try {
                String jpeg = cameraFrame(name);
                if (jpeg == null || jpeg.isEmpty()) {
                    sendApp(Msg.object("type", "cam_stream", "from", "agent", "to", "panel",
                            "ok", false, "error", "kamera karesi alınamadı (ffmpeg gerekli): " + name));
                    synchronized (CAM_LOCK) { camThreaded = false; camThread = null; }
                    return;
                }
                sendApp(Msg.object("type", "cam_stream", "from", "agent", "to", "panel",
                        "ok", true, "name", name, "data", jpeg));
            } catch (Exception e) {
                if (camThreaded) {
                    sendApp(Msg.object("type", "cam_stream", "from", "agent", "to", "panel",
                            "ok", false, "error", String.valueOf(e)));
                }
            }
            try {
                Thread.sleep(800);
            } catch (InterruptedException ie) {
                break;
            }
        }
    }

    private void handleCamPhoto(Map<String, String> m) {
        if (!requireControl("cam_photo")) return;
        String name = Msg.get(m, "name", "");
        new Thread(() -> {
            try {
                String jpeg = cameraFrame(name);
                if (jpeg == null || jpeg.isEmpty()) {
                    sendApp(Msg.object("type", "cam_photo_r", "from", "agent", "to", "panel",
                            "ok", false, "error", "Fotoğraf çekilemedi (kamera meşgul veya erişilemedi)"));
                } else {
                    sendApp(Msg.object("type", "cam_photo_r", "from", "agent", "to", "panel",
                            "ok", true, "name", name, "data", jpeg));
                }
            } catch (Exception e) {
                sendApp(Msg.object("type", "cam_photo_r", "from", "agent", "to", "panel",
                        "ok", false, "error", String.valueOf(e)));
            }
        }, "pfhae-camphoto").start();
    }

    /** ffmpeg veya PowerShell ile tek JPEG kamera karesi alır. */
    private String cameraFrame(String name) {
        try {
            String dev = (name == null || name.isEmpty()) ? firstCameraName() : name;
            if (dev.isEmpty()) return "";
            // 1) ffmpeg varsa doğrudan dshow ile hızlı al
            try {
                ProcessBuilder pb = new ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error",
                        "-f", "dshow", "-framerate", "15", "-i", "video=" + dev,
                        "-frames:v", "1", "-f", "image2pipe", "-vcodec", "mjpeg", "pipe:1");
                pb.redirectErrorStream(false);
                Process p = pb.start();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                try (InputStream in = p.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                }
                p.waitFor();
                byte[] bytes = bos.toByteArray();
                if (bytes.length > 0) return Base64.getEncoder().encodeToString(bytes);
            } catch (Exception ignored) {
            }

            // 2) ffmpeg yoksa Windows MediaCapture / PowerShell DirectShow fallback
            Path tmp = Files.createTempFile("pfhae_cam_", ".jpg");
            String tmpPath = tmp.toAbsolutePath().toString().replace("\\", "/");
            String psScript = "$c = [Windows.Media.Capture.MediaCapture]::new();"
                    + "try { $s = [Windows.Media.Capture.MediaCaptureInitializationSettings]::new();"
                    + "$async = $c.InitializeAsync($s); $async.AsTask().Wait();"
                    + "$f = [Windows.Storage.StorageFile]::GetFileFromPathAsync('" + tmpPath + "').AsTask().Result;"
                    + "$c.CapturePhotoToStorageFileAsync([Windows.Media.MediaProperties.ImageEncodingProperties]::CreateJpeg(), $f).AsTask().Wait();"
                    + "} catch {} finally { $c.Dispose(); }";
            ps(psScript);
            if (Files.exists(tmp) && Files.size(tmp) > 0) {
                byte[] b = Files.readAllBytes(tmp);
                try { Files.deleteIfExists(tmp); } catch (Exception ignored) {}
                return Base64.getEncoder().encodeToString(b);
            }
            try { Files.deleteIfExists(tmp); } catch (Exception ignored) {}
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    private String firstCameraName() {
        try {
            String out = ps("Get-PnpDevice | Where-Object { $_.Class -in @('Camera','Image') -and $_.Status -eq 'OK' } | "
                    + "Select-Object -First 1 -ExpandProperty FriendlyName");
            return out == null ? "" : out.trim();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------- powershell/yardımcılar ----------

    private String ps(String script) throws Exception {
        byte[] bytes = script.getBytes(StandardCharsets.UTF_16LE);
        String b64 = Base64.getEncoder().encodeToString(bytes);
        ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass",
                "-EncodedCommand", b64);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = readAll(p.getInputStream());
        p.waitFor();
        return out;
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    /** ConvertTo-Json dizisinden objeleri naifçe ayırır (basit tek-objelik süreç satırları için). */
    private static java.util.List<String> splitJsonObjects(String json) {
        java.util.List<String> out = new ArrayList<>();
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        int start = 0;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') inStr = true;
            else if (c == '{') { if (depth == 0) start = i; depth++; }
            else if (c == '}') { depth--; if (depth == 0) out.add(json.substring(start, i + 1)); }
        }
        return out;
    }

    /** Tek bir JSON objesinden anahtar değerini söker (değerler kaçışsız kabul edilir). */
    private static String j(String obj, String key) {
        String pat = "\"" + key + "\":";
        int i = obj.indexOf(pat);
        if (i < 0) return "";
        int v = i + pat.length();
        while (v < obj.length() && (obj.charAt(v) == ' ' || obj.charAt(v) == '\t')) v++;
        if (v >= obj.length()) return "";
        if (obj.charAt(v) == '"') {
            int end = v + 1;
            StringBuilder sb = new StringBuilder();
            while (end < obj.length() && obj.charAt(end) != '"') {
                if (obj.charAt(end) == '\\' && end + 1 < obj.length()) {
                    sb.append(obj.charAt(end + 1));
                    end += 2;
                } else {
                    sb.append(obj.charAt(end));
                    end++;
                }
            }
            return sb.toString();
        }
        int end = v;
        while (end < obj.length() && (obj.charAt(end) != ',' && obj.charAt(end) != '}')) end++;
        return obj.substring(v, end).trim();
    }

    private static String sanitize(String name) {
        if (name == null || name.isEmpty()) return "file.bin";
        String n = name.replace('\\', '/');
        int i = n.lastIndexOf('/');
        return i >= 0 ? n.substring(i + 1) : n;
    }

    private static boolean constantTimeEquals(String a, String b) {
        byte[] x = a.getBytes(StandardCharsets.UTF_8);
        byte[] y = b.getBytes(StandardCharsets.UTF_8);
        if (x.length != y.length) return false;
        int diff = 0;
        for (int i = 0; i < x.length; i++) diff |= (x[i] ^ y[i]);
        return diff == 0;
    }

    /** Sandbox dizini: install dizini altında (temiz, tek yer). */
    private static Path resolveSandbox() {
        return installDir().resolve("sandbox");
    }

    /** Kalıcı agent kimliği: install dizinindeki agent.id dosyasından okur; yoksa
     *  üretip saklar. Böylece aynı makinede kullanıcı değişse, işlem yeniden
     *  başlasa (watchdog/kapat-aç) bile agent AYNI kimlikle kaydolur — panel ve
     *  sunucu onu yeni/başka bir agent sanmaz. */
    private static String persistentId() {
        try {
            Path dir = installDir();
            Files.createDirectories(dir);
            Path idFile = dir.resolve("agent.id");
            if (Files.exists(idFile)) {
                String existing = Files.readString(idFile, StandardCharsets.UTF_8).trim();
                if (!existing.isEmpty() && !existing.contains(" ")) return existing;
            }
            String newId = "A" + Long.toHexString(System.nanoTime()) + Integer.toHexString(
                    new SecureRandom().nextInt(0xFFFFFF));
            Files.writeString(idFile, newId, StandardCharsets.UTF_8);
            return newId;
        } catch (Exception e) {
            // Dosya yazılamazsa bile benzersiz ama kalıbı aynı makinede kararlı
            // olmayan yedek: zaman damgası + hostname. (Nadiren; normalde AppData'dır.)
            return "A" + Long.toHexString(System.currentTimeMillis())
                    + Integer.toHexString(hostName().hashCode() & 0xFFFFF);
        }
    }

    /** Jar/exe yanındaki agent.json yapılandırmasını okur ("ws", "pass").
     *  Sırayla denenir: install dizini → yan-dosya (sidecar) → jar içine gömülü. */
    private static Map<String, String> readSidecarConfig() {
        Map<String, String> out = new HashMap<>();
        // 1) Install dizini (AppData\pfhae\agent.json)
        try {
            Path cfg = installDir().resolve("agent.json");
            if (Files.exists(cfg)) {
                out.putAll(Msg.parse(Files.readString(cfg, StandardCharsets.UTF_8)));
                return out;
            }
        } catch (Exception ignored) {
        }
        // 2) Yan-dosya (exe/jar'ın bulunduğu klasör)
        try {
            String cp = System.getProperty("java.class.path", "");
            if (!cp.isEmpty()) {
                Path first = Paths.get(cp.split(File.pathSeparator)[0]);
                Path cfg = first.toAbsolutePath().getParent().resolve("agent.json");
                if (Files.exists(cfg)) {
                    out.putAll(Msg.parse(Files.readString(cfg, StandardCharsets.UTF_8)));
                    return out;
                }
            }
        } catch (Exception ignored) {
        }
        // 3) Gömülü kaynak (tek dosyalık exe/jar)
        try (InputStream in = AgentMain.class.getResourceAsStream("/agent.json")) {
            if (in != null) {
                out.putAll(Msg.parse(new String(readAllBytes(in), StandardCharsets.UTF_8)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) b.write(buf, 0, n);
        return b.toByteArray();
    }

    public static void main(String[] args) {
        // İlk çalıştırmada kendini install dizinine kopyala ve oradan başlat.
        if (selfInstall(args)) {
            System.exit(0);
        }
        String url = null;
        String id = null;   // null => kalıcı (install dizininden) kimlik kullanılır
        boolean autoApprove = false;
        String passPlain = null;
        String passEncoded = null;
        String watchdogRoot = null;
        boolean hardenedFlag = false;
        String startFlag = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--url") && i + 1 < args.length) url = args[++i];
            else if (args[i].equals("--id") && i + 1 < args.length) id = args[++i];
            else if (args[i].equals("--group") && i + 1 < args.length)
                System.setProperty("pfhae.group", args[++i]);
            else if (args[i].equals("--auto-approve")) autoApprove = true;
            else if (args[i].equals("--pass") && i + 1 < args.length) passPlain = args[++i];
            else if (args[i].equals("--pass-encoded") && i + 1 < args.length) passEncoded = args[++i];
            else if (args[i].equals("--hardened")) hardenedFlag = true;
            else if (args[i].equals("--watchdog") && i + 1 < args.length) watchdogRoot = args[++i];
            else if (args[i].equals("--start-cmd") && i + 1 < args.length) startFlag = args[++i];
        }
        programArgs = args == null ? new String[0] : args.clone();
        if (watchdogRoot != null) {
            System.exit(Hardened.watchdogMain(watchdogRoot));
        }
        AgentMain app = new AgentMain(url, id, autoApprove, passPlain, passEncoded);
        app.hardened = hardenedFlag;
        if (startFlag != null && !startFlag.isBlank()) app.startCmd = startFlag.trim();
        app.start();
    }

    private static volatile String[] programArgs = new String[0];

    /** Hardened katmanının yeniden üretim için okuduğu argüman kopyası. */
    static String[] currentProgramArgs() {
        return programArgs;
    }

    // ---------- oto başlatma (autostart) ----------

    private static void autostartLog(String msg) {
        try {
            Path logDir = installDir();
            Files.createDirectories(logDir);
            Path logFile = logDir.resolve("autostart.log");
            Files.writeString(logFile,
                    java.time.Instant.now() + " " + msg + "\n",
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    /** Config "autostart": none | login | boot. Başlangıçta arka planda uygulanır.
     *  Kurallar:
     *  - "boot" üretilmişse ve yönetici değilse kullanıcıdan yönetici istenir (UAC);
     *    yükseltilmiş kopya boot görevini kaydeder, bu kopya kapanır.
     *  - Hangi modda üretilirse üretilsin YÖNETİCİ modunda çalışırken kendini
     *    oturum açmadan çalışan boot (SYSTEM) başlatmaya alır (login kaydı kaldırılır). */
    private void applyAutostart() {
        try {
            autostartLog("=== applyAutostart başladı, mod=" + autostart);
            autostartLog("Çalışma dizini: " + System.getProperty("user.dir", "?"));
            autostartLog("Java home: " + System.getProperty("java.home", "?"));
            autostartLog("Classpath: " + System.getProperty("java.class.path", "?"));
            try {
                String cmd = ProcessHandle.current().info().command().orElse("?");
                autostartLog("Process komutu: " + cmd);
            } catch (Exception e) {
                autostartLog("ProcessHandle hatası: " + e);
            }

            // --elevate ile başlatıldıysa bu kopya zaten kapanacak; yükseltilmiş kopya halleder.
            if (hasArg("--elevate") && !isElevated()) {
                autostartLog("--elevate ile başlatıldı ama yönetici değil, çıkılıyor.");
                return;
            }
            String[] parts = autostartCommandParts();
            if (parts == null) {
                autostartLog("HATA: autostartCommandParts() null döndü — kayıt yapılamadı.");
                return;
            }
            autostartLog("Kayıt komutu: exe=" + parts[0] + " args=" + parts[1]);
            boolean boot = "boot".equals(autostart);

            // 1) "boot" seçilmiş ama normal çalışıyoruz: kullanıcıdan yönetici iste (UAC).
            if (boot && !isElevated()) {
                if (scheduledTaskExists("pfhae-agent")) {
                    autostartLog("Boot görevi zaten kayıtlı (SYSTEM).");
                    return;
                }
                if (Files.exists(autostartDeclinedMarker())) {
                    autostartLog("Boot yükseltmesi daha önce reddedilmiş — login'e düşülüyor.");
                    String r = registerLoginAutostart(parts[0], parts[1]);
                    autostartLog(r);
                    return;
                }
                autostartLog("'Boot'ta' seçildi — yönetici isteniyor (UAC)...");
                if (elevateForAutostart()) {
                    autostartLog("Yönetici kopya başlatıldı; boot kaydı orada yapılacak, bu kopya kapanıyor.");
                    scheduleSelfExit();
                } else {
                    try {
                        Path m = autostartDeclinedMarker();
                        Files.createDirectories(m.getParent());
                        Files.writeString(m, "1", StandardCharsets.UTF_8);
                    } catch (Exception ignored) {
                    }
                    autostartLog("Yönetici onayı alınamadı — login'e düşülüyor.");
                    String r = registerLoginAutostart(parts[0], parts[1]);
                    autostartLog(r);
                }
                return;
            }

            // 2) Yönetici modu: hangi modda üretilirse üretilsin boot (SYSTEM) başlatmaya alınır.
            if (isElevated()) {
                autostartLog("Yönetici modu — boot (SYSTEM) görevi deneniyor.");
                removeLoginAutostart();
                try { Files.deleteIfExists(autostartDeclinedMarker()); } catch (Exception ignored) { }
                if (scheduledTaskExists("pfhae-agent")) {
                    autostartLog("Boot görevi zaten kayıtlı (SYSTEM).");
                    return;
                }
                String r = registerBootAutostart(parts[0], parts[1]);
                autostartLog("Boot kayıt sonucu: " + r);
                return;
            }

            // 3) Normal mod: üretim moduna göre oturum açılışı kaydı (veya hiçbiri).
            if ("login".equals(autostart)) {
                String r = registerLoginAutostart(parts[0], parts[1]);
                autostartLog(r);
            } else if ("boot".equals(autostart)) {
                // boot seçili ama normal mod: login'e düş
                autostartLog("Boot seçili ama yönetici değiliz — login'e düşülüyor.");
                String r = registerLoginAutostart(parts[0], parts[1]);
                autostartLog(r);
            } else {
                autostartLog("Mod: " + autostart + " — kayıt yapılmadı.");
            }
        } catch (Throwable t) {
            autostartLog("KRİTİK HATA: " + t);
        }
    }

    /** "boot" için UAC ile kendini yönetici olarak yeniden başlatır. */
    private static boolean elevateForAutostart() {
        String[] parts = autostartCommandParts();
        if (parts == null) return false;
        try {
            List<String> all = new ArrayList<>();
            if (parts[1] != null && !parts[1].isEmpty()) all.add(parts[1]);
            for (String a : programArgs) {
                if (a != null && !a.isEmpty()) all.add(a);
            }
            StringBuilder sb = new StringBuilder("Start-Process -FilePath '")
                    .append(parts[0].replace("'", "''")).append("' -Verb RunAs");
            if (!all.isEmpty()) {
                StringBuilder al = new StringBuilder();
                for (String a : all) {
                    if (al.length() > 0) al.append(',');
                    al.append("'").append(a.replace("'", "''")).append("'");
                }
                sb.append(" -ArgumentList ").append(al);
            }
            sb.append(" -WorkingDirectory '")
                    .append(System.getProperty("user.dir", ".").replace("'", "''"))
                    .append("'");
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-Command", sb.toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            // çıktıyı arka planda tüket (kanal dolmasın); UAC kararına kadar bekle
            Thread drain = new Thread(() -> {
                try { readAll(p.getInputStream()); } catch (Exception ignored) { }
            }, "pfhae-autostart-drain");
            drain.setDaemon(true);
            drain.start();
            boolean done;
            try {
                done = p.waitFor(120, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                done = false;
            }
            if (!done) p.destroyForcibly();
            return done && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Bu kopyayı kısa süre sonra kapatır (yükseltilmiş kopya işi devralır). */
    private void scheduleSelfExit() {
        new Thread(() -> {
            try { Thread.sleep(800); } catch (InterruptedException ignored) { }
            System.exit(0);
        }, "pfhae-autostart-exit").start();
    }

    /** Oturum açılışı (HKCU Run) kaydını kaldırır — boot kaydıyla çift başlatmayı önler. */
    private static void removeLoginAutostart() {
        try {
            runCli(java.util.Arrays.asList("powershell", "-NoProfile", "-Command",
                    "Remove-ItemProperty -Path 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run'"
                            + " -Name 'pfhae-agent' -Force -ErrorAction SilentlyContinue"));
        } catch (Exception ignored) {
        }
    }

    /** Boot yükseltmesi reddedildi işareti: her açılışta tekrar UAC istemeyi önler. */
    private static Path autostartDeclinedMarker() {
        String la = System.getenv("LOCALAPPDATA");
        Path base = (la != null && !la.isBlank())
                ? Paths.get(la, "pfhae")
                : Paths.get(System.getProperty("user.home", "."), ".pfhae");
        return base.resolve("autostart_declined");
    }

    /** Kaydedilecek komutun parçaları: {çalıştırılabilir, argümanlar}.
     *  Install edilmiş kopya varsa onu kullanır (AppData'da stabilizedir). */
    private static String[] autostartCommandParts() {
        // 1) Install dizininde EXE varsa onu kullan
        Path installedExe = installDir().resolve("pfhae-agent.exe");
        if (Files.exists(installedExe)) {
            return new String[]{installedExe.toString(), ""};
        }
        // 2) Install dizininde JAR varsa javaw -jar ile başlat
        Path installedJar = installDir().resolve("agent.jar");
        if (Files.exists(installedJar)) {
            String java = System.getProperty("java.home", "") + File.separator + "bin"
                    + File.separator + "javaw.exe";
            return new String[]{java, "-jar \"" + installedJar.toAbsolutePath() + "\""};
        }
        // 3) Çalışan process EXE ise onu kullan
        try {
            String cmd = ProcessHandle.current().info().command().orElse(null);
            if (cmd != null && !cmd.toLowerCase().endsWith("java.exe")
                    && !cmd.toLowerCase().endsWith("javaw.exe")) {
                return new String[]{cmd, ""};
            }
        } catch (Throwable ignored) {
        }
        // 4) Classpath'ta JAR varsa onu kullan
        String cp = System.getProperty("java.class.path", "");
        if (!cp.isEmpty()) {
            Path first = Paths.get(cp.split(File.pathSeparator)[0]);
            if (first.getFileName().toString().toLowerCase().endsWith(".jar")) {
                String java = System.getProperty("java.home", "") + File.separator + "bin"
                        + File.separator + "javaw.exe";
                return new String[]{java, "-jar \"" + first.toAbsolutePath() + "\""};
            }
        }
        return null;
    }

    /** HKCU Run'a oturum açılışında başlatma ekler (yönetici gerektirmez). */
    private static String registerLoginAutostart(String exe, String args) {
        String value = args.isEmpty() ? "\"" + exe + "\"" : "\"" + exe + "\" " + args;
        try {
            runCli(java.util.Arrays.asList("powershell", "-NoProfile", "-Command",
                    "Set-ItemProperty -Path 'HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\Run'"
                            + " -Name 'pfhae-agent' -Value '" + value.replace("'", "''")
                            + "' -Force"));
            return "[autostart] Oturum açılışında başlatma kaydedildi (HKCU Run).";
        } catch (Exception e) {
            return "[autostart] HKCU Run kaydı başarısız: " + e.getMessage();
        }
    }

    /** SYSTEM zamanlanmış görevle boot'ta (oturum açmadan) başlatmayı kaydeder.
     *  Yönetici değilse yükseltilmiş yardımcı ile kaydeder (UAC ister). */
    private static String registerBootAutostart(String exe, String args) {
        String[] attempts = {
            // 1) Yeni PowerShell: -LogonType ServiceAccount destekler
            "$ErrorActionPreference='Stop';"
                    + "$a=New-ScheduledTaskAction -Execute '" + exe.replace("'", "''") + "'"
                    + (args.isEmpty() ? "" : " -Argument '" + args.replace("'", "''") + "'") + ";"
                    + "$t=New-ScheduledTaskTrigger -AtStartup;"
                    + "Register-ScheduledTask -TaskName 'pfhae-agent' -Action $a -Trigger $t"
                    + " -User 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest -Force | Out-Null;"
                    + "'OK'",
            // 2) Eski PowerShell: -LogonType desteklemez, onsuz dene
            "$ErrorActionPreference='Stop';"
                    + "$a=New-ScheduledTaskAction -Execute '" + exe.replace("'", "''") + "'"
                    + (args.isEmpty() ? "" : " -Argument '" + args.replace("'", "''") + "'") + ";"
                    + "$t=New-ScheduledTaskTrigger -AtStartup;"
                    + "Register-ScheduledTask -TaskName 'pfhae-agent' -Action $a -Trigger $t"
                    + " -User 'SYSTEM' -RunLevel Highest -Force | Out-Null;"
                    + "'OK'"
        };
        for (int i = 0; i < attempts.length; i++) {
            try {
                Path tmp = Files.createTempFile("pfhae_autostart_", ".ps1");
                Files.writeString(tmp, attempts[i], StandardCharsets.UTF_8);
                try {
                    if (isElevated()) {
                        String out = runCli(java.util.Arrays.asList("powershell", "-NoProfile",
                                "-ExecutionPolicy", "Bypass", "-File", tmp.toString()));
                        if (out.trim().endsWith("OK")) return "OK";
                        if (i < attempts.length - 1) {
                            autostartLog("Deneme " + (i + 1) + " başarısız (" + out.trim() + "), alternatif deneniyor...");
                            continue;
                        }
                        return out.trim();
                    }
                    ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile",
                            "-Command", "Start-Process -FilePath 'powershell' -Verb RunAs -Wait"
                                    + " -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File','"
                                    + tmp.toString().replace("'", "''") + "'");
                    pb.redirectErrorStream(true);
                    Process p = pb.start();
                    readAll(p.getInputStream());
                    boolean done = p.waitFor(90, TimeUnit.SECONDS);
                    if (!done) p.destroyForcibly();
                    if (scheduledTaskExists("pfhae-agent")) return "OK";
                    if (i < attempts.length - 1) {
                        autostartLog("Deneme " + (i + 1) + " başarısız (UAC), alternatif deneniyor...");
                        continue;
                    }
                    return done ? "kayıt tamamlanamadı" : "UAC zaman aşımı / onaylanmadı";
                } finally {
                    try { Files.deleteIfExists(tmp); } catch (Exception ignored) { }
                }
            } catch (Exception e) {
                if (i == attempts.length - 1) return String.valueOf(e);
                autostartLog("Deneme " + (i + 1) + " hata (" + e + "), alternatif deneniyor...");
            }
        }
        return "tüm denemeler başarısız";
    }

    /** Adı verilen zamanlanmış görev kayıtlı mı? */
    private static boolean scheduledTaskExists(String name) {
        try {
            String out = runCli(java.util.Arrays.asList("powershell", "-NoProfile", "-Command",
                    "if (Get-ScheduledTask -TaskName '" + name
                            + "' -ErrorAction SilentlyContinue) { '1' } else { '0' }"));
            return out.trim().endsWith("1");
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- yönetici (admin) yükseltme ----------

    /** Süreç yükseltilmiş (admin/elevated) mi? Windows'ta high-integrity SID ile denetlenir. */
    private static boolean isElevated() {
        try {
            Process p = new ProcessBuilder("whoami", "/groups")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return out.contains("S-1-16-12288");
        } catch (Exception e) {
            return false;
        }
    }

    /** Kendi çalıştırılabilirini (exe) bulur; jar ile çalışıyorsa null'a yakın dönüş. */
    private static String currentExecutable() {
        try {
            String cmd = ProcessHandle.current().info().command().orElse(null);
            if (cmd != null && !cmd.toLowerCase().endsWith("java.exe")
                    && !cmd.toLowerCase().endsWith("javaw.exe")) {
                return cmd;
            }
        } catch (Throwable ignored) {
        }
        // java.exe üzerinden koşuluyorsa jar yolunu döndür (java -jar ile yeniden açarız)
        try {
            String cp = System.getProperty("java.class.path", "");
            if (!cp.isEmpty()) {
                Path first = Paths.get(cp.split(File.pathSeparator)[0]);
                if (first.getFileName().toString().toLowerCase().endsWith(".jar")) {
                    return "java -jar \"" + first.toAbsolutePath() + "\"";
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Kendini yönetici olarak yeniden başlatır (UAC isteği) ve true döner. */
    private boolean elevateToAdmin() {
        if (isElevated()) return true;
        String exe = currentExecutable();
        if (exe == null) {
            ui.append("Çalıştırılabilir belirlenemedi — yükseltilemedi.");
            return false;
        }
        try {
            StringBuilder sb = new StringBuilder("Start-Process -FilePath '")
                    .append(exe.replace("'", "''")).append("' -Verb RunAs");
            if (programArgs != null && programArgs.length > 0) {
                StringBuilder al = new StringBuilder();
                for (String a : programArgs) {
                    if (al.length() > 0) al.append(",");
                    al.append("'").append(a.replace("'", "''")).append("'");
                }
                sb.append(" -ArgumentList ").append(al);
            }
            sb.append(" -WorkingDirectory '")
              .append(System.getProperty("user.dir", ".").replace("'", "''"))
              .append("'");
            ProcessBuilder pb = new ProcessBuilder(
                    "powershell", "-NoProfile", "-Command", sb.toString());
            pb.inheritIO();
            pb.start();
            return true;
        } catch (Exception e) {
            ui.append("Yönetici yükseltilemedi: " + e.getMessage());
            return false;
        }
    }

    /** Şifre doğrulandıktan sonra kontrol açılır. Yükseltme bağlantıdan önce yapılır,
     *  dolayısıyla burada oturum ortasında kesinti oluşturmuyoruz. */
    private void selfElevateAfterApproval() {
        // başlangıç yükseltmesi (startElevation) yeterli; boot'ta zaten başlatıldı.
    }

    // ---------- oturum şifresi / UAC ile yönetici yükseltme ----------

    /**
     * Panel "admin_elevate" gönderir (erişim şifresiyle onaylandıktan SONRA, E2E şifreli).
     * Agent kendini yönetici olarak yeniden başlatmayı dener; sonucu test eder.
     *  Yol 1 (sessiz): schtasks ile aynı çalıştırılabiliri /RL HIGHEST + /ru <kullanıcı>
     *                   /rp <oturum şifresi> olarak planlar. NOT: Windows, "yükseltilmiş"
     *                   (Orta bütünlük filtrelenmiş) token'dan /RL HIGHEST görev oluşturmayı
     *                   her zaman "Erişim engellendi" ile reddeder; bu yol yalnızca ortam
     *                   izin veriyorsa çalışır.
     *  Yol 2 (güvenilir): Yol 1 reddedilirse Start-Process -Verb RunAs (UAC) ile yeniden
     *                   başlatılır — hedef makinede onay penceresi çıkar, EVET deyince yükselir.
     *  Her iki yolda da yeni kopya "--elev-confirm <marker>" ile başlar, yükseltilmişse
     *  marker yazar; eski süreç izleyip sonucu raporlar ve kapanır.
     */
    private void handleAdminElevate(Map<String, String> m) {
        if (!approved) {
            sendApp(Msg.object("type", "admin_elevation_r", "from", "agent", "to", "panel",
                    "ok", false, "error", "Onay yok — önce şifre ile erişim açılmalı."));
            return;
        }
        String sp = Msg.get(m, "pass", "");
        if (sp.isEmpty()) {
            sendApp(Msg.object("type", "admin_elevation_r", "from", "agent", "to", "panel",
                    "ok", false, "error", "Oturum şifresi boş gönderildi."));
            return;
        }
        if (isElevated()) {
            sendApp(Msg.object("type", "admin_elevation_r", "from", "agent", "to", "panel",
                    "ok", true, "status", "already_elevated",
                    "detail", "Agent zaten yönetici olarak çalışıyor."));
            return;
        }
        if (currentExecutable() == null) {
            sendApp(Msg.object("type", "admin_elevation_r", "from", "agent", "to", "panel",
                    "ok", false, "error", "Çalıştırılabilir belirlenemedi — yükseltilemedi."));
            return;
        }
        // marker argümanını kalıcı yap: hem schtasks hem UAC yolu "--elev-confirm" ile başlatır
        String marker = Paths.get(System.getProperty("java.io.tmpdir", "."),
                "pfhae_elev_" + Math.abs(new SecureRandom().nextInt()) + ".ok").toString();
        if (argValue(programArgs, "--elev-confirm") == null) {
            String[] n = Arrays.copyOf(programArgs, programArgs.length + 2);
            n[programArgs.length] = "--elev-confirm";
            n[programArgs.length + 1] = marker;
programArgs = n;
            }
        boolean allowUac = !"0".equals(Msg.get(m, "uac", "1"));
        new Thread(() -> elevateWorker(sp, marker, allowUac), "pfhae-elevate").start();
    }

    private void elevateWorker(String sessionPass, String marker, boolean allowUac) {
        String schDetail = "";
        try {
            // Yol 1: sessiz schtasks (ancak yükseltilmiş token ister)
            if (!isElevated()) {
                String task = "pfhae_elev_" + Math.abs(new SecureRandom().nextInt());
                String st = java.time.LocalDateTime.now().plusMinutes(1)
                        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
                String out = runCli(java.util.Arrays.asList(
                        "schtasks", "/create", "/tn", task,
                        "/tr", execLine(marker), "/sc", "once", "/st", st,
                        "/ru", System.getProperty("user.name", ""),
                        "/rp", sessionPass, "/rl", "HIGHEST", "/f"));
                String lc = out.toLowerCase();
                boolean created = out.contains("SUCCESS") || lc.contains("başarı");
                if (created) {
                    runCli(java.util.Arrays.asList("schtasks", "/run", "/tn", task));
                    runCli(java.util.Arrays.asList("schtasks", "/delete", "/tn", task, "/f"));
                    boolean ok = awaitMarker(marker, 12000);
                    Files.deleteIfExists(Paths.get(marker));
                    if (ok) { reportElevated("sessiz schtasks"); return; }
                    sendElevFail(out, "schtasks görevi çalıştı ama yönetici doğrulaması alınamadı.");
                    return;
                }
                schDetail = out.trim();
                // /rl HIGHEST filtrelenmiş token'dan engellendiğinde buraya düşer
            }
        } catch (Exception e) {
            schDetail = String.valueOf(e);
        }
        // Yol 2: UAC (güvenilir; hedef makinede onay ister) — yalnızca panel izin verirse
        if (!allowUac) {
            sendElevFail(schDetail,
                    "Sessiz schtasks ile oluşturma reddedildi (bu token /RL HIGHEST görev üretemiyor). "
                            + "Yükseltme için '--elevate' ile veya UAC yoluyla (uac=1) yeniden deneyin.");
            return;
        }
        try {
            boolean launched = elevateToAdmin();
            if (!launched) {
                sendElevFail(schDetail, "Sessiz yol engellendi ve UAC başlatılamadı.");
                return;
            }
            boolean ok = awaitMarker(marker, 25000);
            Files.deleteIfExists(Paths.get(marker));
            if (ok) {
                reportElevated("UAC (pencerede EVET deyince)");
                return;
            }
            sendElevFail(schDetail,
                    "UAC penceresi açıldı ancak onay alınamadı/zaman aşımı — hedef makinede EVET deyin veya ajanı '--elevate' ile başlatın.");
        } catch (Exception e) {
            sendElevFail(schDetail, "UAC hatası: " + e.getMessage());
        }
    }

    private String execLine(String marker) {
        String exe = currentExecutable();
        StringBuilder cmd = new StringBuilder(exe);
        for (String a : currentProgramArgs()) {
            if (a == null || a.isEmpty()) continue;
            cmd.append(' ').append(shQuote(a));
        }
        if (argValue(programArgs, "--elev-confirm") == null) {
            cmd.append(" --elev-confirm ").append(shQuote(marker));
        }
        return cmd.toString();
    }

    private boolean awaitMarker(String marker, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (Files.exists(Paths.get(marker))) return true;
            try { Thread.sleep(250); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); break; }
        }
        return false;
    }

    private void sendElevFail(String detail, String error) {
        sendApp(Msg.object("type", "admin_elevation_r", "from", "agent", "to", "panel",
                "ok", false, "error", error, "detail", detail == null ? "" : detail));
    }

    private void reportElevated(String via) {
        sendApp(Msg.object("type", "admin_elevation_r", "from", "agent", "to", "panel",
                "ok", true, "status", "elevated", "via", via,
                "detail", "Yönetici kopyası ayağa kalktı (" + via + ") — bu oturum kapanıyor, "
                        + "yeni oturuma erişim şifresiyle yeniden onay verin."));
        new Thread(() -> {
            try { Thread.sleep(1200); } catch (InterruptedException ignored) { }
            System.exit(0);
        }, "pfhae-elevate-exit2").start();
    }

    /** ProcessBuilder üzerinden tek seferlik CLI; çıktıyı döndürür. */
    private static String runCli(List<String> args) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(args);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = readAll(p.getInputStream());
        p.waitFor();
        return out;
    }

    private static String shQuote(String s) {
        return "\"" + s.replace("\"", "\\\"") + "\"";
    }

    private static String argValue(String[] args, String flag) {
        for (int i = 0; i < args.length - 1; i++) {
            if (flag.equals(args[i])) return args[i + 1];
        }
        return null;
    }
}
