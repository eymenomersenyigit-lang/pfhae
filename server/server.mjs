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
  const m = { type, ver: PROTO_VER, from: sender, ts: Date.now() };
  if (target) m.to = target;
  Object.assign(m, extra || {});
  return JSON.stringify(m);
}

// Bağlı, AYNI gruptaki agent id'lerini panele gönderir (grup izolasyonu).
// info: "id|host|ip;id|host|ip;..." — panel kayıt defterini günceller.
function sendAgentList(forWs) {
  if (!panel && !forWs) return;
  const target = forWs || panel;
  const src = metaOf(target);
  const ids = [];
  const info = [];
  for (const [sid, s] of sessions) {
    if (s.ws === target) continue;
    if (s.role === 'agent' && (!src || !s.group || src.group === s.group)) {
      ids.push(sid);
      info.push(sid + '|' + (s.host || '?') + '|' + (s.ip || '?'));
    }
  }
  target.send(msg('agent_list', 'server', 'panel', { agents: ids, info: info.join(';') }));
}

// Hedef oturum resmi olan farklı gruptaysa 404'ü anımsatan ayrık kod döner.
function sameGroup(a, b) {
  if (!a || !b) return false;
  return a.group === b.group;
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

server.on('request', (req, res) => {
  if (req.method === 'OPTIONS') {
    res.writeHead(204, CORS);
    res.end();
    return;
  }
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    httpJson(res, 405, { error: 'method not allowed', method: req.method });
    return;
  }
  let pathname = '/';
  try { pathname = new URL(req.url, 'http://localhost').pathname; } catch { }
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

wss.on('connection', (ws) => {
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
      sessions.set(sid, { ws, role, group, host: m.host || '', ip: m.ip || '' });
      if (role === 'panel') panel = ws;
      else if (role === 'agent') agent = ws;
      connected = true;
      STAT_SINK.add(ws);
      log('info', `${role} baglandi: ${sid} (grup: ${group}, ${sessions.size} oturum)`);
      ws.send(msg('handshake_ok', 'server', role, { id: sid, group }));
      ws.send(msg('notify', 'server', role, {
        level: 'info',
        message: 'Handshake ok. Yetkiler kullanici onayi ve sifre dogrulamasi olmadan acilamaz.',
      }));
      // Faz 6: agent listesi yalnız panele (başka grup/rol varlık sızıntısı yok)
      if (role === 'panel') sendAgentList(ws);
      return;
    }

    if (connected) {
      // canlılık sinyali: röleye takılmadan yutulur (karşı tarafa gürültü olmaz)
      if (t === 'keepalive') return;
      // panel agent listesini yeniden isteyebilir (yalnız kendi grubu)
      if (t === 'list_agents' && m.from === 'panel') {
        sendAgentList(ws);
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
    sendAgentList(panel);
  });
});

server.listen(PORT, () => {
  log('info', `PFHAE WS${TLS ? 'S' : ''} '${SERVER_NAME}' (Node) royle: ${TLS ? 'wss' : 'ws'}://0.0.0.0:${PORT}${PATH}`);
  console.log(`[server] PFHAE WS${TLS ? 'S' : ''} (Node) royle: ${TLS ? 'wss' : 'ws'}://0.0.0.0:${PORT}${PATH}`);
});