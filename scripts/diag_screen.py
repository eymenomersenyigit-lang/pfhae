"""Faz1 teshis: tek kare al, disk'e yaz; Java ile pikselleri olc.
Amaç: kare gercekten siyah mi (ortam) yoksa cozulme hatasi mi (kod)."""
import asyncio, json, ssl, subprocess, sys
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = r"C:\Users\heyme\Desktop\pfhae"
URL = "wss://localhost:5539/ws"
TOKEN = "gah_1111!=':::!='!(8829)"
LOG = ROOT + r"\scripts\_diag_screen.log"

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE
import websockets

async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None

async def recv_until(ws, pred, timeout=8.0):
    import time
    t = time.time()
    while time.time() - t < timeout:
        m = await recv(ws, timeout=timeout)
        if m and pred(m):
            return m
    return None

async def main():
    with open(LOG, "w", encoding="utf-8") as f:
        proc = subprocess.Popen(["java", "-cp", ROOT + r"\agent\dist\agent.jar", "pfhae.AgentMain",
                                 "--url", URL, "--id", "T-DIAG"], stdout=f, stderr=subprocess.STDOUT)
    import asyncio as aio
    frames = []
    async with websockets.connect(URL, ssl=ctx) as p:
        await p.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                 "role": "panel", "id": "P-DIAG", "token": TOKEN}))
        await recv_until(p, lambda m: m.get("type") == "handshake_ok")
        # agent görünene kadar bekle
        for _ in range(20):
            await p.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            await recv_until(p, lambda m: m.get("type") == "agent_list", timeout=2.0)
            info = await recv_until(p, lambda m: m.get("type") == "agent_list", timeout=2.0)
            if info and "T-DIAG" in info.get("agents", []):
                break
            await aio.sleep(0.5)
        await p.send(json.dumps({"type": "approval_request", "ver": 1, "from": "panel",
                                 "to": "agent", "session": "P-DIAG", "password": "4141"}))
        await recv_until(p, lambda m: m.get("type") == "approval_response")

        # tek kare
        await p.send(json.dumps({"type": "screen_get", "ver": 1, "from": "panel", "to": "agent"}))
        sd = await recv_until(p, lambda m: m.get("type") == "screen_data")
        if sd:
            import base64
            open(ROOT + r"\scripts\_frame_single.bin", "wb").write(base64.b64decode(sd.get("data", "")))
            frames.append(sd.get("data", ""))
            print("single: blank=", sd.get("blank"), "headless=", sd.get("headless"),
                  "ok=", sd.get("ok"))

        # canli yayin 1 kare
        await p.send(json.dumps({"type": "live_start", "ver": 1, "from": "panel", "to": "agent",
                                 "fps": 10, "maxW": 1280, "quality": 0.6}))
        st = await recv_until(p, lambda m: m.get("type") == "screen_stream" and m.get("ok"))
        if st:
            import base64
            open(ROOT + r"\scripts\_frame_stream.bin", "wb").write(base64.b64decode(st.get("data", "")))
        await p.send(json.dumps({"type": "live_stop", "ver": 1, "from": "panel", "to": "agent"}))
        await asyncio.sleep(0.3)
    proc.kill()
    print("single b64 len:", len(frames[0]) if frames else 0, "| stream kaydedildi" if st else "| stream yok")

if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
