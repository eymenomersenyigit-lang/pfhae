"""agent_list'in info (id|host|ip) taşıdığını doğrula — makine kayıt defteri için."""
import asyncio
import json
import ssl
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
JAR = ROOT / "agent" / "dist" / "agent.jar"
ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


async def recv(ws, timeout=6.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def main():
    p = subprocess.Popen(["java", "-jar", str(JAR), "--id", "T-INFO",
                          "--url", f"wss://127.0.0.1:{PORT}/ws"],
                         stdout=open(ROOT / "scripts" / "_agent_info.log", "w"), stderr=subprocess.STDOUT)
    await asyncio.sleep(3.5)
    async with websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx) as panel:
        await panel.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                     "role": "panel", "id": "P-INFO", "token": TOKEN}))
        for _ in range(6):
            if (m := await recv(panel)) and m.get("type") == "handshake_ok":
                break
        info = {}
        for _ in range(30):
            await panel.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            for _ in range(3):
                m = await recv(panel, timeout=1.5)
                if m and m.get("type") == "agent_list":
                    data = m.get("info", "")
                    entries = [e for e in data.split(";") if e.startswith("T-INFO|")]
                    if entries:
                        info = {"agents": m.get("agents"), "info": data}
                        break
            if info:
                break
            await asyncio.sleep(0.4)
    p.kill()
    ok = bool(info) and "T-INFO" in info["agents"]
    print("info (ham):", info.get("info"))
    print("T-INFO kaydi var:", ok)
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))