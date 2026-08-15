const WebSocket = require('ws');
const TOKEN = "gah_1111!=':::!='!(8829)";
// wss (TLS) — kendinden imzali sertifika icin rejectUnauthorized=false (test).
const URL = "wss://localhost:5539/ws";
const WSS_OPTS = { rejectUnauthorized: false };

let pass = 0, fail = 0;
function ok(name, cond) {
  if (cond) { pass++; console.log("PASS  " + name); }
  else { fail++; console.log("FAIL  " + name); }
}

function connect(role, id, withToken = true) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(URL, WSS_OPTS);
    const inbox = [];
    ws.on('message', d => inbox.push(JSON.parse(d.toString('utf8'))));
    ws.on('open', () => {
      const m = { type: 'handshake', ver: 1, from: role, role, id };
      if (withToken) m.token = TOKEN;
      ws.send(JSON.stringify(m));
    });
    ws.on('error', reject);
    setTimeout(() => resolve({ ws, inbox }), 700);
  });
}

function typeOf(m, t) { return m && m.type === t; }

(async () => {
  const panel = await connect('panel', 'P1');
  ok("panel handshake_ok aldi", panel.inbox.some(m => typeOf(m, 'handshake_ok')));
  const alist0 = panel.inbox.find(m => typeOf(m, 'agent_list'));
  ok("panel ilk agent_list (bos)", alist0 && Array.isArray(alist0.agents) && alist0.agents.length === 0);

  const t1 = await connect('agent', 'T1', true);
  const alist1 = panel.inbox.filter(m => typeOf(m, 'agent_list')).pop();
  ok("T1 token ile baglandi, agent_list [T1]", alist1 && JSON.stringify(alist1.agents) === JSON.stringify(["T1"]));

  const t2 = await connect('agent', 'T2', true);
  const alist2 = panel.inbox.filter(m => typeOf(m, 'agent_list')).pop();
  ok("T2 token ile baglandi, agent_list [T1,T2]", alist2 && JSON.stringify(alist2.agents) === JSON.stringify(["T1", "T2"]));

  // token'siz agent reddedilmeli (güvenlik)
  const badAgent = await new Promise((resolve, reject) => {
    const ws = new WebSocket(URL, WSS_OPTS);
    ws.on('message', d => { if (JSON.parse(d.toString('utf8')).type === 'handshake_denied') resolve('denied'); });
    ws.on('open', () => ws.send(JSON.stringify({ type: 'handshake', ver: 1, from: 'agent', id: 'BADAGENT' })));
    ws.on('close', c => { if (c === 4401) resolve('closed4401'); });
    setTimeout(() => resolve('timeout'), 1000);
  });
  ok("token'siz agent reddedildi", badAgent === 'denied' || badAgent === 'closed4401');

  panel.ws.send(JSON.stringify({ type: 'list_agents', ver: 1, from: 'panel', to: 'server' }));
  await new Promise(r => setTimeout(r, 300));
  const alist3 = panel.inbox.filter(m => typeOf(m, 'agent_list')).pop();
  ok("list_agents istegi cevap verdi", alist3 && alist3.agents.length === 2);

  panel.ws.send(JSON.stringify({ type: 'cmd', ver: 1, from: 'panel', to: 'T2', cmd: 'echo hello' }));
  await new Promise(r => setTimeout(r, 300));
  const gotT2 = t2.inbox.find(m => m.type === 'cmd');
  ok("T2 hedefli komut T2'ye gitti", gotT2 && gotT2.to === 'T2' && gotT2.cmd === 'echo hello');
  const gotT1 = t1.inbox.find(m => m.type === 'cmd');
  ok("komut T1'e gitmedi", !gotT1);

  panel.ws.send(JSON.stringify({ type: 'cmd', ver: 1, from: 'panel', to: 'agent', cmd: 'x' }));
  await new Promise(r => setTimeout(r, 300));
  ok("to=agent varsayilan role son baglanan agent'a gitti (T2)", t2.inbox.some(m => m.type === 'cmd' && m.cmd === 'x'));

  // hatali token
  const bad = await new Promise((resolve, reject) => {
    const ws = new WebSocket(URL, WSS_OPTS);
    ws.on('message', d => { if (JSON.parse(d.toString('utf8')).type === 'handshake_denied') resolve('denied'); });
    ws.on('open', () => ws.send(JSON.stringify({ type: 'handshake', ver: 1, from: 'panel', id: 'BAD', token: "gah_1111!=" })));
    ws.on('close', (c) => { if (c === 4401) resolve('closed4401'); });
    setTimeout(() => resolve('timeout'), 1000);
  });
  ok("hatali token reddedildi", bad === 'denied' || bad === 'closed4401');

  console.log("\nSonuc: " + pass + " gecti, " + fail + " kaldi");
  process.exit(fail ? 1 : 0);
})().catch(e => { console.error(e); process.exit(1); });
