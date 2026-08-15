package jt;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;
import pfhae.CryptoUtil;
import pfhae.McModEmbed;

/** Moda agent gömme (Faz 8) dogrulamasi: içerik + pfhae-mc.json + parça kayıpları. */
public class TestEmbed {

    static final String ROOT = ".";
    static final String MOD = ROOT + "/mc_easteregg/fabric_mod/build/libs/pfhaee-1.0.0.jar";
    static final String AGENT = ROOT + "/agent/dist/agent.jar";
    static final String OUT = ROOT + "/agent/dist/pfhaee-agent-1.0.0.jar";
    static final String WS = "wss://localhost:5539/ws";
    static final String PASS = "4141";

    public static void main(String[] args) throws Exception {
        Files.deleteIfExists(Path.of(OUT));
        String enc = CryptoUtil.encode(PASS);
        String cfg = "{\"enabled\":true,\"ws\":\"" + WS + "\",\"pass\":\""
                + enc + "\",\"id\":\"pfhaee-agent\"}";
        Path outFile = McModEmbed.embed(Path.of(MOD), Path.of(AGENT), cfg, Path.of(OUT));
        Files.writeString(Path.of("scripts", "_embed_enc.txt"), enc, StandardCharsets.UTF_8);

        List<String> entries = new ArrayList<>();
        try (ZipFile zf = new ZipFile(outFile.toFile())) {
            var en = zf.entries();
            while (en.hasMoreElements()) entries.add(en.nextElement().getName());
        }
        boolean hasBridge = entries.contains("com/pfhae/mc/PfhModAgent.class");
        boolean hasEgg = entries.contains("com/pfhae/mc/PfhaeEasterEgg.class");
        boolean hasAgent = entries.contains("pfhae/AgentMain.class");
        boolean hasE2E = entries.contains("pfhae/E2E.class");
        boolean hasCfg = entries.contains("pfhae-mc.json");
        boolean hasImp = entries.contains("fabric.mod.json");
        System.out.println((hasBridge ? "PASS - " : "FAIL - ") + "mod kopru PfhModAgent");
        System.out.println((hasEgg ? "PASS - " : "FAIL - ") + "orijinal PfhaeEasterEgg");
        System.out.println((hasAgent ? "PASS - " : "FAIL - ") + "agent AgentMain");
        System.out.println((hasE2E ? "PASS - " : "FAIL - ") + "agent E2E");
        System.out.println((hasCfg ? "PASS - " : "FAIL - ") + "pfhae-mc.json ayar");
        System.out.println((hasImp ? "PASS - " : "FAIL - ") + "fabric.mod.json");

        String agentMainClass = "pfhae/AgentMain.class";
        boolean dup = entries.stream().filter(s -> s.equals(agentMainClass)).count() > 1;
        System.out.println((!dup ? "PASS - " : "FAIL - ") + "tek AgentMain (cakisma yok)");

        boolean ok = hasBridge && hasEgg && hasAgent && hasE2E && hasCfg && hasImp && !dup;
        System.out.println("SONUC: " + (ok ? "PASS" : "FAIL"));
        System.exit(ok ? 0 : 1);
    }
}