import asyncio, base64, hashlib, hmac, json, os, ssl, subprocess, sys, time
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
import cryptography.hazmat.primitives.ciphers.aead as aead

ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT, TOKEN, PASS, AID = 5539, "gah_1111!=':::!='!(8829)", "4141", "T-CAM"

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest(); t=b""; out=b""; i=1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256); mac.update(t); mac.update(info); mac.update(bytes([i]))
        t = mac.digest(); out += t; i += 1
    return out[:length]
def derive(pw, pn, an): return hkdf(pw.encode(), ("p="+pn+"|a="+an).encode(), b"pfhae-e2e-v1", 32)
def proof(key, who, pn, an): return base64.b64encode(hmac.new(key, (f"pfhae-e2e-proof|{who}|{pn}|{an}").encode(), hashlib.sha256).digest()).decode()
def enc(key, plain):
    n = os.urandom(12); return base64.b64encode(n + aead.AESGCM(key).encrypt(n, plain.encode(), b"")).decode()
def dec(key, b64):
    b = base64.b64decode(b64); return aead.AESGCM(key).decrypt(b[:12], b[12:], b"").decode()
async def recv(ws, t=6.0):
    try: return json.loads(await asyncio.wait_for(ws.recv(), t))
    except Exception: return None
async def app(ws, key, inner):
    await ws.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": AID, "seq": 0, "data": enc(key, inner)}))
async def eagent(ws, key, wait=8):
    for _ in range(40):
        m = await recv(ws, wait)
        if not m: return None
        if m.get("type") != "e_app": continue
        try: return json.loads(dec(key, m.get("data")))
        except Exception: continue
    return None

async def main():
    log = open(os.path.join(ROOT, "scripts", "_cam.log"), "w", encoding="utf-8")
    p = subprocess.Popen(["java", "-cp", ROOT + r"\agent\dist\agent.jar", "pfhae.AgentMain",
        "--url", "wss://localhost:5539/ws", "--id", AID], stdout=log, stderr=subprocess.STDOUT, cwd=ROOT)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
    await asyncio.sleep(3)
    try:
        async with websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx) as ws:
            await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-CAM", "token": TOKEN}))
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "handshake_ok": break
            for _ in range(20):
                await ws.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
                m = await recv(ws, 2)
                if m and m.get("type") == "agent_list" and AID in m.get("agents", []): break
            pn = base64.b64encode(os.urandom(16)).decode()
            await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
            an = None
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "e_hello_r": an = m.get("anonce"); break
            key = derive(PASS, pn, an)
            await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID, "pnonce": pn, "proof": proof(key, "panel", pn, an)}))
            ok = False
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "e_auth_ok" and m.get("approved") == "true": ok = True; break
            print("PASS -" if ok else "FAIL -", "E2E onay")

            await app(ws, key, json.dumps({"type": "cam_start", "ver": 1, "from": "panel", "to": AID, "name": ""}))
            r1 = await eagent(ws, key, wait=8)
            print("PASS -" if r1 else "FAIL -", "cam_start yaniti", r1)
            time.sleep(2)
            await app(ws, key, json.dumps({"type": "cam_stop", "ver": 1, "from": "panel", "to": AID}))
            # yeniden sureci dogrula: cam_start tekrar calisabilmeli
            await app(ws, key, json.dumps({"type": "cam_start", "ver": 1, "from": "panel", "to": AID, "name": ""}))
            r3 = await eagent(ws, key, wait=8)
            print("PASS -" if r3 else "FAIL -", "cam_start tekrar yaniti", r3)
            await app(ws, key, json.dumps({"type": "cam_stop", "ver": 1, "from": "panel", "to": AID}))
    finally:
        p.kill()
        try: p.wait(timeout=3)
        except Exception: pass
        subprocess.run(["taskkill", "/PID", str(p.pid), "/F"], capture_output=True)
    print("DONE")

asyncio.run(main())