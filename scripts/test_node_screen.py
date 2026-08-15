"""Node sunucu (5539) uzerinden agent EXE ile ekran goruntusu dogrulamasi."""
import asyncio
import base64
import json
import subprocess
import sys
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))

import websockets

PORT = 5539
TOKEN = "gah_1111!=':::!='!(8829)"
AGENT_EXE = ROOT / "agent" / "exe" / "pfhae-agent" / "pfhae-agent.exe"


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def main():
    log = ROOT / "scripts" / "_agent_node.log"
    with open(log, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen(
            [str(AGENT_EXE), "--url", f"ws://127.0.0.1:{PORT}/ws",
             "--id", "T-NODE", "--dev", "--auto-approve", "--autoconnect", "--nogui"],
            stdout=lf, stderr=lf)
    print(f"[test] agent exe baslatildi (pid {proc.pid})")
    await asyncio.sleep(2.5)

    ok = False
    try:
        async with websockets.connect(f"ws://127.0.0.1:{PORT}/ws") as panel:
            await panel.send(json.dumps({
                "type": "handshake", "ver": 1,
                "from": "panel", "role": "panel", "id": "P-NODE", "token": TOKEN,
            }))
            hs = await recv(panel)
            print("panel handshake:", "PASS" if hs and hs.get("type") == "handshake_ok" else "FAIL", str(hs))

            await panel.send(json.dumps({
                "type": "approval_request", "ver": 1,
                "from": "panel", "to": "agent", "session": "P-NODE",
            }))
            resp = None
            for _ in range(6):
                m = await recv(panel)
                if m is None:
                    break
                if m.get("type") == "approval_response":
                    resp = m
                    break
            print("otomatik onay:", "PASS" if resp and resp.get("approved") is True else "FAIL", str(resp))

            await panel.send(json.dumps({
                "type": "screen_get", "ver": 1, "from": "panel", "to": "agent",
            }))
            sd = None
            for _ in range(6):
                m = await recv(panel)
                if m is None:
                    break
                if m.get("type") == "screen_data":
                    sd = m
                    break
            scr_ok = (sd and sd.get("type") == "screen_data" and sd.get("ok") is True
                      and len(sd.get("data", "")) > 0)
            size = len(sd.get("data", "")) * 3 // 4 if sd else 0
            print("node uzerinden ekran:", "PASS (%d bayt)" % size if scr_ok else "FAIL", "" if scr_ok else str(sd))
            ok = scr_ok
    finally:
        proc.kill()

    print("SONUC:", "PASS" if ok else "FAIL")
    if not ok:
        print("---- agent ciktisi (son 30) ----")
        lines = log.read_text(encoding="utf-8", errors="replace").splitlines()[-30:]
        for ln in lines:
            print("  |", ln)
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
