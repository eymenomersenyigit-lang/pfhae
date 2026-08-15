using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;

/// <summary>
/// PFHAE tek dosya başlatıcısı (agent ve panel için ortak).
/// Gömmeli kaynaklar: runtime.zip (jlink küçültülmüş JRE) + <jar> (agent.jar ya da panel.jar).
/// Panel exe'lerinde ek olarak buildkit.zip (kaynak + üretim betikleri + ikonlar) gömülüdür;
/// böylece panel, tek dosya halinde dahi kendi kendine agent/panel üretebilir.
/// Çalışınca kaynakları %LOCALAPPDATA%\pfhae-single\<exe-hash>\ altına açar ve
/// javaw -jar <jar> ile penceresiz (arka planda) başlatır. Eski önbellekleri temizler.
/// winexe olarak derlendiği için kendi konsol penceresi de açılmaz.
/// runtime.zip ve buildkit.zip diskte tutulur: panel üretimde bunları yeniden kullanır
/// (jlink'i atlar, yalnızca javac/jar ile derler).
/// </summary>
internal static class Launcher
{
    private static string jarResource;
    private static string buildkitResource;

    /// <summary>Gömülü <c>.jar</c> kaynağını bulur (agent.jar / panel.jar / ...).</summary>
    private static string FindJarResource(Assembly asm)
    {
        // Önce buildkit.zip'i tara (panel exe'leri); .jar aranırken erken dönme buildkit'i kaçırmasın.
        string[] names = asm.GetManifestResourceNames();
        foreach (string name in names)
        {
            if (name.EndsWith("buildkit.zip", StringComparison.OrdinalIgnoreCase)) buildkitResource = name;
        }
        foreach (string name in names)
        {
            if (name.EndsWith(".jar", StringComparison.OrdinalIgnoreCase)) return name;
        }
        throw new IOException("Gömülü jar kaynağı bulunamadı.");
    }

    private static void CopyResource(Assembly asm, string name, string dest)
    {
        using (Stream s = asm.GetManifestResourceStream(name))
        {
            if (s == null) throw new IOException("Kaynak bulunamadı: " + name);
            using (FileStream fs = File.Create(dest))
            {
                byte[] buf = new byte[65536];
                int n;
                while ((n = s.Read(buf, 0, buf.Length)) > 0) fs.Write(buf, 0, n);
            }
        }
    }

    private static int Main(string[] args)
    {
        try
        {
            Assembly asm = Assembly.GetExecutingAssembly();
            jarResource = FindJarResource(asm);
            string exePath = Process.GetCurrentProcess().MainModule.FileName;
            string selfHash;
            using (SHA1 sha = SHA1.Create())
            {
                using (FileStream fs = File.OpenRead(exePath))
                {
                    byte[] h = sha.ComputeHash(fs);
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < 16; i++) sb.Append(h[i].ToString("x2"));
                    selfHash = sb.ToString();
                }
            }

            string appData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            string baseDir = Path.Combine(appData, "pfhae-single", selfHash);
            Directory.CreateDirectory(baseDir);

            // eski sürümlerin önbelleğini temizle (14 günden eski)
            CleanOldRuns(Path.Combine(appData, "pfhae-single"));

            // javaw: konsol penceresi açmaz (agent tamamen arka planda çalışır)
            string javaExe = Path.Combine(baseDir, "runtime", "bin", "javaw.exe");
            // jar dosya adı gömülü kaynağın adından türetilir (agent.jar ya da panel.jar)
            string jarName = jarResource;
            string agentJar = Path.Combine(baseDir, jarName);

            if (!File.Exists(javaExe))
            {
                string zipTmp = Path.Combine(baseDir, "runtime.zip");
                CopyResource(asm, "runtime.zip", zipTmp);
                string runtimeDir = Path.Combine(baseDir, "runtime");
                try
                {
                    ZipFile.ExtractToDirectory(zipTmp, runtimeDir);
                }
                catch
                {
                    try { if (Directory.Exists(runtimeDir)) Directory.Delete(runtimeDir, true); }
                    catch { }
                    throw;
                }
                // zipTmp diskte kalir: panel üretimde runtime.zip'yi yeniden kullanir (jlink atlar).
            }

            // jar hash dizininde sabittir; zaten varsa dokunma.
            // (Aynı build çift başlatılırsa çalışan java jar'ı kilitlemiş olabilir.)
            if (!File.Exists(agentJar))
            {
                CopyResource(asm, jarResource, agentJar);
            }

            // panel exe'lerinde buildkit.zip vardir: üretim kitini (kaynak + betik + ikon) açar.
            if (buildkitResource != null)
            {
                string bkitZip = Path.Combine(baseDir, "buildkit.zip");
                string bkitDir = Path.Combine(baseDir, "buildkit");
                if (!Directory.Exists(bkitDir))
                {
                    if (!File.Exists(bkitZip)) CopyResource(asm, buildkitResource, bkitZip);
                    try
                    {
                        ZipFile.ExtractToDirectory(bkitZip, bkitDir);
                    }
                    catch
                    {
                        try { if (Directory.Exists(bkitDir)) Directory.Delete(bkitDir, true); }
                        catch { }
                        throw;
                    }
                }
            }

            if (!File.Exists(javaExe))
                throw new IOException("Java çalışma zamanı açılamadı: " + javaExe);

            ProcessStartInfo psi = new ProcessStartInfo(javaExe);
            psi.UseShellExecute = false;
            psi.CreateNoWindow = true;
            psi.WorkingDirectory = baseDir;
            psi.Arguments = BuildArguments(args, agentJar);
            Process.Start(psi);
            return 0;
        }
        catch (Exception ex)
        {
            try
            {
                File.AppendAllText(Path.Combine(Path.GetTempPath(), "pfhae-launcher.log"),
                    DateTime.Now.ToString("u") + " " + ex + Environment.NewLine);
            }
            catch { }
            return 1;
        }
    }

    private static string BuildArguments(string[] args, string agentJar)
    {
        StringBuilder sb = new StringBuilder();
        AppendArg(sb, "-jar");
        AppendArg(sb, agentJar);
        if (args != null)
        {
            foreach (string a in args)
            {
                if (!string.IsNullOrEmpty(a)) AppendArg(sb, a);
            }
        }
        return sb.ToString();
    }

    private static void AppendArg(StringBuilder sb, string arg)
    {
        if (sb.Length > 0) sb.Append(' ');
        sb.Append('"');
        sb.Append(arg.Replace("\"", "\\\""));
        sb.Append('"');
    }

    private static void CleanOldRuns(string parent)
    {
        try
        {
            if (!Directory.Exists(parent)) return;
            DateTime cutoff = DateTime.UtcNow.AddDays(-14);
            foreach (string dir in Directory.GetDirectories(parent))
            {
                try
                {
                    if (Directory.GetLastWriteTimeUtc(dir) < cutoff)
                        Directory.Delete(dir, true);
                }
                catch { }
            }
        }
        catch { }
    }
}
