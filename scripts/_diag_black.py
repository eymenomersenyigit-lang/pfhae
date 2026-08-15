"""Siyah/gri ekran teşhisi: agent'tan tek kare al, JPEG'i aç,
histogram/renk çeşitliliği ile 'kara mı / içerik mi' olduğunu ayır.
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
import server as srv
import websockets

TOKEN = srv.DEFAULTS["token"]
PORT = 9446
AGENT_EXE = ROOT / "agent" / "exe" / "pfhae-agent" / "pfhae-agent.exe"
OUT = ROOT / "scripts" / "_black_frame.jpg"

try:
    from PIL import Image
    HAVE_PIL = True
except Exception:
    HAVE_PIL = False


async def recv(ws, timeout=10.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


def analyze(bs):
    if not HAVE_PIL:
        return {"pil": False, "jpg": bs[:2] == b"\xff\xd8", "bytes": len(bs)}
    import io
    from PIL import Image
    imgr = Image.open(io.BytesIO(bs)).convert("RGB")
    w, h = imgr.size
    sample = imgr.load()
    totals = {}
    n = 0
    mx = 0
    for y in range(0, h, max(1, h // 400)):
        for x in range(0, w, max(1, w // 400)):
            r, g, b = sample[x, y]
            lum = (r + g + b) // 3
            key = lum // 16
            totals[key] = totals.get(key, 0) + 1
            mx += 1
    bands = sum(1 for v in totals.values() if v > 0)
    mean = sum(k * v for k, v in totals.items()) / max(1, mx) * 16
    return {"pil": True, "size": f"{w}x{h}", "lum_bands": bands, "avg_lum": round(mean, 1),
            "bytes": len(bs)}


async def run(agent_proc):
    relay = srv.Relay.get_current()
    for _ in range(40):
        if relay.agent is not None:
            break
        await asyncio.sleep(0.5)
    if relay.agent is None:
        print("FAIL - agent kaydolmadı")
        return 1
    async with websockets.connect(f"ws://127.0.0.1:{PORT}/ws") as panel:
        await panel.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                     "role": "panel", "id": "P-BLK", "token": srv.DEFAULTS["token"]}))
        await recv(panel)
        await recv(panel)
        await panel.send(json.dumps({"type": "approval_request", "ver": 1,
                                     "from": "panel", "to": "agent", "session": "P-BLK"}))
        st = srv.Relay.get_current()
        resp = await recv(panel)
        await panel.send(json.dumps({"type": "screen_get", "ver": 1, "from": "panel", "to": "agent"}))
        sd = await recv(panel, timeout=12)
        if not sd or sd.get("type") != "screen_data" or not sd.get("ok"):
            print("FAIL - ekran getirilemedi", str(sd)[:200])
            if st and st.agent and getattr(st.agent, "log", None):
                print("agent log:", str(getattr(st.agent, "log", ""))[:2000])
            return 1
        raw = base64.b64decode(sd["data"])
        OUT.write_bytes(raw)
        # Telegihte agent ciktisi (stdout/stderr) oku
        try:
            out = proc.stdout.read().decode("utf-8", "replace") if proc.stdout else ""
            err = proc.stderr.read().decode("utf-8", "replace") if proc.stderr else ""
        except Exception:
            out = err = ""
        info = analyze(raw)
        info["blank_flag"] = sd.get("blank")
        print("PASS - kare alındı (JPEG bayt)", len(raw))
        print("analiz:", json.dumps(info, ensure_ascii=False))
        if out.strip():
            print("--- agent CIKTI ---\n" + out[-2000:])
        if err.strip():
            print("--- agent HATA ---\n" + err[-2000:])
        # Karar
        if not HAVE_PIL:
            print("GERCEK: PIL yok — histogram yapilamadi (sadece alim dogrulanir)")
            return 0
        if info["lum_bands"] <= 1:
            print("KARAR: KARA/GRI OLABILIR (tek parlaklik bandi) -> agent ortam katmani")
            return 1
        print("KARAR: IÇERIK VAR (cok parlaklik bandi) -> sorun panel cizim katmaninda")
        return 0


async def main():
    cfg = dict(srv.DEFAULTS)
    cfg["port"] = PORT
    srv.Relay._cfg = cfg
    srv.Relay._relay = srv.Relay(cfg)
    st = asyncio.create_task(_serve())
    await asyncio.sleep(1)
    log = ROOT / "scripts" / "_agent_black.log"
    proc = subprocess.Popen(
        [str(AGENT_EXE), "--url", f"ws://127.0.0.1:{PORT}/ws", "--id", "T-BLK",
         "--dev", "--auto-approve", "--nogui"],
        stdout=log.open("wb"), stderr=subprocess.STDOUT)
    rc = 1
    try:
        rc = await asyncio.wait_for(run(proc), timeout=45)
    except asyncio.TimeoutError:
        print("FAIL - zaman asimi")
    proc.kill()
    st.cancel()
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


async def _serve():
    async with srv.websockets.serve(srv.handler, "127.0.0.1", PORT,
                                    max_size=32 * 1024 * 1024):
        await asyncio.Future()


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))