// PFHAE WS röle sunucusu (Node) — port 5539
//
// Görevleri:
//   - WebSocket (WS) yayını (cloudflared olmadan, yerel).
//   - handshake/token doğrulama (token yalnızca panel için; agent token'sız bağlanır).
//   - panel <-> agent mesaj rölesi (geçici cache dosya aktarımı için alan hazır).
//   - HTTP istek yanıtı: GET /, /status, /health -> JSON/HTML (cloudflared http
//     ingress saglik kontrolu + tarayicidan goruntuleme).
//
// cloudflared ile üç mod da çalışır:
//   a) HTTP/WS ingress:  service: http://localhost:5539
//        -> sunucu plain çalışır (PFHAE_TLS=0); istemci ws:// veya wss://
//        (Cloudflare edge TLS'i kendi sertifikasiyla kapatir, origin plain kalir).
//   b) TCP ingress:      service: tcp://localhost:5539
//        -> ayni plain sunucu; edge istemci TLS'ini kapatip ham baytlari TCP'ye
//        doker. WS upgrade'i TCP uzerinde HTTP olarak gelir (ayni /ws).
//   c) TLS ingress:      service: tls://localhost:5539
//        -> sunucu KENDI TLS'ini acmali (certler mevcutken default wss).
//
// Çalıştırma:
//   cd server
//   npm install
//   npm start        (veya: node server.mjs)   -> certs\pfhae.p12 varsa wss (şifreli)
//   PLAIN (cloudflare tüneli için en basiti):
//     PFHAE_TLS=0 node server.mjs              -> ws://0.0.0.0:5539/ws (TLS yok)
//   cloudflared ingress o zaman: service: http://localhost:5539 (WS upgrade otomatik)

