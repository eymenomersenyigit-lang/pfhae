import asyncio, json, ssl, sys
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
PORT, TOKEN = 5539, "gah_1111!=':::!='!(8829)"
ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE

async def main():
    async with websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx) as wsp:
        await wsp.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-CHK", "token": TOKEN}))
        for _ in range(10):
            m = json.loads(await asyncio.wait_for(wsp.recv(), 3))
            if m.get("type") == "agent_list":
                print("agents:", m.get("agents"))
                break

asyncio.run(main())