"""EXE ile ekran goruntusu dogrulamasi: gercek agent EXE + Python panel client.

Kullanim: python scripts\\test_exe_screen.py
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
PORT = 9444
AGENT_EXE = ROOT / "agent" / "exe" / "pfhae-agent" / "pfhae-agent.exe"


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def run(agent_proc):
    relay = srv.Relay.get_current()
    registered = False
    for _ in range(40):
        if relay.agent is not None:
            registered = True
            break
        await asyncio.sleep(0.5)
    print("PASS - agent(exe) sunucuya kaydoldu" if registered else "FAIL - exe hic kaydolmadi")
    if not registered:
        return 1

    async with websockets.connect(f"ws://127.0.0.1:{PORT}/ws") as panel:
        await panel.send(json.dumps({
            "type": "handshake", "ver": 1,
            "from": "panel", "role": "panel", "id": "P-EXE", "token": TOKEN,
        }))
        await recv(panel)  # handshake_ok
        await recv(panel)  # notify

        await panel.send(json.dumps({
            "type": "approval_request", "ver": 1,
            "from": "panel", "to": "agent", "session": "P-EXE",
        }))
        resp = await recv(panel)
        print("PASS - otomatik onay" if resp and resp.get("approved") is True else "FAIL - onay", str(resp))

        await panel.send(json.dumps({
            "type": "screen_get", "ver": 1, "from": "panel", "to": "agent",
        }))
        sd = await recv(panel)
        scr_ok = (sd and sd.get("type") == "screen_data" and sd.get("ok") is True
                  and len(sd.get("data", "")) > 0)
        size = len(sd.get("data", "")) * 3 // 4 if sd else 0
        print("PASS - exe ekran goruntusu alindi (%d bayt)" % size if scr_ok
              else "FAIL - exe ekran goruntusu", "" if scr_ok else str(sd))
        return 0 if scr_ok else 1


async def main():
    cfg = dict(srv.DEFAULTS)
    cfg["port"] = PORT
    srv.Relay._cfg = cfg
    srv.Relay._relay = srv.Relay(cfg)

    srv_task = asyncio.create_task(_serve())
    await asyncio.sleep(1)

    log = ROOT / "scripts" / "_agent_exe.log"
    with open(log, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen(
            [str(AGENT_EXE), "--url", f"ws://127.0.0.1:{PORT}/ws",
             "--id", "T-EXE", "--dev", "--auto-approve", "--autoconnect", "--nogui"],
            stdout=lf, stderr=lf)
    print(f"[test] agent exe baslatildi (pid {proc.pid})")

    rc = 1
    try:
        rc = await asyncio.wait_for(run(proc), timeout=40)
    except asyncio.TimeoutError:
        print("FAIL - zaman asimi")
    proc.kill()
    srv_task.cancel()

    if rc:
        print("---- agent(exe) ciktisi (son 30 satir) ----")
        lines = log.read_text(encoding="utf-8", errors="replace").splitlines()[-30:]
        for ln in lines:
            print("  |", ln)
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


async def _serve():
    async with srv.websockets.serve(srv.handler, "127.0.0.1", PORT,
                                    max_size=32 * 1024 * 1024):
        await asyncio.Future()


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