import { createServer } from 'node:http';
import { createServer as createHttpsServer } from 'node:https';
import { readFileSync, existsSync } from 'node:fs';
import { appendFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { WebSocketServer } from 'ws';
import { Account } from './account.mjs';   // hesap otoritesi (Faz 4/7)

Account.load();

const __dirname = dirname(fileURLToPath(import.meta.url));
// Konfigürasyon dışa/içe aktarımına açık (env/argv ile): port, ad, TLS.
const PORT = parseInt(process.env.PFHAE_PORT || process.argv[2] || '5539', 10);
const SERVER_NAME = process.env.PFHAE_NAME || process.argv[3] || 'PFHAE';
const PATH = '/ws';
const PROTO_VER = 1;
// PFHAE_RAWLOG=dosya: sunucunun gördüğü ham çerçeveleri loglar (sunucu-körlük testi).
const RAWLOG = process.env.PFHAE_RAWLOG || '';
function rawTrail(line) {
  if (RAWLOG) {
    try { appendFileSync(RAWLOG, line + '\n'); } catch { }
  }
}

// TLS: server\certs\pfhae.p12 varsa ve PFHAE_TLS=0 değilse wss (şifreli) kullan.
// PFHAE_TLS=1 zorlar. Sertifika üretimi: scripts\gen_certs.ps1
const P12 = join(__dirname, 'certs', 'pfhae.p12');
const P12_PASS = 'pfhae2026';
const TLS = process.env.PFHAE_TLS !== '0' && existsSync(P12);

// ---- token: şifreli (XOR + Base64) saklanır, düz metin kodda yoktur ----
const KEY = 'pfhae24';
const ENCRYPTED = 'FwcAPlQDBUFHVUZfCA5RW09ATQoMQl9B';
function decryptToken() {
  const buf = Buffer.from(ENCRYPTED, 'base64');
  const key = Buffer.from(KEY, 'utf8');
  let out = '';
  for (let i = 0; i < buf.length; i++) {
    out += String.fromCharCode(buf[i] ^ key[i % key.length]);
  }
  return out;
}
const TOKEN = decryptToken();

// ---- çalışma zamanı istatistik günlüğü (panel "Sunucu" görünümüne itilir) ----
const LOG = [];                        // yakın dönem etkinlik günlüğü (yüzük)
const LOG_MAX = 250;
const STAT_SINK = new Set();           // istatistik almak isteyen oturumlar (ws)
let lastStatPush = 0;

// ---- yük tabanlı uyarlanabilir kısma (8c) ----
// Sunucu kendi CPU/bellek yükünü ölçer; yük eşiği aşıldığında ağır canlı yayın
// yapan agent'lara kısma (fps/kalite düşür) uyarısı gönderir; yük azalınca
// geri kaldırır. Amaç: röle sunucusunu boğmadan akışın sürdürülebilir kalması.
const LOAD_SAMPLE_MS = 3000;
const LOAD_CPU_HIGH = 0.85;   // bu CPU kullanımı üzerinde kısma başlar
const LOAD_MEM_HIGH = 0.92;   // bellek bu oranı aşarsa kısma başlar
let serverLoad = 0;           // son ölçülen 0..1 yük derecesi
let loadThrottled = false;    // şu an kısma aktif mi

function memoryPct() {
  try { return process.memoryUsage().rss / require('node:os').totalmem(); }
  catch { return 0; }
}

// CPU yükü ölçümü: process.cpuUsage() farkını gerçek zamanla oranlayarak.
let lastCpuSample = process.cpuUsage();
let lastCpuTime = Date.now();
function sampleCpuLoad() {
  try {
    const now = Date.now();
    const cu = process.cpuUsage();
    const dt = Math.max(1, now - lastCpuTime);
    const user = cu.user - lastCpuSample.user;
    const sys = cu.system - lastCpuSample.system;
    lastCpuSample = cu;
    lastCpuTime = now;
    return Math.min(1, (user + sys) / 1000 / dt);   // 0..~cores
  } catch { return serverLoad; }
}

setInterval(() => {
  const cpu = sampleCpuLoad();
  const mem = memoryPct();
  const want = cpu > LOAD_CPU_HIGH || mem > LOAD_MEM_HIGH;
  if (want !== loadThrottled) {
    loadThrottled = want;
    log('info', `sunucu yuku cpu=${(cpu * 100).toFixed(0)}% mem=${(mem * 100).toFixed(0)}% -> kisma ${want ? 'AKTIF' : 'kapandi'}`);
  }
  serverLoad = Math.max(cpu, mem > LOAD_MEM_HIGH ? LOAD_CPU_HIGH : 0);
  if (loadThrottled) {
    // tüm agent'lara ve panellere kısma uyarısı ("ZORLANIYORUM")
    for (const [sid, s] of sessions) {
      try {
        s.ws.send(msg('live_throttle', 'server', sid, {
          active: '1',
          status: 'ZORLANIYORUM',
          load: (serverLoad * 100).toFixed(0) + '%',
          fps: '15',
          quality: '0.35'
        }));
      } catch { }
    }
  }
}, LOAD_SAMPLE_MS);

function log(level, msg2) {
  const entry = { ts: Date.now(), level, msg: msg2 };
  LOG.push(entry);
  if (LOG.length > LOG_MAX) LOG.shift();
  console.log(`[server] ${msg2}`);
  pushStats(entry);
}

// İstek günlüğü röle/olaylar için kısa helper (tümü job değil, kompakt).
function track(kind, detail) {
  const entry = { ts: Date.now(), level: 'request', msg: `${kind}: ${detail}` };
  LOG.push(entry);
  if (LOG.length > LOG_MAX) LOG.shift();
  pushStats(entry);
}

function sessionsSnap(group) {
  const arr = [];
  for (const [sid, s] of sessions) {
    // Faz 6: başka grubun oturumları görünmez (panel yalnız kendi grubunu görür).
    if (group && (s.group || 'default') !== group) continue;
    arr.push([sid, s.role, s.group || 'default', s.host || '', s.ip || ''].join('|'));
  }
  return arr.join(';');
}

function statMsg(group, snap, logLen) {
  return msg('server_stat', 'server', 'panel', {
    name: SERVER_NAME, port: PORT, tls: TLS ? '1' : '0', path: PATH,
    proto: PROTO_VER,
    uptime: Math.floor((Date.now() - startedAt) / 1000),
    load: serverLoad.toFixed(2),
    throttled: loadThrottled ? '1' : '0',
    sessions: snap || '',
    log: logLen || 0,
    event: '' });
}

// Sessleri panel taraflarına it (en fazla 1 sn'de bir).
// Faz 6 görünmezlik: stat yalnızca role=panel oturumlara gider; sessions listesi
// ve loglar grubuna GÖRE filtrelenir — bir grup başka grubun varlığını göremez.
function pushStats(entry) {
  const now = Date.now();
  if (STAT_SINK.size === 0 || now - lastStatPush < 1000) return;
  lastStatPush = now;
  for (const w of STAT_SINK) {
    try {
      const src = metaOf(w);
      if (!src || src.role !== 'panel') continue;   // stat yalnız panele
      const group = src.group || 'default';
      const snap = sessionsSnap(group);
      if (!w._logSent) {
        const lv = LOG.slice(-180);
        w.send(msg('server_log', 'server', null, { lines: lv.map(e => JSON.stringify(e)).join('\n') }));
        w._logSent = true;
      }
      w.send(msg('server_stat', 'server', 'panel', {
        name: SERVER_NAME, port: PORT, tls: TLS ? '1' : '0', path: PATH,
        proto: PROTO_VER, uptime: Math.floor((Date.now() - startedAt) / 1000),
        sessions: snap,
        event: entry ? JSON.stringify(entry) : '',
      }));
    } catch { }
  }
}

// Oturumlar: id -> { ws, role, group }
const sessions = new Map();
let panel = null;
let agent = null;
const startedAt = Date.now();

function metaOf(w) {
  for (const [sid, s] of sessions) if (s.ws === w) return { sid, ...s };
  return null;
}

function msg(type, sender, target, extra) {
  const m = { ver: PROTO_VER, from: sender, ts: Date.now() };
  if (target) m.to = target;
  if (extra) {
    const copy = { ...extra };
    if (copy.type && copy.type !== type) {
      copy.lic_type = copy.type;
      delete copy.type;
    }
    Object.assign(m, copy);
  }
  m.type = type;
  return JSON.stringify(m);
}

// Bağlı, AYNI gruptaki agent id'lerini panele gönderir (hesap sahipliği ve public izolasyonu).
// info: "id|host|ip|isPublic|owner;..." — panel kayıt defterini günceller.
function sendAgentList(forWs) {
  if (!panel && !forWs) return;
  const target = forWs || panel;
  const src = metaOf(target);
  const ids = [];
  const info = [];
  for (const [sid, s] of sessions) {
    if (s.ws === target) continue;
    if (s.role === 'agent' && (!src || !s.group || src.group === s.group)) {
      const isPublic = Account.isAgentPublic(sid);
      const isOwner = src && src.acct && Account.isBoundTo(src.acct, sid);
      const owner = Account.getOwner(sid) || '';
      // Kesin Gizlilik Kuralı:
      // 1) Agent herkese açıksa (isPublic) -> herkes görür.
      // 2) Agent bir hesaba aitse (owner) -> SADECE o hesabın sahibi (isOwner) görür!
      // 3) Agent sahipsizse (!owner) -> herkes görür (bağlanabilsin diye).
      const visible = isPublic || (owner ? isOwner : true);
      if (visible) {
        ids.push(sid);
        const customName = Account.getAgentName(sid) || '';
        info.push(sid + '|' + (s.host || '?') + '|' + (s.ip || '?') + '|' + (isPublic ? '1' : '0') + '|' + owner + '|' + customName);
      }
    }
  }
  target.send(msg('agent_list', 'server', 'panel', { agents: ids, info: info.join(';') }));
}

// Geçici devir ve bekleyen lisans/ayar aktarım kuyruğu (Agent açılana dek sunucuda tutulur)
const PENDING_HANDOVERS = new Map(); // agentId -> { payload, owner, isPublic, time }
// Anti-spam ve madencilik zorluk takipçisi (kullanıcı -> son ödül zamanı)
const USER_LAST_REWARD = new Map();

// Hedef oturum resmi olan farklı gruptaysa 404'ü anımsatan ayrık kod döner.
function sameGroup(a, b) {
  if (!a || !b) return false;
  return a.group === b.group;
}

// Panellere canlı gerçek hesaplanan PfE Coin piyasa verisini yayar
function broadcastMarketStats() {
  const stats = Account.getMarketStats(sessions.size);
  const data = msg('coin_market_stats', 'server', 'panel', {
    price: String(stats.price),
    change24h: String(stats.change24h),
    high24h: String(stats.high24h),
    low24h: String(stats.low24h),
    volume24h: String(stats.volume24h),
    totalSupply: String(stats.totalSupply),
    totalUsers: String(stats.totalUsers),
    totalAgents: String(stats.totalAgents),
    marketCap: String(stats.marketCap),
    history: (stats.history || []).join(',')
  });
  for (const [sid, s] of sessions) {
    if (s.role === 'panel') {
      try { s.ws.send(data); } catch { }
    }
  }
}

const server = TLS
  ? createHttpsServer({ pfx: readFileSync(P12), passphrase: P12_PASS })
  : createServer();
const wss = new WebSocketServer({ server, path: PATH, maxPayload: 32 * 1024 * 1024 });

// ---- HTTP istekleri (cloudflared http/tcp/tls + tarayici/health kontrol) ----
// WS upgrade'leri yukaridaki WebSocketServer yakalar (path /ws, gerisi 404).
// Normal HTTP istekleri (GET /, /status, /health, tarayici vb.) burada yanitlanir;
// boylece cloudflared http ingress'i ve saglik kontrolu calisir.
const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET,HEAD,OPTIONS',
  'Access-Control-Allow-Headers': '*',
};

