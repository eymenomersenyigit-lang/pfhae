import asyncio, json, ssl, sys, os, subprocess, time, base64, hashlib, hmac
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets

ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT, TOKEN, PASS = 5539, "gah_1111!=':::!='!(8829)", "4141"
AID = "T-SWAP" + str(os.getpid())[-4:]

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest(); t = b""; out = b""; i = 1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256)
        mac.update(t); mac.update(info); mac.update(bytes([i]))
        t = mac.digest(); out += t; i += 1
    return out[:length]
def derive(pw, pn, an): return hkdf(pw.encode(), ("p=" + pn + "|a=" + an).encode(), b"pfhae-e2e-v1", 32)
def proof(key, who, pn, an): return base64.b64encode(hmac.new(key, (f"pfhae-e2e-proof|{who}|{pn}|{an}").encode(), hashlib.sha256).digest()).decode()
def dec(key, b64):
    import cryptography.hazmat.primitives.ciphers.aead as aead
    b = base64.b64decode(b64)
    return aead.AESGCM(key).decrypt(b[:12], b[12:], b"").decode()
def enc(key, s):
    import cryptography.hazmat.primitives.ciphers.aead as aead
    n = os.urandom(12)
    return base64.b64encode(n + aead.AESGCM(key).encrypt(n, s.encode(), b"")).decode()

def spawn_agent(logpath):
    log = open(logpath, "w", encoding="utf-8")
    return subprocess.Popen(["java", "-cp", ROOT + r"\agent\dist\agent.jar", "pfhae.AgentMain",
        "--url", "wss://localhost:5539/ws", "--id", AID], stdout=log, stderr=subprocess.STDOUT, cwd=ROOT)

async def main():
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
    procs = []
    try:
        async with websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx) as ws:
            await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-SWAP", "token": TOKEN}))
            for _ in range(10):
                m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                if m.get("type") == "handshake_ok": break

            async def wait_agent(t=40):
                for _ in range(int(t / 0.75)):
                    await ws.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
                    dl = asyncio.get_event_loop().time() + 0.8
                    while asyncio.get_event_loop().time() < dl:
                        try: m = json.loads(await asyncio.wait_for(ws.recv(), 0.4))
                        except Exception: break
                        if m.get("type") == "agent_list" and AID in m.get("agents", []): return True
                return False

            async def auth(pnonce):
                await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pnonce}))
                for _ in range(20):
                    m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                    if m.get("type") == "e_hello_r": break
                an = m.get("anonce")
                key = derive(PASS, pnonce, an)
                await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                          "pnonce": pnonce, "proof": proof(key, "panel", pnonce, an)}))
                for _ in range(10):
                    m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                    if m.get("type") == "e_auth_ok": break
                return key, m.get("approved"), m

            async def cmd(key, text, label):
                await ws.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": AID,
                                          "seq": 0, "data": enc(key, json.dumps({"type": "cmd", "cmd": "echo " + text}))}))
                got = None
                for _ in range(10):
                    m = json.loads(await asyncio.wait_for(ws.recv(), 3))
                    if m.get("type") == "e_app":
                        got = m; break
                if got is None: return None
                return json.loads(dec(key, got["data"]))

            # 1) ESKI ajan + E2E kontrol + komut
            procs.append(spawn_agent(os.path.join(ROOT, "scripts", "_swap_old.log")))
            assert await wait_agent(), "eski ajan kaydolmadi"
            print("PASS - eski ajan kaydoldu (%s)" % AID)
            k1, app1, hr = await auth(base64.b64encode(os.urandom(16)).decode())
            print("eski ajan admin:", hr.get("admin"), "-> " + ("PASS (false)" if hr.get("admin") == "false" else "FAIL"))
            r = await cmd(k1, "OLD_MARK", "eski")
            print("eski ajandan OLD_MARK:", "OLD_MARK" in (r or {}).get("output", ""), "-> " + ("PASS" if "OLD_MARK" in (r or {}).get("output", "") else "FAIL"))

            # 2) AYNI ID ile yeni ajan kaydolur (sunucu map'i değiştirir)
            procs.append(spawn_agent(os.path.join(ROOT, "scripts", "_swap_new.log")))
            await asyncio.sleep(3)
            # 3) Panel "sıfır bağlantı": yeni E2E görüşmesi → yeni ajana bağlan
            k2, app2, hr2 = await auth(base64.b64encode(os.urandom(16)).decode())
            print("sifir-baglanti onay:", app2, "-> " + ("PASS" if app2 == "true" else "FAIL"))
            r = await cmd(k2, "NEW_MARK", "yeni")
            print("yeni ajandan NEW_MARK:", "NEW_MARK" in (r or {}).get("output", ""), "-> " + ("PASS" if "NEW_MARK" in (r or {}).get("output", "") else "FAIL"))
            # 4) eski kapaninca yeni hala canli
            try: procs[0].kill(); subprocess.run(["taskkill", "/PID", str(procs[0].pid), "/T", "/F"], capture_output=True)
            except Exception: pass
            await asyncio.sleep(2)
            r = await cmd(k2, "AFTER_OLD_EXIT", "kalici")
            print("eski kapaninca yeni canli:", "AFTER_OLD_EXIT" in (r or {}).get("output", ""), "-> " + ("PASS" if "AFTER_OLD_EXIT" in (r or {}).get("output", "") else "FAIL"))
    finally:
        for p in procs:
            try:
                p.kill()
                subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], capture_output=True)
            except Exception: pass

asyncio.run(main())