import fs from 'fs';
import path from 'path';

const REPO = 'eymenomersenyigit-lang/pfhae';
const TAG = 'v1.5.0';
const RELEASE_NAME = 'PFHAE v1.5.0 — Aero Glass, 3-Strike IP Ban & P2P Licenses';

const RELEASE_NOTES = `## PFHAE v1.5.0 — Retro Workstation Edition

### Yenilikler ve Gelistirmeler:
- **Retro 3D Wave & Aero Glass:** Seffaf Windows 7 Aero cam efektleri, derin uzay mavisi 3D grid dalga arka plani ve puruzsuz antialiased render motoru.
- **Temiz Tipografi & Emoji Temizligi:** Swing arayuzundeki tum bozuk emoji ve semboller kaldirildi; yuksek netlikli Segoe UI tipografisi uygulandi.
- **3-Strike IP Ban Guvenligi:** 3 kez hatali sifre/giris yapan saldirgan IP adresleri sunucu seviyesinde kalici olarak engellenir (masum hesaplar korunur).
- **P2P Lisans & Canli PfE Coin Pazari:** Paneller arasi dijital lisans transferi ve canli fiyat/islem grafigi.
- **Akilli Agent Secimi & Kararlilik:** Ag dalgalanmalarinda ve liste guncellemelerinde hedef secimi titreme yapmadan korunur.
- **Tek Dosya EXE:** Harici bagimlilik veya JVM kurulumu gerektirmeyen tasinabilir pfhae-panel.exe ve pfhae-agent.exe.

### Dosyalar:
- \`pfhae-panel.exe\` (Tek dosya kontrol paneli)
- \`pfhae-agent.exe\` (Tek dosya ajan istemcisi)
`;

async function publish(token) {
  if (!token) {
    console.error('Kullanim: node scripts/publish_release.mjs <GITHUB_TOKEN>');
    process.exit(1);
  }

  console.log(`[RELEASE] ${REPO} icin ${TAG} surumu olusturuluyor...`);

  const res = await fetch(`https://api.github.com/repos/${REPO}/releases`, {
    method: 'POST',
    headers: {
      'Authorization': `token ${token}`,
      'Accept': 'application/vnd.github.v3+json',
      'User-Agent': 'PFHAE-Release-Bot',
      'Content-Type': 'application/json'
    },
    body: JSON.stringify({
      tag_name: TAG,
      target_commitish: 'main',
      name: RELEASE_NAME,
      body: RELEASE_NOTES,
      draft: false,
      prerelease: false
    })
  });

  const rel = await res.json();
  if (!res.ok) {
    console.error('[HATA] Release olusturulamadi:', rel);
    process.exit(1);
  }

  console.log(`[RELEASE] Release olusturuldu: ${rel.html_url}`);
  const uploadUrl = rel.upload_url.replace('{?name,label}', '');

  const panelExePath = path.resolve('panel/dist/single/pfhae-panel.exe');
  if (fs.existsSync(panelExePath)) {
    console.log('[RELEASE] pfhae-panel.exe yukleniyor...');
    const data = fs.readFileSync(panelExePath);
    const upRes = await fetch(`${uploadUrl}?name=pfhae-panel.exe`, {
      method: 'POST',
      headers: {
        'Authorization': `token ${token}`,
        'Content-Type': 'application/octet-stream',
        'User-Agent': 'PFHAE-Release-Bot'
      },
      body: data
    });
    if (upRes.ok) console.log('[RELEASE] pfhae-panel.exe basariyla yuklendi!');
    else console.error('[HATA] pfhae-panel.exe yuklenemedi:', await upRes.text());
  }

  const agentExePath = path.resolve('agent/dist/single/pfhae-agent.exe');
  if (fs.existsSync(agentExePath)) {
    console.log('[RELEASE] pfhae-agent.exe yukleniyor...');
    const data = fs.readFileSync(agentExePath);
    const upRes = await fetch(`${uploadUrl}?name=pfhae-agent.exe`, {
      method: 'POST',
      headers: {
        'Authorization': `token ${token}`,
        'Content-Type': 'application/octet-stream',
        'User-Agent': 'PFHAE-Release-Bot'
      },
      body: data
    });
    if (upRes.ok) console.log('[RELEASE] pfhae-agent.exe basariyla yuklendi!');
    else console.error('[HATA] pfhae-agent.exe yuklenemedi:', await upRes.text());
  }

  console.log('\n[TAMAMLANDI] v1.5.0 Release yayinda!');
}

const token = process.argv[2] || process.env.GITHUB_TOKEN;
publish(token);
