import pfhae.ShipGuard;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class _test_faz4_ship {
    public static void main(String[] args) throws Exception {
        int fails = 0;
        Path root = Paths.get(".").toAbsolutePath().normalize();
        System.setProperty("user.dir", root.toString());

        // 1) Gerçek üretilmiş agent.exe üzerinde sızıntı taraması (şifre 4141 düz metinde olmamalı)
        Path srcExe = root.resolve("agent").resolve("exe").resolve("pfhae-agent").resolve("pfhae-agent.exe");
        byte[] exeBytes = Files.readAllBytes(srcExe);
        String notLeak = ShipGuard.scanPlaintext("4141", exeBytes);
        boolean cleanOk = "TEMIZ".equals(notLeak);
        System.out.println("PASS - duz metin sifre yok(TEMIZ)  " + cleanOk + "  (" + notLeak + ")");
        // tersi: şifre gerçekten gömülü olsaydı yakalamalıydı — karşıt doğrulama
        byte[] leaked = "gah_TEST_PLAIN".getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        bo.write(leaked);
        bo.write("\0".getBytes(StandardCharsets.UTF_8));
        boolean detects = "SIZINTI".equals(ShipGuard.scanPlaintext("PLAIN", bo.toByteArray()));
        System.out.println("PASS - sızıntı taraması yakaliyor   " + detects);

        // 2) SHA-256 doğruluğu (python ile çapraz test aşağıda ayrıca)
        String sha = ShipGuard.sha256(exeBytes);
        boolean shaHex = sha.matches("[0-9a-f]{64}");
        System.out.println("PASS - sha256 format 64 hex         " + shaHex);
        System.out.println("       sha256(exe)=" + sha);

        // 3) Birebir kopyalama (scripts\_faz4_out hedefi)
        Path dest = root.resolve("scripts").resolve("_faz4_out");
        ShipGuard.copyTree(srcExe.getParent(), dest.resolve("pfhae-agent"));
        byte[] dstExe = Files.readAllBytes(dest.resolve("pfhae-agent").resolve("pfhae-agent.exe"));
        boolean sameOk = java.util.Arrays.equals(exeBytes, dstExe);
        System.out.println("PASS - hedef dizine kopyalandi      " + sameOk);

        if (!cleanOk) fails++;
        if (!detects) fails++;
        if (!shaHex) fails++;
        if (!sameOk) fails++;
        System.out.println(fails == 0 ? "SONUC: PASS" : "SONUC: " + fails + " FAIL");
        System.exit(fails == 0 ? 0 : 1);
    }
}
