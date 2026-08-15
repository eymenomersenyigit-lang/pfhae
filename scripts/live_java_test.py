"""PFHAE Faz 2 canli testi: gercek Java agent jar + Python panel client.

Sunucu sureci icinde baslatilir. Agent jar (--dev --auto-approve --autoconnect)
disariya baglanir. Python panel client:
  1) handshake
  2) approval_request -> agent otomatik onaylar
  3) cmd "echo LIVE_OK" -> cmd_result icinde LIVE_OK aranir
  4) file_put -> file_ack
  5) file_get -> file_data (base64 eslesmeli)
Hepsi dogruysa PASS.

Kullanim: python scripts\\live_java_test.py
"""
import asyncio
import base64
import json
import subprocess
import sys
import time
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))

import server as srv
import websockets

TOKEN = srv.DEFAULTS["token"]
PORT = 9333
AGENT_JAR = ROOT / "agent" / "dist" / "agent.jar"


async def recv(ws, timeout=5.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def run(agent_proc, failures):
    relay = srv.Relay.get_current()
    registered = False
    for _ in range(40):
        if relay.agent is not None:
            registered = True
            break
        await asyncio.sleep(0.5)
    print("PASS - agent sunucuya kaydoldu" if registered else "FAIL - agent hic kaydolmadi")
    if not registered:
        failures.append("agent-register")
        return

    async with websockets.connect(f"ws://127.0.0.1:{PORT}/ws") as panel:
        await panel.send(json.dumps({
            "type": "handshake", "ver": 1,
            "from": "panel", "role": "panel", "id": "P-LIVE", "token": TOKEN,
        }))
        ok = await recv(panel)
        print("PASS - panel handshake", "" if ok and ok.get("type") == "handshake_ok" else "FAIL")
        if not (ok and ok.get("type") == "handshake_ok"):
            failures.append("panel handshake")
        await recv(panel)  # notify

        await panel.send(json.dumps({
            "type": "approval_request", "ver": 1,
            "from": "panel", "to": "agent", "session": "P-LIVE",
        }))
        resp = await recv(panel)
        auto_ok = resp and resp.get("type") == "approval_response" and resp.get("approved") is True
        print("PASS - agent otomatik onay" if auto_ok else "FAIL - agent otomatik onay", str(resp))
        if not auto_ok:
            failures.append("auto-approve")

        # konsol komutu
        await panel.send(json.dumps({
            "type": "cmd", "ver": 1, "from": "panel", "to": "agent", "cmd": "echo LIVE_OK",
        }))
        cr = await recv(panel)
        cmd_ok = cr and cr.get("type") == "cmd_result" and "LIVE_OK" in cr.get("output", "")
        print("PASS - konsol komut sonucu geldi" if cmd_ok else "FAIL - konsol komut", str(cr))
        if not cmd_ok:
            failures.append("cmd")

        # dosya gonder
        payload = base64.b64encode(b"pfhae-veri").decode()
        await panel.send(json.dumps({
            "type": "file_put", "ver": 1, "from": "panel", "to": "agent",
            "name": "live.bin", "data": payload,
        }))
        ack = await recv(panel)
        put_ok = ack and ack.get("type") == "file_ack" and ack.get("ok") is True
        print("PASS - dosya gonderildi" if put_ok else "FAIL - dosya gonder", str(ack))
        if not put_ok:
            failures.append("file_put")

        # dosya cek
        await panel.send(json.dumps({
            "type": "file_get", "ver": 1, "from": "panel", "to": "agent", "name": "live.bin",
        }))
        fd = await recv(panel)
        get_ok = (fd and fd.get("type") == "file_data" and fd.get("ok") is True
                  and fd.get("data") == payload)
        print("PASS - dosya geri cekildi" if get_ok else "FAIL - dosya cek", str(fd))
        if not get_ok:
            failures.append("file_get")

        # ekran görüntüsü (salt okunur)
        await panel.send(json.dumps({
            "type": "screen_get", "ver": 1, "from": "panel", "to": "agent",
        }))
        sd = await recv(panel)
        scr_ok = (sd and sd.get("type") == "screen_data" and sd.get("ok") is True
                  and len(sd.get("data", "")) > 0)
        print("PASS - ekran goruntusu alindi" if scr_ok else "FAIL - ekran goruntusu",
              "" if scr_ok else str(sd))
        if not scr_ok:
            failures.append("screen_get")


async def main():
    failures = []
    cfg = dict(srv.DEFAULTS)
    cfg["port"] = PORT
    srv.Relay._cfg = cfg
    srv.Relay._relay = srv.Relay(cfg)

    print("[test] sunucu baslatiliyor (port 9333)")
    srv_task = asyncio.create_task(_serve())

    await asyncio.sleep(1)
    agent_log = ROOT / "scripts" / "_agent_live.log"
    with open(agent_log, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen(
            ["java", "-jar", str(AGENT_JAR), "--url", f"ws://127.0.0.1:{PORT}/ws",
             "--id", "T-LIVE", "--dev", "--auto-approve", "--autoconnect", "--nogui"],
            stdout=lf, stderr=lf)
    print(f"[test] agent jar baslatildi (pid {proc.pid})")

    try:
        await asyncio.wait_for(run(proc, failures), timeout=30)
    except asyncio.TimeoutError:
        print("FAIL - zaman asimi (agent baglanamadi)")
        failures.append("timeout")

    proc.kill()
    srv_task.cancel()
    if failures:
        print("---- agent ciktisi (son 20 satir) ----")
        lines = agent_log.read_text(encoding="utf-8", errors="replace").splitlines()[-20:]
        for ln in lines:
            print("  |", ln)
    print("=" * 40)
    if failures:
        print(f"SONUC: FAIL ({len(failures)})")
        return 1
    print("SONUC: PASS â€” Java agent Faz 2 akisi calisiyor.")
    return 0


async def _serve():
    async with srv.websockets.serve(srv.handler, "127.0.0.1", PORT,
                                    max_size=32 * 1024 * 1024):
        await asyncio.Future()


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))

