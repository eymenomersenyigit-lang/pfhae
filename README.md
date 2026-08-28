# PFHAE — Deneysel Erişim ve Yönetim Sistemi (v1.5.0)

> **UYARI**: Bu proje YALNIZCA açık kaynaklı, izinli uzaktan yönetim, teknik destek ve eğitim/test ortamında,
> karşılıklı onay veya şifre doğrulaması şartıyla çalışan bir uzaktan yönetim sistemidir.
> **Zararlı yazılım (RAT) veya casus yazılım değildir.** Yetkiler, kullanıcı onayı ve şifre doğrulanmadan devreye girmez.
>
> ⚖️ **YASAL UYARI VE DAVA BİLDİRİMİ (LEGAL DISCLAIMER)**:
> Bu yazılımın izinsiz, gizli veya kötü niyetli amaçlarla (izinsiz kamera/mikrofon kaydı, casusluk, yetkisiz sisteme sızma vb.) kullanılması kesinlikle yasaktır ve suç teşkil eder.
> **Yazılımı zararlı ve izinsiz kullanan şahıslara karşı HUKUKİ DAVA VE CEZAİ SORUŞTURMA AÇILABİLİR.**
> Geliştiriciler, kullanıcıların kötü niyetli ve yetkisiz eylemlerinden hiçbir şekilde sorumlu tutulamaz; tüm yasal sorumluluk kullanan kişiye aittir.

## v1.5.0 Yenilikleri
- **Retro 3D Wave & Aero Glass:** Şeffaf Windows 7 Aero cam efektleri, derin uzay mavisi 3D dalga grid arka planı ve pürüzsüz antialiasing.
- **Tipografi & Emoji Temizliği:** Bozuk karakterler ve emojiler temizlenerek yüksek çözünürlüklü Segoe UI tipografisi uygulandı.
- **3-Strike IP Ban Güvenliği:** 3 hatalı giriş denemesi yapan saldırgan IP adresleri sunucu seviyesinde kalıcı olarak engellenir (masum hesaplar korunur).
- **P2P Lisans & Canlı PfE Coin Pazarı:** Paneller arası dijital lisans transferi ve canlı fiyat/işlem grafiği.
- **Akıllı Agent Seçimi:** Ağ dalgalanmalarında ve liste güncellemelerinde hedef seçimi titreme yapmadan korunur.

## Yapı

```
pfhae/
├── agent/     App 2: Test bilgisayarındaki basit istemci (bildirim + onay ekranı)
├── panel/     App 1: Tester bilgisayarındaki kontrol paneli (exe/jar üretir)
├── server/    WS röle sunucusu (Node.js) + PBKDF2 yetkilendirme & lisans motoru
├── shared/    Ortak kod (şifreli token, protokol, PfDb)
├── docs/      Protokol ve güvenlik dokümanı
├── config/    Örnek ayar dosyaları
└── scripts/   Geliştirme, test ve derleme betikleri
```

## Derleme

