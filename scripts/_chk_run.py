import asyncio, json, ssl, sys
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
import websockets

TOKEN = "gah_1111!=':::!='!(8829)"
ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


async def main():
    async with websockets.connect("wss://127.0.0.1:5539/ws", ssl=ctx) as w:
        await w.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                 "role": "panel", "id": "P-CHK", "token": TOKEN}))
        while True:
            r = json.loads(await asyncio.wait_for(w.recv(), 5))
            if r.get("type") == "agent_list":
                print("agentler:", r.get("agents"))
                break
            if r.get("type") == "handshake_ok":
                continue


asyncio.run(main())