function httpJson(res, code, obj) {
  const body = JSON.stringify(obj, null, 2);
  res.writeHead(code, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    ...CORS,
  });
  res.end(body);
}

function httpInfo() {
  // Gizlilik: http yanitinda agent id/ip YOK (yalniz sayilar) — yayin domaini herkese acik olabilir.
  let agents = 0;
  let panels = 0;
  for (const s of sessions.values()) {
    if (s.role === 'agent') agents++;
    else if (s.role === 'panel') panels++;
  }
  return {
    service: 'pfhae-ws-relay',
    name: SERVER_NAME,
    version: PROTO_VER,
    path: PATH,
    tls: TLS,
    proto: TLS ? 'wss' : 'ws',
    port: PORT,
    uptimeSec: Math.floor((Date.now() - startedAt) / 1000),
    sessions: sessions.size,
    agents,
    panels,
    endpoints: { webSocket: PATH, status: '/status', health: '/health' },
  };
}

function readBody(req) {
  return new Promise((resolve) => {
    let data = '';
    req.on('data', (c) => { data += c; if (data.length > 1e6) req.destroy(); });
    req.on('end', () => { try { resolve(JSON.parse(data || '{}')); } catch { resolve({}); } });
    req.on('error', () => resolve({}));
  });
}

server.on('request', (req, res) => {
  let pathname = '/';
  try { pathname = new URL(req.url, 'http://localhost').pathname; } catch { }

  // ---- Hesap ve Piyasa uç noktaları: kayıt, giriş, PfE piyasa istatistiği ----
  if (pathname.endsWith('/api/register') || pathname === '/register') {
    (async () => {
      if (req.method !== 'POST') { httpJson(res, 405, { error: 'POST gerekli' }); return; }
      const body = await readBody(req);
      const r = Account.register(body.username, body.password, body.display);
      if (r.ok) {
        Account.persist();
        broadcastMarketStats();
        httpJson(res, 200, { ok: 1, user: r.user });
      } else {
        httpJson(res, 400, { ok: 0, error: r.error });
      }
    })();
    return;
  }

  if (pathname.endsWith('/api/login') || pathname === '/login') {
    (async () => {
      if (req.method !== 'POST') { httpJson(res, 405, { error: 'POST gerekli' }); return; }
      const body = await readBody(req);
      const clientIp = req.headers['x-forwarded-for'] || req.socket?.remoteAddress || '';
      const r = Account.login(body.username, body.password, clientIp);
      if (r.ok) {
        Account.persist();
        httpJson(res, 200, { ok: 1, user: r.user, display: r.display, token: r.token, credits: r.credits });
      } else {
        Account.persist();
        httpJson(res, r.banned ? 403 : 401, { ok: 0, banned: r.banned ? 1 : 0, error: r.error, attemptsLeft: r.attemptsLeft });
      }
    })();
    return;
  }

  if (pathname.endsWith('/api/market') || pathname === '/market') {
    httpJson(res, 200, Account.getMarketStats(sessions.size));
    return;
  }

  if (req.method === 'OPTIONS') {
    res.writeHead(204, CORS);
    res.end();
    return;
  }
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    httpJson(res, 405, { error: 'method not allowed', method: req.method });
    return;
  }
  if (pathname === '/' && (req.headers.accept || '').includes('text/html') && req.method === 'GET') {
    const body = `<!doctype html><meta charset="utf-8"><title>${SERVER_NAME}</title>
<h1>${SERVER_NAME} — WS röle sunucusu</h1>
<pre>${JSON.stringify(httpInfo(), null, 2)}</pre>
<p>WebSocket baglantisi: <code>${TLS ? 'wss' : 'ws'}://${req.headers.host}${PATH}</code></p>`;
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store', ...CORS });
    res.end(body);
    return;
  }
  if (pathname === '/' || pathname === '/status' || pathname === '/health' || pathname === '/api') {
    httpJson(res, 200, httpInfo());
    return;
  }
  httpJson(res, 404, { error: 'not found', path: pathname, info: httpInfo() });
});

