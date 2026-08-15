import asyncio, json, ssl, sys, os, subprocess, base64, hashlib, hmac
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets

ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT, TOKEN, PASS = 5539, "gah_1111!=':::!='!(8829)", "4141"
AID = "T-ADMCHK"

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest(); t = b""; out = b""; i = 1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256)
        mac.update(t); mac.update(info); mac.update(bytes([i]))
        t = mac.digest(); out += t; i += 1
    return out[:length]
def derive(pw, pn, an): return hkdf(pw.encode(), ("p=" + pn + "|a=" + an).encode(), b"pfhae-e2e-v1", 32)
def proof(key, who, pn, an): return base64.b64encode(hmac.new(key, (f"pfhae-e2e-proof|{who}|{pn}|{an}").encode(), hashlib.sha256).digest()).decode()

async def main():
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
    log = open(os.path.join(ROOT, "scripts", "_admchk.log"), "w", encoding="utf-8")
    p = subprocess.Popen(["java", "-cp", ROOT + r"\agent\dist\agent.jar", "pfhae.AgentMain",
        "--url", "wss://localhost:5539/ws", "--id", AID], stdout=log, stderr=subprocess.STDOUT, cwd=ROOT)
    await asyncio.sleep(3)
    try:
        async with websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx) as ws:
            await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-ADM", "token": TOKEN}))
            for _ in range(10):
                m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                if m.get("type") == "handshake_ok": break
            seen = False
            for _ in range(40):
                await ws.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
                dl = asyncio.get_event_loop().time() + 1.5
                while asyncio.get_event_loop().time() < dl:
                    try:
                        m = json.loads(await asyncio.wait_for(ws.recv(), 0.5))
                    except Exception:
                        break
                    if m.get("type") == "agent_list" and AID in m.get("agents", []):
                        seen = True
                        break
                if seen:
                    break
            assert seen, "ajan agent_list'e gecmedi"
            # e_hello: admin bayragi geliyor mu?
            pn = base64.b64encode(os.urandom(16)).decode()
            await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
            hr = None
            for _ in range(20):
                m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                if m.get("type") == "e_hello_r":
                    hr = m; break
            print("e_hello_r:", json.dumps(hr))
            an = hr.get("anonce", "")
            print("PASS - admin bayragi var:" if "admin" in hr else "FAIL - admin bayragi yok")
            print("PASS - non-elevated admin=false:" if hr.get("admin") == "false" else "FAIL - admin=%s" % hr.get("admin"))
            # bos sifre kaniti -> REDDEBILMELI (yükseltilmemiş)
            k0 = derive("", pn, an)
            await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                      "pnonce": pn, "proof": proof(k0, "panel", pn, an)}))
            ao = None
            for _ in range(10):
                m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                if m.get("type") == "e_auth_ok":
                    ao = m; break
            print("bos-sifre onay:", ao.get("approved"), "-> " + ("PASS (red)" if ao.get("approved") == "false" else "FAIL"))
            # dogru sifre -> ONAY
            k1 = derive(PASS, pn, an)
            await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                      "pnonce": pn, "proof": proof(k1, "panel", pn, an)}))
            ao = None
            for _ in range(10):
                m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                if m.get("type") == "e_auth_ok":
                    ao = m; break
            print("dogru-sifre onay:", ao.get("approved"), "-> " + ("PASS (onay)" if ao.get("approved") == "true" else "FAIL"))
    finally:
        try: await ws.close()
        except Exception: pass
        try:
            p.kill()
            subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], capture_output=True)
        except Exception: pass

asyncio.run(main())