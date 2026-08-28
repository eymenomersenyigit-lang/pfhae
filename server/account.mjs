// PFHAE hesap/sınıf yönetimi — sunucu tarafı hesap otoritesi (Faz 4/7).
//
// Sunucu, hesap sahipliğinin tek yetkili kaynağıdır:
//   - kayıt (register), giriş (login), oturum belirteci (token) doğrulama
//   - hesaba bağlı agent kimliklerinin tabanlı gruplaması
//   - bakiye / PfE coin cüzdanı (lisans/slot sayacı amaçlı iç operasyonel kredi)
//
// Güvenlik modeli:
//   - Şifreler asla düz metin saklanmaz; PBKDF2-SHA256 (tuz + iterasyon) ile
//     hashlenir. Cevapsız, yalnızca doğrulama için kullanılır.
//   - Hesap deposu diskte AES-256-GCM ile şifrelenir; anahtar SUNUCU tarafındaki
//     ortam değişkeninden (PFHAE_ACCT_KEY) türetilir. Bu anahtar, kullanıcının
//     PANEL .DB anahtarıyla İLGİSİZDİR ve kodda/sıralı "create server" içinde
//     asla bulunmaz — yalnızca server'ı çalıştıran kişinin env'sinde durur.
//
// Bu modül bir framework (Express gibi) değil, doğrudan server.mjs tarafından
// çağrılan küçük pure-Node yardımcıları sağlar.

