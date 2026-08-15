import asyncio, base64, json, os, ssl, sys
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets

PORT, TOKEN = 5539, "gah_1111!=':::!='!(8829)"
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
URL = f"wss://localhost:{PORT}/ws"

async def main():
    wsa = await websockets.connect(URL, ssl=ctx)
    wsp = await websockets.connect(URL, ssl=ctx)
    await wsa.send(json.dumps({"type": "handshake", "ver": 1, "from": "agent", "role": "agent", "id": "T-DIA", "token": TOKEN}))
    await wsp.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-DIA", "token": TOKEN}))
    diag = []
    async def cp(w, tag):
        try:
            while True:
                m = json.loads(await asyncio.wait_for(w.recv(), 12))
                diag.append((tag, m.get("type"), m))
        except Exception:
            pass
    t1 = asyncio.create_task(cp(wsa, "agent"))
    t2 = asyncio.create_task(cp(wsp, "panel"))
    await asyncio.sleep(1.0)
    await wsp.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": "T-DIA", "pnonce": "abc"}))
    await asyncio.sleep(3.0)
    for tag, typ, m in diag:
        print("%-6s %-12s %s" % (tag, typ, json.dumps(m)[:160]))
    await wsa.close(); await wsp.close()

asyncio.run(main())