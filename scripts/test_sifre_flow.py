"""Sifreli erisim akisi: agent jar (headless, sifre dogrulamali) + Node 5539 + Python panel.

- yanlis sifre -> approved:false
- dogru sifre  -> approved:true
- onay sonrasi cmd + screen calisir
"""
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
AGENT_JAR = ROOT / "agent" / "dist" / "agent.jar"


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def approval(ws, password):
    await ws.send(json.dumps({
        "type": "approval_request", "ver": 1,
        "from": "panel", "to": "agent", "session": "P-SIFRE", "password": password,
    }))
    for _ in range(6):
        m = await recv(ws)
        if m and m.get("type") == "approval_response":
            return m


async def main():
    log = ROOT / "scripts" / "_agent_sifre.log"
    with open(log, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen(
            ["java", "-jar", str(AGENT_JAR), "--id", "T-SIFRE"],
            stdout=lf, stderr=lf)
    print(f"[test] agent jar baslatildi (pid {proc.pid})")
    await asyncio.sleep(2.5)

    results = []
    async with websockets.connect(f"ws://127.0.0.1:{PORT}/ws") as panel:
        await panel.send(json.dumps({
            "type": "handshake", "ver": 1,
            "from": "panel", "role": "panel", "id": "P-SIFRE", "token": TOKEN,
        }))
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "handshake_ok":
                break

        r = await approval(panel, "wrong-pass")
        ok = r and r.get("approved") is False
        results.append(("yanlis sifre reddedildi", ok, r))

        r = await approval(panel, "testpass123")
        ok = r and r.get("approved") is True
        results.append(("dogru sifre ile acildi", ok, r))

        await panel.send(json.dumps({
            "type": "cmd", "ver": 1, "from": "panel", "to": "agent", "cmd": "echo SIFRE_OK",
        }))
        cr = None
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "cmd_result":
                cr = m
                break
        ok = cr and cr.get("ok") is True and "SIFRE_OK" in cr.get("output", "")
        results.append(("onay sonrasi komut calisti", ok, cr))

        await panel.send(json.dumps({
            "type": "screen_get", "ver": 1, "from": "panel", "to": "agent",
        }))
        sd = None
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "screen_data":
                sd = m
                break
        ok = sd and sd.get("ok") is True and len(sd.get("data", "")) > 0
        results.append(("onay sonrasi ekran alindi", ok, sd))

    proc.kill()
    for name, ok, data in results:
        print(("PASS - " if ok else "FAIL - ") + name, "" if ok else str(data))
    rc = 0 if all(o for _, o, _ in results) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