- `agent\build.bat` → `agent\dist\agent.jar` (config `agent.json` gömülü, tek jar)
- `agent\embed_config.bat` → güncel `dist\agent.json`'u `dist\agent.jar` içine gömer
- `agent\pack_exe.bat [icon.ico]` → tek dosyalık taşınabilir EXE (winexe, arka planda): `agent\dist\single\pfhae-agent.exe`
- `panel\build.bat` → `panel\dist\panel.jar`
- `panel\build_release.bat` → `panel\dist\panel-release.jar` (panel üretimi için; çalışan `panel.jar`'ı ezmez)
- `panel\embed_config.bat` → güncel `dist\panel.json`'u `dist\panel-release.jar` içine gömer
- `panel\pack_panel.bat [icon.ico]` → tek dosyalık taşınabilir panel EXE: `panel\dist\single\pfhae-panel.exe`
- `server\server.py` doğrudan `python server\server.py` ile çalışır

## Çalıştırma (yerel test)

1. Sunucu (Node, port 5539):
   ```
   cd server
   npm install
   npm start
   ```
   → `ws://localhost:5539/ws`
2. Agent: `java -jar agent\dist\agent.jar` → açılan pencerede **Token** alanına
   tokeni girin (boş bırakılırsa gömülü token kullanılır) → **Bağlan**.
3. Panel: `java -jar panel\dist\panel.jar` → Token alanı + **Sunucuya Bağlan**.
4. Panel'den **Onay İste** → Agent'ta onay ekranı → Onay → kontrol açılır.
5. **Genel** sekmesi: **Komut Gönder** (konsol), **Dosya Gönder**, **Dosya Al**.
6. **Kontrol (F.3)** sekmesi: **Ekranı Al** → ekran gelir, görüntüye tıklayınca
   fare taşınır/tıklar; klavye Yaz ve özel Tuş (ENTER, TAB, F5...) satır.

> cloudflared şimdilik kullanılmıyor; sunucu Node (`server\server.mjs`) ile
> çalışıyor. `server\server.py` yalnızca otomatik testlerin (scripts\*.py)
> kendi içinde kullandığı gömülü test sunucusudur.

Agent'ın dosya işlemleri kendi sandbox klasöründe yapılır; panel indirmeleri
`panel\downloads` içine düşer.

## Windows EXE üretimi

`scripts\build_exe.bat` çalıştırın (jar'ları derler, agent'ı ve paneli tek dosya EXE yapar):
- Panel: `panel\dist\single\pfhae-panel.exe` — **tek dosya, klasör gerekmez**
- Agent: `agent\dist\single\pfhae-agent.exe` — **tek dosya, klasör gerekmez**

Agent tek dosyası çalışınca küçültülmüş JRE'sini (jlink) ve config'i jar içindeki
gömülü kaynaklardan açar (`%LOCALAPPDATA%\pfhae-single\<hash>\`). WS adresi + erişim
şifresi exe'ye gömülüdür; yanına `agent.json` koymanıza gerek yok. Eski sürüm
önbellekleri 14 gün sonra otomatik temizlenir.

**Panel tek dosyası kendi kendine üretim yapabilir:** `pfhae-panel.exe` içinde
kaynak kodu (agent + panel + shared), üretim betikleri, ikonlar ve **javac/jar
içeren küçültülmüş bir JRE** (`buildkit.zip` + `runtime.zip`) gömülüdür. Bu yüzden
"Agent Üret" / "Panel Üret" pencereleri **tek dosya panel exe'den de** çalışır —
kaynak klasöre, kurulu JDK'ya veya ayrı betik dosyalarına gerek yoktur. Üretilen
agent exe, panelin kendi `runtime.zip`'sini yeniden kullandığı için jlink adımını
atlar (yalnızca derler). İkon seçimindeki Windows varsayılan ikonları da
(`agent\icons`) bu kitle birlikte gelir; tek dosya modunda da seçilebilirler.

`build.bat` / `build_release.bat` / `embed_config.bat` / `pack_exe.bat` /
`pack_panel.bat` betikleri isteğe bağlı ortam değişkenlerini destekler (panel bunları
tek dosya modunda otomatik verir):
- `PFHAE_JAVA` → javac/jar için kullanılacak runtime kökü (varsayılan: `PATH`).
- `PFHAE_RUNTIME_ZIP` → hazır `runtime.zip` verildiyse jlink **çalıştırılmaz**, o zip kopyalanır.
- `PFHAE_BUILDKIT_ZIP` → (yalnızca `pack_panel.bat`) hazır `buildkit.zip` verildiyse kaynak ağacından yeniden üretilmez.

Agent `winexe` (konsol yok) olarak derlenir ve `javaw` ile başlar; bu yüzden exe
çalışınca **komut penceresi açılmaz** — agent tamamen arka planda çalışır.
Ajan üretiminde seçilen başlangıç `.bat` ise kendi **ayrı ve görünür** penceresinde
açılır (çalıştığı belli olur).

Ajan üretim penceresi ("Agent Üret") EXE ikonunu seçmeye izin verir: Windows varsayılan
ikonları (`agent\icons\*.ico`, `scripts\extract_default_icons.ps1` ile `imageres.dll` /
`shell32.dll`'den çıkarılır) veya özel bir `.ico` dosyası. Seçilen ikon csc
`/win32icon` ile exe'ye gömülür.

Panel üretim penceresi ("Panel Üret") de aynı ikon seçimini, çıktı türünü (EXE/JAR),
hedef dizini ve WS adresi + panel kimliğini sunar. Üretilen panel kendi `panel.json`
gömülü ayarlarıyla yan dosya istemeden çalışır.

## Oto başlatma (agent)

"Agent Üret" penceresindeki "Oto başlatma" seçeneği config'e `autostart` olarak gömülür:

- **Yok** (`none`): normal modda ekstra işlem yok.
- **Oturum açılışında** (`login`): `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`
  anahtarına kaydeder (yönetici gerekmez).
- **Boot'ta (SYSTEM)** (`boot`): oturum açılmadan çalışan SYSTEM zamanlanmış görev
  (`Register-ScheduledTask -AtStartup -User SYSTEM`) kaydeder. Üretilen agent ilk
  çalıştığında kullanıcıdan yönetici ister (UAC); onaylanırsa yönetici kopya boot
  görevini kaydeder. UAC reddedilirse oturum açılışına düşer ve bir daha istemez
  (elle yönetici olarak çalıştırınca boot'a alınır).

Ayrıca: agent **hangi modda üretilirse üretilsin**, yönetici (admin) olarak
çalıştığında kendini otomatik olarak boot (SYSTEM) başlatmaya alır ve varsa oturum
açılışı kaydını kaldırır (çift başlatmayı önler). Örnek: "Yok" modunda üretilip
panelden yöneticiye yükseltilen agent, yükseltilmiş kopyası üzerinden boot'a kaydolur.

## Geliştirme/test bayrakları (agent)

- `--dev` : imha modunu simüle eder (gerçek silme yapmaz)
- `--autoconnect` : bağlan düğmesi olmadan otomatik bağlanır
- `--auto-approve` : onay isteklerini otomatik onaylar (yalnızca test)
- `--nogui` : pencere açmadan konsola loglar (test/otomasyon)
- `--url wss://...` : sunucu adresi

## Token

Çalışma konumu değişkeni `gah_1111!=':::!='!(8829)` doğrulanmazsa agent kendini imha eder.
Token koddan şifreli (XOR + Base64) saklanır.

## Lisans

Bkz. `LICENSE`. Halka kapalı, kopyalanması yasak, deneysel.
