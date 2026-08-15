import asyncio, json, ssl, sys, base64
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
PORT, TOKEN, TARGET = 5539, "gah_1111!=':::!='!(8829)", sys.argv[1] if len(sys.argv) > 1 else "T-EL5716"
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE

async def main():
    wsp = await websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx)
    await wsp.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-LV", "token": TOKEN}))
    await asyncio.sleep(1)
    await wsp.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
    got = []
    for i in range(30):
        try:
            m = json.loads(await asyncio.wait_for(wsp.recv(), 3))
        except Exception:
            break
        got.append(m)
        print("panel <-", m.get("type"), str(m)[:120])
        if m.get("type") == "agent_list" and TARGET in m.get("agents", []):
            break
    pn = "live-pnonce"
    print(">>> e_hello to", TARGET)
    await wsp.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": TARGET, "pnonce": pn}))
    for i in range(30):
        raw = await wsp.recv()
        try:
            m = json.loads(raw)
        except Exception:
            print("panel <- (RAW)", raw[:120])
            continue
        print("panel <-", m.get("type"), str(m)[:200])

asyncio.run(main())