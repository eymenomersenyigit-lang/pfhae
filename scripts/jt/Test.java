package jt;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import pfhae.E2E;
import pfhae.Msg;
import pfhae.WssTrust;

/** Panelin canli E2E akisini bire bir dogrular: gercek Agent (jar) + wss + Msg/E2E/WssTrust. */
public class Test {

    static final String TOKEN = "gah_1111!=':::!='!(8829)";
    static final String PASS = "4141";
    static final String URL = "wss://localhost:5539/ws";
    static final String AID = "T-JT";

    static WebSocket ws;
    static final BlockingQueue<String> inbox = new LinkedBlockingQueue<>();

    static void send(String json) {
        ws.sendText(json, true);
    }

    static String await(String type) throws Exception {
        for (int i = 0; i < 30; i++) {
            String t = inbox.poll(2, TimeUnit.SECONDS);
            if (t == null) continue;
            if (type.equals(Msg.get(Msg.parse(t), "type", ""))) return t;
        }
        return null;
    }

    static String awaitAgent() throws Exception {
        send(Msg.object("type", "list_agents", "ver", 1, "from", "panel"));
        long tEnd = System.currentTimeMillis() + 15000;
        int seenList = 0;
        while (System.currentTimeMillis() < tEnd) {
            String t = inbox.poll(2, TimeUnit.SECONDS);
            if (t == null) continue;
            Map<String, String> m = Msg.parse(t);
            if ("agent_list".equals(Msg.get(m, "type", ""))) {
                seenList++;
                String ag = Msg.get(m, "agents", "");
                if (ag.contains(AID)) return ag;
            }
        }
        System.out.println("[iz] agent_list sayisi: " + seenList + " (AID=" + AID + ")");
        return null;
    }