import { createHash, randomBytes, createCipheriv, createDecipheriv, timingSafeEqual, pbkdf2Sync } from 'node:crypto';
import { readFileSync, writeFileSync, existsSync, mkdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const __dirname = dirname(fileURLToPath(import.meta.url));

// Hesap deposu dosyası; anahtar env'den gelir, dosyada değil.
const ACCT_FILE = process.env.PFHAE_ACCT_FILE || join(__dirname, 'accounts.db');
// Şifreli depo anahtarı: PFHAE_ACCT_KEY yoksa üretip bir dosyaya yazarız ki
// hiçbir gizli sabit kodda olmasın. (Yalnızca sunucuyu çalıştıran kişi görür.)
function accountKey() {
  let k = process.env.PFHAE_ACCT_KEY;
  if (!k) {
    const keyfile = join(__dirname, 'certs', 'acct.key');
    try {
      if (existsSync(keyfile)) {
        k = readFileSync(keyfile, 'utf8').trim();
      } else {
        mkdirSync(join(__dirname, 'certs'), { recursive: true });
        k = randomBytes(32).toString('hex');
        writeFileSync(keyfile, k, { mode: 0o600 });
      }
    } catch (e) {
      k = randomBytes(32).toString('hex'); // en kötü durum: rastgele (oturumluk)
    }
  }
  return createHash('sha256').update(k).digest();
}

function aesKey() { return accountKey(); }

function encryptStore(plain) {
  const iv = randomBytes(12);
  const c = createCipheriv('aes-256-gcm', aesKey(), iv);
  const enc = Buffer.concat([c.update(plain, 'utf8'), c.final()]);
  const tag = c.getAuthTag();
  return iv.toString('base64') + '.' + tag.toString('base64') + '.' + enc.toString('base64');
}

function decryptStore(b64) {
  try {
    const [ivb, tagb, datab] = b64.split('.');
    const d = createDecipheriv('aes-256-gcm', aesKey(), Buffer.from(ivb, 'base64'));
    d.setAuthTag(Buffer.from(tagb, 'base64'));
    return Buffer.concat([d.update(Buffer.from(datab, 'base64')), d.final()]).toString('utf8');
  } catch { return null; }
}

// ---- depo: users / binding / credits (balances) ----
let store = { users: {}, bindings: {} };
let dirty = false;

function load() {
  try {
    if (!existsSync(ACCT_FILE)) return;
    const raw = readFileSync(ACCT_FILE, 'utf8').trim();
    const plain = decryptStore(raw);
    if (!plain) { console.log('[acct] depo çözülemedi (anahtar hatalı?) — boş başlanıyor'); return; }
    store = JSON.parse(plain);
  } catch (e) {
    console.log('[acct] depo yüklenemedi:', e.message);
  }
}

function persist() {
  try {
    writeFileSync(ACCT_FILE, encryptStore(JSON.stringify(store, null, 2)));
  } catch (e) {
    console.log('[acct] depo yazılamadı:', e.message);
  }
}

// ---- şifre hash ----
function hashPw(pw, salt) {
  return pbkdf2Sync(pw, salt, 120000, 32, 'sha256').toString('hex');
}

// ---- dışa açık API (server.mjs çağırır) ----
export const Account = {
  load, persist, dirty,

  storeRef() { return store; },

  // Kayıt: kullanıcı adı varsa false.
  register(username, password, displayName) {
    const u = String(username || '').trim().toLowerCase();
    if (!u || u.length < 3) return { ok: false, error: 'kullanici adi en az 3 karakter' };
    if (store.users[u]) return { ok: false, error: 'kullanici zaten var' };
    if (!password || password.length < 6) return { ok: false, error: 'sifre en az 6 karakter' };
    const salt = randomBytes(16).toString('hex');
    store.users[u] = {
      display: String(displayName || username),
      salt,
      hash: hashPw(password, salt),
      created: Date.now(),
      credits: 0,                 // PfE iç operasyonel kredi
    };
    dirty = true;
    return { ok: true, user: u };
  },

  // Ban kontrolü (Yalnızca saldırgan IP adresini denetler)
  isBanned(ip) {
    if (!store.bans) store.bans = { ips: [], users: [] };
    const cleanIp = String(ip || '').replace('::ffff:', '').trim();
    if (cleanIp && store.bans.ips && store.bans.ips.includes(cleanIp)) return true;
    return false;
  },

  // 3 Yanlış Girişte IP'ye Full Ban Uygulama (Masum kullanıcı hesapları korunur)
  recordFailedLogin(ip) {
    if (!store.failedLogins) store.failedLogins = {};
    if (!store.bans) store.bans = { ips: [], users: [] };
    const cleanIp = String(ip || '').replace('::ffff:', '').trim();

    let ipCount = 0;
    if (cleanIp) {
      ipCount = (store.failedLogins['ip:' + cleanIp] || 0) + 1;
      store.failedLogins['ip:' + cleanIp] = ipCount;
      if (ipCount >= 3 && !store.bans.ips.includes(cleanIp)) {
        store.bans.ips.push(cleanIp);
        dirty = true;
      }
    }

    dirty = true;
    return { count: ipCount, banned: ipCount >= 3 };
  },

  clearFailedLogin(ip) {
    if (!store.failedLogins) return;
    const cleanIp = String(ip || '').replace('::ffff:', '').trim();
    if (cleanIp) delete store.failedLogins['ip:' + cleanIp];
    dirty = true;
  },

  // Giriş: doğrulama; 3 yanlış girişte saldıran IP'ye otomatik FULL BAN uygular.
  login(username, password, clientIp) {
    const u = String(username || '').trim().toLowerCase();
    const cleanIp = String(clientIp || '').replace('::ffff:', '').trim();

    if (this.isBanned(cleanIp)) {
      return { ok: false, banned: true, error: '3 hatali giris nedeniyle bu IP adresi KALICI OLARAK BANLANDI (Full Ban).' };
    }

    const rec = store.users[u];
    if (!rec) {
      const fail = this.recordFailedLogin(cleanIp);
      if (fail.banned) {
        return { ok: false, banned: true, error: '3 kez hatali giris yapildi: IP adresiniz KALICI OLARAK BANLANDI (Full Ban)!' };
      }
      return { ok: false, attemptsLeft: Math.max(0, 3 - fail.count), error: `Kullanici bulunamadi! (Kalan deneme hakki: ${3 - fail.count})` };
    }

    const got = hashPw(password, rec.salt);
    const a = Buffer.from(rec.hash, 'hex');
    const b = Buffer.from(got, 'hex');
    if (a.length !== b.length || !timingSafeEqual(a, b)) {
      const fail = this.recordFailedLogin(cleanIp);
      if (fail.banned) {
        return { ok: false, banned: true, error: '3 kez hatali sifre girildi: IP adresiniz KALICI OLARAK BANLANDI (Full Ban)!' };
      }
      return { ok: false, attemptsLeft: Math.max(0, 3 - fail.count), error: `Sifre hatali! (Kalan deneme hakki: ${3 - fail.count})` };
    }

    // Başarılı giriş: IP sayacını sıfırla
    this.clearFailedLogin(cleanIp);
    const tok = randomBytes(24).toString('hex');
    rec.session = { tok, exp: Date.now() + 24 * 3600 * 1000 };
    dirty = true;
    return { ok: true, user: u, display: rec.display, token: tok, credits: rec.credits };
  },

  // Token ile kimliği ispatla; geçerliyse kullanıcı adını döner.
  verify(token) {
    if (!token) return null;
    for (const [u, r] of Object.entries(store.users)) {
      if (r.session && r.session.tok === token && r.session.exp > Date.now()) return u;
    }
    return null;
  },

  // Agent kimliğini hesaba bağla (hesap = fleete sahiplik).
  bind(user, agentId) {
    if (!store.users[user] || !agentId) return false;
    const currentOwner = this.getOwner(agentId);
    const isPub = this.isAgentPublic(agentId);
    // Eğer agent zaten başka bir kullanıcıya aitse ve herkese açık değilse, zorla bağlanamaz!
    if (currentOwner && currentOwner !== user && !isPub) {
      return false;
    }
    if (!store.bindings[user]) store.bindings[user] = [];
    if (!store.bindings[user].includes(agentId)) {
      store.bindings[user].push(agentId);
      // Yeni agent bağlandığında hesaba +20 PfE coin ödülü
      this.credit(user, 20);
    }
    dirty = true;
    return true;
  },

  isBoundTo(user, agentId) {
    if (!store.bindings[user] || !agentId) return false;
    const lower = String(agentId).toLowerCase();
    return store.bindings[user].some(id => String(id).toLowerCase() === lower);
  },

  getOwner(agentId) {
    if (!agentId) return null;
    const lower = String(agentId).toLowerCase();
    for (const [u, list] of Object.entries(store.bindings || {})) {
      if (Array.isArray(list) && list.some(id => String(id).toLowerCase() === lower)) return u;
    }
    return null;
  },

  getAgents(user) {
    if (!user || !store.bindings || !store.bindings[user]) return [];
    return [...store.bindings[user]];
  },

  // Agent'ı herkese açık (public) veya gizli (private) yapma
  setAgentVisibility(agentId, isPublic) {
    if (!agentId) return;
    const lower = String(agentId).toLowerCase();
    if (!store.publicAgents) store.publicAgents = [];
    if (isPublic) {
      if (!store.publicAgents.some(id => String(id).toLowerCase() === lower)) {
        store.publicAgents.push(agentId);
      }
    } else {
      store.publicAgents = store.publicAgents.filter(id => String(id).toLowerCase() !== lower);
    }
    dirty = true;
  },

  isAgentPublic(agentId) {
    if (!agentId || !store.publicAgents) return false;
    const lower = String(agentId).toLowerCase();
    return store.publicAgents.some(id => String(id).toLowerCase() === lower);
  },

  // Agent özel isim/alias saklama (Sunucu kalıcı veritabanı)
  setAgentName(agentId, name) {
    if (!agentId) return;
    const lower = String(agentId).toLowerCase();
    if (!store.agentNames) store.agentNames = {};
    if (name && name.trim()) {
      store.agentNames[lower] = name.trim();
    } else {
      delete store.agentNames[lower];
    }
    dirty = true;
  },

  getAgentName(agentId) {
    if (!agentId || !store.agentNames) return '';
    const lower = String(agentId).toLowerCase();
    return store.agentNames[lower] || '';
  },

  // Bakiye (PfE Coin) işlemleri; eksiye düşmez.
  credit(user, amount) {
    const r = store.users[user];
    if (!r) return false;
    r.credits = Math.max(0, (r.credits || 0) + (amount || 20));
    dirty = true;
    return true;
  },

  debet(user, amount) {
    const r = store.users[user];
    if (!r) return false;
    if ((r.credits || 0) < amount) return false;
    r.credits -= amount;
    dirty = true;
    return true;
  },

  balance(user) {
    const r = store.users[user];
    return r ? (r.credits || 0) : 0;
  },

  // ---- Dijital Lisans Yönetimi (Lisans Paylaşımı & Hak Devri) ----
  createLicense(user, agentId, type = 'TAM_YETKI_PROFILI') {
    if (!store.users[user] || !agentId) return { ok: false, error: 'kullanici veya agent gecersiz' };
    if (!store.licenses) store.licenses = {};
    if (!store.licenses[user]) store.licenses[user] = [];
    
    const shortId = String(agentId).replace(/[^a-zA-Z0-9]/g, '').substring(0, 6).toUpperCase() || 'AGENT';
    const shortUser = String(user).substring(0, 6).toUpperCase();
    const code = `PFHAE-LIC-${shortId}-${shortUser}-${randomBytes(3).toString('hex').toUpperCase()}`;
    
    const lic = {
      code,
      agentId,
      issuer: user,
      type: String(type || 'TAM_YETKI_PROFILI'),
      created: Date.now()
    };
    store.licenses[user].push(lic);
    dirty = true;
    return { ok: true, license: lic };
  },

  claimLicense(user, licenseCode) {
    if (!store.users[user]) return { ok: false, error: 'kullanici gecersiz' };
    const code = String(licenseCode || '').trim().toUpperCase();
    if (!code) return { ok: false, error: 'lisans kodu bos' };

    let foundLic = null;
    for (const [owner, list] of Object.entries(store.licenses || {})) {
      if (Array.isArray(list)) {
        const item = list.find(l => l.code === code);
        if (item) { foundLic = item; break; }
      }
    }

    if (!foundLic) {
      // Eğer doğrudan formatlı bir lisans koduysa doğrula ve bağla
      if (code.startsWith('PFHAE-LIC-')) {
        const parts = code.split('-');
        const agentId = parts[2] || 'agent';
        const owner = this.getOwner(agentId);
        const isPub = this.isAgentPublic(agentId);
        // Eğer agent başka bir kullanıcıya aitse ve HERKESE AÇIK DEĞİLSE, yetkisiz kodla alınamaz!
        if (owner && owner !== user && !isPub) {
          return { ok: false, error: `Bu agent [${owner}] kullanıcısına özeldir ve kilitlidir. Sahibi lisans vermeden devralınamaz!` };
        }
        this.bind(user, agentId);
        this.credit(user, 20);
        return { ok: true, agentId, code, type: 'GENEL_LISANS' };
      }
      return { ok: false, error: 'lisans kodu bulunamadi veya gecersiz' };
    }

    // Lisansı kullanıcıya bağla ve +20 PfE coin ödülü ver
    if (!store.bindings[user]) store.bindings[user] = [];
    if (!store.bindings[user].includes(foundLic.agentId)) {
      store.bindings[user].push(foundLic.agentId);
    }
    this.credit(user, 20);
    dirty = true;
    return { ok: true, agentId: foundLic.agentId, code: foundLic.code, type: foundLic.type, issuer: foundLic.issuer };
  },

  listAvailableLicenses() {
    const list = [];
    for (const [owner, licList] of Object.entries(store.licenses || {})) {
      if (Array.isArray(licList)) {
        for (const lic of licList) {
          list.push({ ...lic, isPublic: this.isAgentPublic(lic.agentId) });
        }
      }
    }
    return list;
  },

  // PfE Coin Türk Lirası (₺ / TRY) Gerçek Piyasa Değeri ve Algoritmik Fiyat Hesaplaması:
  // - Toplam arz (tüm hesaplardaki coinlerin toplamı)
  // - Kayıtlı ve aktif agent sayısı (ağ talebi ve fayda)
  // - Toplam kullanıcı sayısı ve dolaşımdaki likidite
  getMarketStats(activeSessionsCount = 0) {
    let totalSupply = 0;
    let totalUsers = Object.keys(store.users || {}).length;
    let totalAgents = 0;
    for (const list of Object.values(store.bindings || {})) {
      if (Array.isArray(list)) totalAgents += list.length;
    }
    for (const u of Object.values(store.users || {})) {
      totalSupply += (u.credits || 0);
    }
    const effectiveSupply = Math.max(50, totalSupply);
    
    // Ağ Piyasa Değeri (Market Cap - Türk Lirası / TRY):
    // ₺3.500 taban rezerv + coin başına ₺2.80 + agent başına ₺125.00 + kullanıcı başına ₺75.00 + anlık oturumlar
    const basePoolTRY = 3500.0;
    const marketCapTRY = basePoolTRY + (totalSupply * 2.8) + (totalAgents * 125.0) + (totalUsers * 75.0) + (activeSessionsCount * 50.0);
    let currentPriceTRY = marketCapTRY / effectiveSupply;
    
    // Saatlik hafif piyasa dalgalanması (gerçekçi mikro oynaklık)
    const hourMod = Math.sin((Date.now() / 1800000) * Math.PI) * 0.85;
    currentPriceTRY = Math.max(1.0, Number((currentPriceTRY + hourMod).toFixed(2)));

    if (!store.priceHistory) store.priceHistory = [];
    const now = Date.now();
    const lastPoint = store.priceHistory[store.priceHistory.length - 1];
    if (!lastPoint || now - lastPoint.t > 15000 || Math.abs(lastPoint.p - currentPriceTRY) > 0.1) {
      store.priceHistory.push({ t: now, p: currentPriceTRY });
      if (store.priceHistory.length > 80) store.priceHistory.shift();
      dirty = true;
    }

    let min24 = currentPriceTRY;
    let max24 = currentPriceTRY;
    for (const pt of store.priceHistory) {
      if (pt.p < min24) min24 = pt.p;
      if (pt.p > max24) max24 = pt.p;
    }
    const firstPrice = store.priceHistory[0] ? store.priceHistory[0].p : currentPriceTRY;
    const change24 = firstPrice > 0 ? ((currentPriceTRY - firstPrice) / firstPrice) * 100 : 0;

    return {
      currency: 'TRY',
      currencySymbol: '₺',
      price: currentPriceTRY,
      change24h: Number(change24.toFixed(2)),
      high24h: Number(Math.max(max24, currentPriceTRY * 1.04).toFixed(2)),
      low24h: Number(Math.min(min24, currentPriceTRY * 0.96).toFixed(2)),
      volume24h: (totalSupply * 420) + (totalAgents * 1800) + 8500,
      totalSupply,
      totalUsers,
      totalAgents,
      activeSessions: activeSessionsCount,
      marketCap: Number((currentPriceTRY * effectiveSupply).toFixed(2)),
      history: store.priceHistory.map(pt => pt.p)
    };
  },

  getUser(user) { return store.users[user] ? { ...store.users[user] } : null; },
  listUsers() { return Object.entries(store.users).map(([u, r]) => ({ user: u, display: r.display })); },
};
