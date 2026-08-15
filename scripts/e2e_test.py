"""PFHAE Faz 1 E2E testi (headless).

Sunucuyu başlatır; gerçek ws istemcileriyle:
  1) dogru token -> handshake_ok
  2) yanlis token -> handshake_denied + baglanti kapanir
  3) panel -> approval_request -> agent onaylar -> panel approval_response alir
Akis dogru ise PASS, degilse FAIL dondurur.

Kullanim:  python scripts\\e2e_test.py
"""
import asyncio
import base64
import json
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))

import server as srv

TOKEN = srv.DEFAULTS["token"]
BAD_TOKEN = "yanlis-token"


async def handshake(ws, role, sid, token):
    await ws.send(json.dumps({
        "type": "handshake", "ver": 1,
        "from": role, "role": role, "id": sid, "token": token,
    }))


async def collect(ws, timeout=3.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def run():
    failures = []

    def check(name, cond, detail=""):
        print(("PASS" if cond else "FAIL"), "-", name, detail)
        if not cond:
            failures.append(name)

    # 1) dogru token
    import websockets
    async with websockets.connect("ws://127.0.0.1:9111/ws") as agent:
        await handshake(agent, "agent", "T1", TOKEN)
        ok = await collect(agent)
        check("agent handshake_ok", ok and ok.get("type") == "handshake_ok", str(ok))
        notify = await collect(agent)
        check("agent notify aldi", notify and notify.get("type") == "notify", str(notify))

        # 2) yanlis token -> denied
        try:
            async with websockets.connect("ws://127.0.0.1:9111/ws") as bad:
                await handshake(bad, "agent", "T9", BAD_TOKEN)
                d = await collect(bad)
                check("yanlis token -> handshake_denied",
                      d and d.get("type") == "handshake_denied", str(d))
        except websockets.exceptions.ConnectionClosed as e:
            check("yanlis token -> baglanti kapandi", True,
                  f"code={e.rcvd.code if e.rcvd else '?'}")

        # 3) panel <-> agent onay akisi
        async with websockets.connect("ws://127.0.0.1:9111/ws") as panel:
            await handshake(panel, "panel", "P1", TOKEN)
            pok = await collect(panel)
            check("panel handshake_ok", pok and pok.get("type") == "handshake_ok", str(pok))
            pn = await collect(panel)
            check("panel notify aldi", pn and pn.get("type") == "notify", str(pn))

            await panel.send(json.dumps({
                "type": "approval_request", "ver": 1,
                "from": "panel", "to": "agent", "session": "P1",
                "reason": "test",
            }))
            req = await collect(agent)
            check("agent approval_request aldi",
                  req and req.get("type") == "approval_request", str(req))

            await agent.send(json.dumps({
                "type": "approval_response", "ver": 1,
                "from": "agent", "to": "panel", "approved": True, "session": "P1",
            }))
            resp = await collect(panel)
            check("panel approval_response aldi",
                  resp and resp.get("type") == "approval_response"
                  and resp.get("approved") is True, str(resp))

            # 4) konsol komut akisi (relay)
            await panel.send(json.dumps({
                "type": "cmd", "ver": 1,
                "from": "panel", "to": "agent", "cmd": "echo HELLO",
            }))
            req = await collect(agent)
            check("agent cmd aldi",
                  req and req.get("type") == "cmd" and req.get("cmd") == "echo HELLO", str(req))
            await agent.send(json.dumps({
                "type": "cmd_result", "ver": 1,
                "from": "agent", "to": "panel", "ok": True, "cmd": "echo HELLO", "output": "HELLO",
            }))
            resp = await collect(panel)
            check("panel cmd_result aldi",
                  resp and resp.get("type") == "cmd_result"
                  and "HELLO" in resp.get("output", ""), str(resp))

            # 5) dosya gonder (file_put -> file_ack)
            payload = base64.b64encode(b"merhaba-pfhae").decode()
            await panel.send(json.dumps({
                "type": "file_put", "ver": 1,
                "from": "panel", "to": "agent", "name": "hello.txt", "data": payload,
            }))
            req = await collect(agent)
            check("agent file_put aldi",
                  req and req.get("type") == "file_put" and req.get("name") == "hello.txt", str(req))
            await agent.send(json.dumps({
                "type": "file_ack", "ver": 1,
                "from": "agent", "to": "panel", "ok": True, "name": "hello.txt", "size": 13,
            }))
            resp = await collect(panel)
            check("panel file_ack aldi",
                  resp and resp.get("type") == "file_ack"
                  and resp.get("name") == "hello.txt", str(resp))

            # 6) dosya cek (file_get -> file_data)
            await panel.send(json.dumps({
                "type": "file_get", "ver": 1,
                "from": "panel", "to": "agent", "name": "hello.txt",
            }))
            req = await collect(agent)
            check("agent file_get aldi",
                  req and req.get("type") == "file_get", str(req))
            await agent.send(json.dumps({
                "type": "file_data", "ver": 1,
                "from": "agent", "to": "panel", "ok": True,
                "name": "hello.txt", "size": 13, "data": payload,
            }))
            resp = await collect(panel)
            check("panel file_data aldi",
                  resp and resp.get("type") == "file_data"
                  and resp.get("data") == payload, str(resp))

            # 7) Faz 3 mesaj relay (screen_get / screen_data / mouse / key)
            await panel.send(json.dumps({
                "type": "screen_get", "ver": 1, "from": "panel", "to": "agent",
            }))
            req = await collect(agent)
            check("agent screen_get aldi",
                  req and req.get("type") == "screen_get", str(req))
            await agent.send(json.dumps({
                "type": "screen_data", "ver": 1, "from": "agent", "to": "panel",
                "ok": True, "sw": 1920, "sh": 1080, "data": "AQID",
            }))
            resp = await collect(panel)
            check("panel screen_data aldi",
                  resp and resp.get("type") == "screen_data"
                  and resp.get("data") == "AQID", str(resp))

            await panel.send(json.dumps({
                "type": "mouse_move", "ver": 1, "from": "panel", "to": "agent",
                "x": 120, "y": 340,
            }))
            req = await collect(agent)
            check("agent mouse_move aldi",
                  req and req.get("type") == "mouse_move"
                  and req.get("x") == 120 and req.get("y") == 340, str(req))

            await panel.send(json.dumps({
                "type": "key_type", "ver": 1, "from": "panel", "to": "agent",
                "text": "merhaba",
            }))
            req = await collect(agent)
            check("agent key_type aldi",
                  req and req.get("type") == "key_type"
                  and req.get("text") == "merhaba", str(req))

    print("=" * 40)
    if failures:
        print(f"SONUC: FAIL ({len(failures)})")
        for f in failures:
            print("  -", f)
        return 1
    print("SONUC: PASS — Faz 2 akis calisiyor.")
    return 0


async def main():
    cfg = dict(srv.DEFAULTS)
    cfg["port"] = 9111
    srv.Relay._cfg = cfg
    srv.Relay._relay = srv.Relay(cfg)

    print("[test] sunucu baslatiliyor (port 9111)")
    async with srv.websockets.serve(srv.handler, "127.0.0.1", 9111,
                                    max_size=32 * 1024 * 1024):
        try:
            rc = await asyncio.wait_for(run(), timeout=30)
        except asyncio.TimeoutError:
            print("FAIL - zaman asimi")
            rc = 1
    return rc


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
