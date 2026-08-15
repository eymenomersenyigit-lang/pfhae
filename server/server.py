"""PFHAE WS röle sunucusu (Faz 1).

Görevleri:
- WebSocket (WS) yayını (cloudflared ile domain'e açılabilir).
- handshake/token doğrulama.
- panel <-> agent mesaj rölesi (geçici cache dosya aktarımı için alan hazır).
- Bağlanan client'a bildirim (notify) gönderme.

Çalıştırma:
    python server.py [--host 0.0.0.0] [--port 9001] [--path /ws]
"""
import argparse
import asyncio
import json
import time
import uuid
from pathlib import Path

import websockets

ROOT = Path(__file__).resolve().parent.parent
CONFIG_PATH = ROOT / "config" / "settings.json"

DEFAULTS = {
    "host": "0.0.0.0",
    "port": 9001,
    "path": "/ws",
    "token": "gah_1111!=':::!='!(8829)",
    "cache_dir": "server/cache",
}

PROTO_VER = 1


def load_config():
    cfg = dict(DEFAULTS)
    if CONFIG_PATH.exists():
        try:
            cfg.update(json.loads(CONFIG_PATH.read_text(encoding="utf-8")))
        except (json.JSONDecodeError, OSError) as e:
            print(f"[server] config okunamadi, varsayilanlar kullanilacak: {e}")
    return cfg


def msg(mtype, sender, target=None, **extra):
    m = {"type": mtype, "ver": PROTO_VER, "from": sender, "ts": int(time.time() * 1000)}
    if target:
        m["to"] = target
    m.update(extra)
    return json.dumps(m, ensure_ascii=False)


class Relay:
    _cfg = DEFAULTS
    _relay = None

    @classmethod
    def get_current(cls):
        return cls._relay

    @classmethod
    def get_current_cfg(cls):
        return cls._cfg

    def __init__(self, cfg):
        self.cfg = cfg
        self.panel = None      # ws oturumu
        self.agent = None      # ws oturumu
        self.sessions = {}     # id -> ws

    async def register(self, ws, role, sid):
        self.sessions[sid] = ws
        if role == "panel":
            self.panel = ws
        elif role == "agent":
            self.agent = ws
        print(f"[server] {role} baglandi: {sid} ({len(self.sessions)} oturum)")

    def session_id_for(self, ws):
        for sid, w in self.sessions.items():
            if w is ws:
                return sid
        return None

    async def forward(self, data):
        """panel <-> agent mesajını hedef role iletir."""
        m = json.loads(data)
        target = m.get("to")
        if target and target in self.sessions:
            await self.sessions[target].send(data)
            return True
        # to yoksa: panel mesajini agent'a, agent mesajini panel'a gönder
        dest = self.panel if m.get("from") == "agent" else self.agent
        if dest:
            await dest.send(data)
            return True
        return False


async def handler(ws):
    cfg = Relay.get_current_cfg()
    relay = Relay.get_current()
    connected = False
    try:
        async for raw in ws:
            data = raw if isinstance(raw, str) else raw.decode("utf-8")
            try:
                m = json.loads(data)
            except json.JSONDecodeError:
                await ws.send(msg("error", "server", message="invalid json"))
                continue

            t = m.get("type")
            if t == "handshake" and not connected:
                role = m.get("role", m.get("from"))
                sid = m.get("id") or f"id-{uuid.uuid4().hex[:6]}"
                # TÜM roller token doğrulamak zorunda (sahte istemci/agent engeli).
                if m.get("token") != cfg["token"]:
                    print(f"[server] TOKEN HATALI: {sid} reddedildi")
                    await ws.send(msg("handshake_denied", "server"))
                    await ws.close(code=4401, reason="bad token")
                    return
                if m.get("ver") != PROTO_VER:
                    await ws.send(msg("handshake_denied", "server"))
                    await ws.close(code=4402, reason="bad version")
                    return
                await relay.register(ws, role, sid)
                connected = True
                await ws.send(msg("handshake_ok", "server", to=role, id=sid))
                await ws.send(msg("notify", "server", to=role,
                                  level="info",
                                  message="Handshake ok. Yetkiler onay/şifre doğrulaması olmadan açılmaz."))
                if role == "panel" and relay.agent:
                    print("[server] panel <-> agent eslesmesi hazir")
                continue

            if connected:
                # röle: panel <-> agent
                if not await relay.forward(data):
                    await ws.send(msg("error", "server", message="hedef oturum yok"))
            else:
                await ws.send(msg("handshake_denied", "server"))
                await ws.close(code=4400, reason="no handshake")
                return
    except websockets.exceptions.ConnectionClosed:
        pass
    finally:
        for sid, w in list(relay.sessions.items()):
            if w is ws:
                del relay.sessions[sid]
                if relay.panel is ws:
                    relay.panel = None
                if relay.agent is ws:
                    relay.agent = None
                print(f"[server] oturum kapandi: {sid}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host")
    ap.add_argument("--port", type=int)
    ap.add_argument("--path")
    args = ap.parse_args()

    cfg = load_config()
    if args.host:
        cfg["host"] = args.host
    if args.port:
        cfg["port"] = args.port
    if args.path:
        cfg["path"] = args.path

    Relay._cfg = cfg
    Relay._relay = Relay(cfg)

    Path(cfg["cache_dir"]).mkdir(parents=True, exist_ok=True)

    uri = f"ws://{cfg['host']}:{cfg['port']}{cfg['path']}"
    print(f"[server] PFHAE WS röle: {uri}")
    print(f"[server] cache: {Path(cfg['cache_dir']).resolve()}")
    print("[server] cloudflared: cloudflared tunnel --url http://localhost:{}".format(cfg["port"]))

    async def _serve():
        async with websockets.serve(handler, cfg["host"], cfg["port"], max_size=32 * 1024 * 1024):
            await asyncio.Future()

    try:
        asyncio.run(_serve())
    except KeyboardInterrupt:
        print("\n[server] durduruldu")


if __name__ == "__main__":
    main()