log('info', `HTTP yanit etkin: GET /, /status, /health -> JSON/HTML (${TLS ? 'https' : 'http'}://0.0.0.0:${PORT})`);

wss.on('connection', (ws, req) => {
  const clientIp = req?.headers?.['x-forwarded-for'] || req?.socket?.remoteAddress || '';
  if (Account.isBanned(clientIp)) {
    log('warn', `Banli IP erisim reddedildi (Full Ban): ${clientIp}`);
    try {
      ws.send(msg('handshake_denied', 'server', null, {
        error: 'IP adresiniz veya hesabiniz 3 hatali giris nedeniyle KALICI OLARAK BANLANMISTIR (Full Ban).',
        code: 'FULL_BAN'
      }));
      ws.close(4403, 'full ban');
    } catch { }
    return;
  }

  let connected = false;
  // Kalp atışı: 30 sn'de bir ping; pong gelmezse bağlantı ölü sayılır ve
  // kapatılır. Bu, NAT/idle timeout ile sessizce kopan istemcileri hem
  // sunucuda temizler hem de istemci tarafında yeniden bağlanmayı tetikler.
  let alive = true;
  ws.on('pong', () => { alive = true; });
  const hb = setInterval(() => {
    if (ws.readyState !== ws.OPEN) { clearInterval(hb); return; }
    if (!alive) {
      log('warn', 'kalp atisi yanitlanmadi, olumcul kapatiliyor');
      ws.terminate();
      clearInterval(hb);
      return;
    }
    alive = false;
    try { ws.ping(); } catch { }
  }, 30000);

  ws.on('message', (raw) => {
    const data = raw.toString('utf8');
    let m;
    try {
      m = JSON.parse(data);
    } catch {
      ws.send(msg('error', 'server', null, { message: 'invalid json' }));
      return;
    }
    rawTrail(data);
    const t = m.type;

    if (t === 'handshake' && !connected) {
      const role = m.role || m.from;
      // TÜM roller token doğrulamak zorunda (cloudflared yayınında sahte
      // istemci/agent bağlanmasını engeller). Token; panel ve agent'ta
      // aynı sabitten gelir (agent.json "token" ile ezilebilir).
      if (m.token !== TOKEN) {
        console.log('[server] TOKEN HATALI: reddedildi');
        ws.send(msg('handshake_denied', 'server', null, {}));
        ws.close(4401, 'bad token');
        return;
      }
      if (m.ver !== PROTO_VER) {
        ws.send(msg('handshake_denied', 'server', null, {}));
        ws.close(4402, 'bad version');
        return;
      }
      const sid = m.id || 'id-' + Math.random().toString(16).slice(2, 8);
      const group = String(m.group || 'default');
      // Faz 7: PANEL hesap otoritesiyle doğrulanır; account token'ı geçersizse red.
      // Agent'lar hesaplarına bağlı PANEL'in belirttiği grupla bağlanır; gerçek
      // sahiplik PANEL tarafından bind mesajıyla teyit edilir.
      let acctUser = null;
      if (role === 'panel') {
        acctUser = Account.verify(m.acct);
        if (!acctUser) {
          ws.send(msg('handshake_denied', 'server', null, { error: 'hesap gerekli', code: 'ACCT' }));
          ws.close(4403, 'account required');
          return;
        }
      } else if (role === 'agent') {
        if (m.acct || m.owner) {
          acctUser = (m.acct ? Account.verify(m.acct) : null) || m.owner;
          if (acctUser) {
            Account.bind(acctUser, sid);
            Account.persist();
            log('info', `Agent hesaba otomatik bağlandı: ${sid} -> ${acctUser}`);
          }
        }
      }
      sessions.set(sid, { ws, role, group, host: m.host || '', ip: m.ip || '', acct: acctUser });
      if (role === 'panel') panel = ws;
      else if (role === 'agent') agent = ws;
      connected = true;
      STAT_SINK.add(ws);
      log('info', `${role} baglandi: ${sid} (grup: ${group}, hesap: ${acctUser || '-'}, ${sessions.size} oturum)`);
      ws.send(msg('handshake_ok', 'server', role, { id: sid, group, acct: acctUser }));
      ws.send(msg('notify', 'server', role, {
        level: 'info',
        message: 'Handshake ok. Yetkiler kullanici onayi ve sifre dogrulamasi olmadan acilamaz.',
      }));

      // Agent bağlandığında bekleyen devir / lisans teslimi varsa ilet
      if (role === 'agent') {
        if (PENDING_HANDOVERS.has(sid)) {
          const pending = PENDING_HANDOVERS.get(sid);
          PENDING_HANDOVERS.delete(sid);
          ws.send(msg('agent_handover', 'server', 'agent', {
            owner: pending.owner || '',
            is_public: pending.is_public || '0',
            message: pending.owner === 'everyone' || pending.is_public === '1'
              ? 'Agent herkese açık (everyone) moduna alındı.'
              : `Yeni sahiplik devralındı: [Sahip: ${pending.owner}]`
          }));
          log('info', `Bekleyen devir/lisans teslim edildi: ${sid} -> ${pending.owner}`);
        }
        // Tüm panellere güncel listeyi anında it
        for (const [psid, ps] of sessions) {
          if (ps.role === 'panel') sendAgentList(ps.ws);
        }
        broadcastMarketStats();
      }

      // Faz 6: agent listesi yalnız panele (başka grup/rol varlık sızıntısı yok)
      if (role === 'panel') {
        sendAgentList(ws);
        broadcastMarketStats();
      }
      return;
    }

    if (connected) {
      // canlılık sinyali: röleye takılmadan yutulur (karşı tarafa gürültü olmaz)
      if (t === 'keepalive') return;
      // panel piyasa istatistiğini isteyebilir
      if (t === 'get_market' && m.from === 'panel') {
        const stats = Account.getMarketStats(sessions.size);
        ws.send(msg('coin_market_stats', 'server', 'panel', {
          price: String(stats.price),
          change24h: String(stats.change24h),
          high24h: String(stats.high24h),
          low24h: String(stats.low24h),
          volume24h: String(stats.volume24h),
          totalSupply: String(stats.totalSupply),
          totalUsers: String(stats.totalUsers),
          totalAgents: String(stats.totalAgents),
          marketCap: String(stats.marketCap),
          currency: stats.currency || 'TRY',
          currencySymbol: stats.currencySymbol || '₺',
          history: (stats.history || []).join(',')
        }));
        return;
      }
      // Dijital Lisans üretme / talep etme / listeleme
      if (t === 'create_license' && (m.from === 'panel' || metaOf(ws)?.role === 'panel')) {
        const src = metaOf(ws);
        if (src && src.acct) {
          const r = Account.createLicense(src.acct, m.agent, m.lic_type || m.type_lic || m.perm || 'TAM_YETKI');
          ws.send(msg('license_created', 'server', 'panel', r.ok ? { ok: '1', ...r.license } : { ok: '0', error: r.error }));
          broadcastMarketStats();
        }
        return;
      }
      if (t === 'claim_license' && (m.from === 'panel' || metaOf(ws)?.role === 'panel')) {
        const src = metaOf(ws);
        if (src && src.acct) {
          const r = Account.claimLicense(src.acct, m.code);
          if (r.ok) {
            Account.persist();
            ws.send(msg('license_claimed', 'server', 'panel', { ok: '1', agent: r.agentId, code: r.code, type: r.type, issuer: r.issuer || '' }));
            for (const [psid, ps] of sessions) {
              if (ps.role === 'panel') sendAgentList(ps.ws);
            }
            broadcastMarketStats();
          } else {
            ws.send(msg('license_claimed', 'server', 'panel', { ok: '0', error: r.error }));
          }
        }
        return;
      }
      if (t === 'list_licenses' && (m.from === 'panel' || metaOf(ws)?.role === 'panel')) {
        const lics = Account.listAvailableLicenses();
        ws.send(msg('license_list', 'server', 'panel', { list: JSON.stringify(lics) }));
        return;
      }
      // Agent sahiplik devri (Handover) — çevrimdışıysa sunucu kuyruğuna alınır
      if (t === 'agent_handover' && m.from === 'panel') {
        const target = m.agent || m.to;
        const newOwner = m.new_owner || '';
        const isPub = m.is_public === '1';
        if (target) {
          if (newOwner) Account.bind(newOwner, target);
          if (m.is_public) Account.setAgentVisibility(target, isPub);
          Account.persist();
          if (sessions.has(target)) {
            sessions.get(target).ws.send(msg('agent_handover', 'server', 'agent', {
              owner: newOwner || (isPub ? 'everyone' : ''),
              is_public: isPub ? '1' : '0',
              message: isPub ? 'Agent herkese açık (everyone) moduna alındı.' : `Yeni sahip atandı: ${newOwner}`
            }));
          } else {
            PENDING_HANDOVERS.set(target, {
              owner: newOwner || (isPub ? 'everyone' : ''),
              is_public: isPub ? '1' : '0',
              time: Date.now()
            });
          }
          for (const [psid, ps] of sessions) {
            if (ps.role === 'panel') sendAgentList(ps.ws);
          }
          broadcastMarketStats();
        }
        return;
      }
      // panel agent listesini yeniden isteyebilir (yalnız kendi grubu)
      if (t === 'list_agents' && m.from === 'panel') {
        sendAgentList(ws);
        return;
      }
      // panel agent görünürlüğünü (public/private) değiştirebilir
      if (t === 'agent_set_public' && m.from === 'panel') {
        const agentId = m.agent;
        const isPub = m.is_public === '1' || m.is_public === 'true';
        const src = metaOf(ws);
        if (src && src.acct && Account.isBoundTo(src.acct, agentId)) {
          Account.setAgentVisibility(agentId, isPub);
          Account.persist();
          ws.send(msg('agent_visibility_ok', 'server', 'panel', { agent: agentId, is_public: isPub ? '1' : '0' }));
          for (const [sid, s] of sessions) {
            if (s.role === 'panel') sendAgentList(s.ws);
          }
          broadcastMarketStats();
        } else {
          ws.send(msg('error', 'server', 'panel', {
            message: 'Yetki Hatası: Bu agent sizin hesabınıza ait değil veya sunucuda yetkiniz yok!',
            code: 'NOT_OWNER'
          }));
        }
        return;
      }
      // panel agent adını/etiketini değiştirebilir (sunucuda kalıcı kaydedilir)
      if ((t === 'agent_set_name' || t === 'agent_rename') && m.from === 'panel') {
        const agentId = m.agent || m.target;
        const newName = m.name || '';
        if (agentId) {
          Account.setAgentName(agentId, newName);
          Account.persist();
          log('info', `agent isim guncellendi: [${agentId}] -> ${newName}`);
          ws.send(msg('agent_name_ok', 'server', 'panel', { agent: agentId, name: newName }));
          for (const [sid, s] of sessions) {
            if (s.role === 'panel') sendAgentList(s.ws);
          }
        }
        return;
      }
      // panel cüzdan / PfE coin senkronizasyonu veya ödülü isteyebilir (Anti-Spam ve Zorluk Korumalı)
      if (t === 'coin_reward' && m.from === 'panel') {
        const src = metaOf(ws);
        if (src && src.acct) {
          const reqAmt = parseInt(m.amount || '3', 10);
          if (reqAmt > 0) {
            const now = Date.now();
            const last = USER_LAST_REWARD.get(src.acct) || 0;
            let actualAmt = reqAmt;
            if (now - last < 15000) {
              // 15 saniyeden hızlı gelen ardışık madencilik isteklerini 1'e kıs
              actualAmt = Math.min(actualAmt, 1);
            } else {
              actualAmt = Math.min(actualAmt, 10);
            }
            USER_LAST_REWARD.set(src.acct, now);
            Account.credit(src.acct, actualAmt);
            Account.persist();
          }
          ws.send(msg('coin_balance', 'server', 'panel', { balance: Account.balance(src.acct), credits: Account.balance(src.acct) }));
          broadcastMarketStats();
        }
        return;
      }
      // panel sunucu istatistiğini isteyebilir (yalnız kendi grubu)
      if (t === 'server_info' && m.from === 'panel') {
        STAT_SINK.add(ws);
        const src = metaOf(ws);
        ws.send(statMsg(src ? src.group : 'default', sessionsSnap(src ? src.group : 'default'), LOG.length));
        return;
      }
      // röle: panel <-> agent (grup izolasyonu + hedef kontrolü)
      // Faz 6  görünmezlik: başka gruptaki hedef "yok" (NOT_FOUND) gibi davranır;
      // böylece saldırgan hedefin varlığını grup ayrımıyla öğrenemez (404/409).
      const target = m.to;
      if (target && sessions.has(target)) {
        const src = metaOf(ws);
        const dest = sessions.get(target);
        if (src && dest && !sameGroup(src, dest)) {
          ws.send(msg('error', 'server', null, { message: 'hedef oturum yok', code: 'NOT_FOUND' }));
          return;
        }
        // Faz 4: panel hesabıyla hangi agent'a erişirse onu hesabına bağla.
        if (src && src.role === 'panel' && src.acct) {
          Account.bind(src.acct, target);
          Account.persist();
        }
        track('relay', `${(m.from || '?')}->${target}:${m.type}`);
        dest.ws.send(data);
        return;
      }
      const dest = m.from === 'agent' ? panel : agent;
      if (dest) {
        const src = metaOf(ws);
        const dst = metaOf(dest);
        if (src && dst && !sameGroup(src, dst)) {
          ws.send(msg('error', 'server', null, { message: 'hedef oturum yok', code: 'NOT_FOUND' }));
          return;
        }
        track('relay', (m.from || '?') + '->' + (m.to || 'panel') + ':' + m.type);
        dest.send(data);
        return;
      }
      ws.send(msg('error', 'server', null, { message: 'hedef oturum yok', code: 'NOT_FOUND' }));
    } else {
      ws.send(msg('handshake_denied', 'server', null, {}));
      ws.close(4000, 'no handshake');
    }
  });

  ws.on('close', () => {
    clearInterval(hb);
    STAT_SINK.delete(ws);
    for (const [sid, s] of sessions) {
      if (s.ws === ws) {
        sessions.delete(sid);
        if (panel === ws) panel = null;
        if (agent === ws) agent = null;
        log('info', `oturum kapandi: ${sid}`);
      }
    }
    for (const [psid, ps] of sessions) {
      if (ps.role === 'panel') sendAgentList(ps.ws);
    }
  });
});

server.listen(PORT, () => {
  log('info', `PFHAE WS${TLS ? 'S' : ''} '${SERVER_NAME}' (Node) royle: ${TLS ? 'wss' : 'ws'}://0.0.0.0:${PORT}${PATH}`);
  console.log(`[server] PFHAE WS${TLS ? 'S' : ''} (Node) royle: ${TLS ? 'wss' : 'ws'}://0.0.0.0:${PORT}${PATH}`);
});