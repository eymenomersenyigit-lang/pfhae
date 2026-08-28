using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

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

    [StructLayout(LayoutKind.Sequential)]
    private struct MARGINS
    {
        public int cxLeftWidth;
        public int cxRightWidth;
        public int cyTopHeight;
        public int cyBottomHeight;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct AccentPolicy
    {
        public int AccentState;
        public int AccentFlags;
        public uint GradientColor;
        public int AnimationId;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WindowCompositionAttributeData
    {
        public int Attribute;
        public IntPtr Data;
        public int SizeOfData;
    }

    private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

    [DllImport("dwmapi.dll")]
    private static extern int DwmExtendFrameIntoClientArea(IntPtr hwnd, ref MARGINS margins);

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    [DllImport("user32.dll")]
    private static extern int SetWindowCompositionAttribute(IntPtr hwnd, ref WindowCompositionAttributeData data);

    [DllImport("user32.dll")]
    private static extern bool EnumWindows(EnumWindowsProc enumProc, IntPtr lParam);

    [DllImport("user32.dll")]
    private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Auto)]
    private static extern int GetWindowText(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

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

    private static void EnableNativeDwmGlass(IntPtr hwnd)
    {
        try
        {
            // 1. Dark Mode Başlık Çubuğu (Windows 10/11)
            int darkMode = 1;
            DwmSetWindowAttribute(hwnd, 20 /* DWMWA_USE_IMMERSIVE_DARK_MODE */, ref darkMode, sizeof(int));
            DwmSetWindowAttribute(hwnd, 19 /* DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 */, ref darkMode, sizeof(int));

            // 2. Windows 11 Gerçek Acrylic / Mica Cam Arka Planı (DWMWA_SYSTEMBACKDROP_TYPE = 38)
            int backdropAcrylic = 3; // DWMSBT_TRANSIENTWINDOW (Acrylic Cam Bulanıklığı)
            DwmSetWindowAttribute(hwnd, 38 /* DWMWA_SYSTEMBACKDROP_TYPE */, ref backdropAcrylic, sizeof(int));

            // 3. Çerçeveyi pencere içine uzat (Windows 7 Aero Glass / Windows 10/11 DWM)
            MARGINS margins = new MARGINS { cxLeftWidth = -1, cxRightWidth = -1, cyTopHeight = -1, cyBottomHeight = -1 };
            DwmExtendFrameIntoClientArea(hwnd, ref margins);

            // 4. Windows 10 SetWindowCompositionAttribute (Acrylic Blur Behind)
            AccentPolicy policy = new AccentPolicy
            {
                AccentState = 4, // ACCENT_ENABLE_ACRYLICBLURBEHIND
                AccentFlags = 2,
                GradientColor = 0x99110B04 // Derin Gece Mavisi Cam Tonu
            };
            int accentStructSize = Marshal.SizeOf(policy);
            IntPtr accentPtr = Marshal.AllocHGlobal(accentStructSize);
            Marshal.StructureToPtr(policy, accentPtr, false);
            WindowCompositionAttributeData data = new WindowCompositionAttributeData
            {
                Attribute = 19, // WCA_ACCENT_POLICY
                Data = accentPtr,
                SizeOfData = accentStructSize
            };
            SetWindowCompositionAttribute(hwnd, ref data);
            Marshal.FreeHGlobal(accentPtr);
        }
        catch { }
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
            Process proc = Process.Start(psi);

            // Panel çalıştırıldığında yerel HWND'yi bularak DWM Acrylic/Aero Cam bulanıklığı uygula
            if (proc != null && buildkitResource != null)
            {
                Thread glassThread = new Thread(() =>
                {
                    try
                    {
                        for (int attempt = 0; attempt < 80; attempt++)
                        {
                            Thread.Sleep(200);
                            if (proc.HasExited) break;
                            IntPtr foundHwnd = IntPtr.Zero;
                            EnumWindows((hwnd, lParam) =>
                            {
                                GetWindowThreadProcessId(hwnd, out uint pid);
                                if (pid == proc.Id)
                                {
                                    StringBuilder sb = new StringBuilder(256);
                                    GetWindowText(hwnd, sb, 256);
                                    string title = sb.ToString();
                                    if (!string.IsNullOrEmpty(title) && title.Contains("PFHAE"))
                                    {
                                        foundHwnd = hwnd;
                                        return false; // bulundu, döngüyü durdur
                                    }
                                }
                                return true;
                            }, IntPtr.Zero);

                            if (foundHwnd != IntPtr.Zero)
                            {
                                EnableNativeDwmGlass(foundHwnd);
                                break;
                            }
                        }
                    }
                    catch { }
                });
                glassThread.IsBackground = true;
                glassThread.Start();
            }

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