    public static void main(String[] args) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .sslContext(WssTrust.context())
                .build();
        ws = client.newWebSocketBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(8))
                .buildAsync(URI.create(URL), new L()).join();
        ws.request(Long.MAX_VALUE);
        send(Msg.object("type", "handshake", "ver", 1, "from", "panel",
                "role", "panel", "id", "P-JT", "token", TOKEN));

        String seen = awaitAgent();
        if (seen == null) {
            System.out.println("FAIL - agent gorunmedi");
            System.exit(1);
        }
        System.out.println("PASS - agent gorundu: " + seen);

        String pnonce = E2E.nonce();
        send(Msg.object("type", "e_hello", "ver", 1, "from", "panel", "to", AID, "pnonce", pnonce));
        String hr = await("e_hello_r");
        if (hr == null) {
            System.out.println("FAIL - e_hello_r yok");
            System.exit(1);
        }
        String anonce = Msg.get(Msg.parse(hr), "anonce", "");
        byte[] key = E2E.deriveKey(PASS, pnonce, anonce);
        System.out.println("[iz] key_hex=" + hex(key));
        System.out.println("[iz] selfRoundtrip=" + ("MERHABA".equals(E2E.decrypt(key, E2E.encrypt(key, "MERHABA")))));
        send(Msg.object("type", "e_auth", "ver", 1, "from", "panel", "to", AID,
                "pnonce", pnonce, "proof", E2E.proof(key, "panel", pnonce, anonce)));
        String ao = await("e_auth_ok");
        Map<String, String> aom = ao == null ? Map.of() : Msg.parse(ao);
        boolean approved = "true".equals(Msg.get(aom, "approved", ""));
        boolean proofOk = ao != null && Msg.get(aom, "proof", "")
                .equals(E2E.proof(key, "agent", pnonce, anonce));
        System.out.println((approved && proofOk ? "PASS - " : "FAIL - ") + "E2E onay verildi");
        if (!approved || !proofOk) {
            System.out.println("SONUC: FAIL");
            System.exit(1);
        }

        String start = Msg.object("type", "live_start", "ver", 1, "from", "panel",
                "to", AID, "fps", 12, "maxW", 900, "quality", 0.6);
        send(Msg.object("type", "e_app", "ver", 1, "from", "panel", "to", AID,
                "seq", 1, "data", E2E.encrypt(key, start)));

        int frames = 0, decoded = 0, appN = 0, decryptFail = 0, otherInner = 0;
        boolean frameSaved = false;
        BufferedImage last = null;
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < 10000 && frames < 5) {
            String msgText;
            try {
                msgText = inbox.poll(1, TimeUnit.SECONDS);
                if (msgText == null) continue;
            } catch (InterruptedException e) {
                break;
            }
            Map<String, String> m = Msg.parse(msgText);
            String dataField = Msg.get(m, "data", "");
            if ("e_app".equals(Msg.get(m, "type", ""))) {
                appN++;
                if (appN <= 2) System.out.println("[iz] e_app#" + appN + " seq=" + Msg.get(m, "seq", "?")
                        + " from=" + Msg.get(m, "from", "?") + " dataLen=" + dataField.length());
                if (!frameSaved) {
                    frameSaved = true;
                    try {
                        String akey = Files.readString(Path.of("scripts", "_agent_key.txt"),
                                StandardCharsets.UTF_8);
                        Files.write(Path.of("scripts", "_e2e_frame.json"),
                                ("agentkey_line=" + akey.replace("\n", " ") + "\nDATA=" + dataField)
                                        .getBytes(StandardCharsets.UTF_8));
                        System.out.println("[iz] frame yazildi: " + dataField.length());
                    } catch (Exception writeE) {
                        System.out.println("[iz] frame yazim hatasi: " + writeE);
                    }
                }
            }
            String inner = E2E.decrypt(key, dataField);
            if (inner == null) {
                decryptFail++;
                continue;
            }
            Map<String, String> im = Msg.parse(inner);
            if (!"screen_stream".equals(Msg.get(im, "type", ""))
                    || !"true".equals(Msg.get(im, "ok", ""))) {
                if ("screen_stream".equals(Msg.get(im, "type", ""))
                        && !"true".equals(Msg.get(im, "ok", ""))) {
                    System.out.println("  [iz] screen_stream ok=false: "
                            + Msg.get(im, "error", ""));
                } else {
                    otherInner++;
                }
                continue;
            }
            frames++;
            try {
                byte[] bytes = Base64.getDecoder().decode(Msg.get(im, "data", ""));
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
                if (img != null) {
                    decoded++;
                    last = img;
                }
            } catch (Exception e) { /* atlanan kare */ }
        }

        send(Msg.object("type", "e_app", "ver", 1, "from", "panel", "to", AID, "seq", 2,
                "data", E2E.encrypt(key,
                        Msg.object("type", "live_stop", "ver", 1, "from", "panel", "to", AID))));
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "bitti");

        System.out.println((frames >= 3 ? "PASS - " : "FAIL - ") + "canli kare alindi (" + frames + ")");
        System.out.println((decoded >= 1 ? "PASS - " : "FAIL - ") + "JPEG cozuldu (" + decoded + ")");
        System.out.println("       iz: e_app=" + appN + " decryptFail=" + decryptFail
                + " digerInner=" + otherInner);
        if (last != null) System.out.println("       boyut: " + last.getWidth() + "x" + last.getHeight());
        int r = (frames >= 3 && decoded >= 1) ? 0 : 1;
        System.out.println("SONUC: " + (r == 0 ? "PASS" : "FAIL"));
        System.exit(r);
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    static final class L implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(Long.MAX_VALUE);
            WebSocket.Listener.super.onOpen(webSocket);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                inbox.add(buf.toString());
                buf.setLength(0);
            }
            webSocket.request(1);
            return WebSocket.Listener.super.onText(webSocket, data, last);
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            webSocket.request(1);
            return WebSocket.Listener.super.onBinary(webSocket, data, last);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            System.out.println("ws hata: " + error);
        }
    }
}