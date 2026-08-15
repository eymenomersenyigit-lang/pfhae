"""Faz 6 grup izolasyonu + görünmezlik: farklı gruplar birbirini görmez,
hedef eşleşmeyince ayırt edilemez 404 (NOT_FOUND), istatistik gruba göre filtrelenir."""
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


async def recv(ws, timeout=5.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


def start_agent(tag, group):
    log = ROOT / "agent" / "dist" / f"_g_{tag}.log"
    p = subprocess.Popen(["java", "-jar", str(JAR), "--id", tag, "--group", group,
                          "--url", f"wss://127.0.0.1:{PORT}/ws"],
                         stdout=open(log, "w"), stderr=subprocess.STDOUT)
    return p


async def connect_panel(ws_id, group):
    w = await websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx)
    await w.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                             "role": "panel", "id": ws_id, "token": TOKEN, "group": group}))
    ok = False
    for _ in range(6):
        if (m := await recv(w)) and m.get("type") == "handshake_ok":
            ok = True
            break
    return w, ok


async def list_for(w):
    await w.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
    for _ in range(4):
        m = await recv(w)
        if m and m.get("type") == "agent_list":
            return m.get("agents", [])
    return []


async def expect_error(w, expect_code, timeout=3.0):
    for _ in range(4):
        m = await recv(w, timeout=timeout)
        if m and m.get("type") == "error" and m.get("code") == expect_code:
            return True
    return False


async def main():
    result = []
    ra = start_agent("G-ALFA", "alpha")
    rb = start_agent("G-BETA", "beta")
    await asyncio.sleep(3.0)
    try:
        pA, okA = await connect_panel("P-ALFA", "alpha")
        pB, okB = await connect_panel("P-BETA", "beta")
        result.append(("iki panel handshake OK", okA and okB, None))

        la = await list_for(pA)
        for _ in range(3):
            if "G-ALFA" in la and "G-BETA" not in la:
                break
            await asyncio.sleep(0.4)
            la = await list_for(pA)
        result.append(("alpha listesinde beta yok", "G-BETA" not in la, la))

        lb = await list_for(pB)
        for _ in range(3):
            if "G-BETA" in lb:
                break
            await asyncio.sleep(0.4)
            lb = await list_for(pB)
        result.append(("beta listesinde alfa yok", "G-ALFA" not in lb, lb))

        # alpha -> beta: ayirt edilemez 404 (NOT_FOUND)
        await pA.send(json.dumps({"type": "cmd", "ver": 1, "from": "panel",
                                  "to": "G-BETA", "cmd": "echo x"}))
        result.append(("alpha->beta röle 404 (NOT_FOUND)",
                       await expect_error(pA, "NOT_FOUND"), None))

        # beta -> alpha: aynı biçimde 404
        await pB.send(json.dumps({"type": "cmd", "ver": 1, "from": "panel",
                                  "to": "G-ALFA", "cmd": "echo y"}))
        result.append(("beta->alfa röle 404 (NOT_FOUND)",
                       await expect_error(pB, "NOT_FOUND"), None))

        # stat: beta paneli yalnız kendi grubunun oturumlarını görür
        await pB.send(json.dumps({"type": "server_info", "ver": 1, "from": "panel"}))
        snap = ""
        for _ in range(4):
            m = await recv(pB, timeout=3.0)
            if m and m.get("type") == "server_stat":
                snap = m.get("sessions", "")
                break
        noalfa = "G-ALFA" not in snap and "P-ALFA" not in snap
        hasbeta = "G-BETA" in snap and "P-BETA" in snap
        result.append(("stat beta yalniz kendi grubu", noalfa and hasbeta, snap))

        await pA.close()
        await pB.close()
        await asyncio.sleep(0.5)
    finally:
        if 'ra' in dir() and ra.poll() is None:
            ra.kill()
        if 'rb' in dir() and rb.poll() is None:
            rb.kill()

    # agent handshake'inde agent_list gönderilmemeli (rol sızıntısı yok)
    try:
        alog = open(ROOT / "agent" / "dist" / "_g_G-ALFA.log", encoding="utf-8",
                    errors="replace").read()
    except FileNotFoundError:
        alog = ""
    result.append(("agent handshake'te list almadı", "agent_list" not in alog, None))

    for n, o, d in result:
        print(("PASS - " if o else "FAIL - ") + n, "" if o else str(d))
    rc = 0 if all(o for _, o, _ in result) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))