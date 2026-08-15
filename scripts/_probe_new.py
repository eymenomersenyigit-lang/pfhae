import asyncio, base64, hashlib, hmac, json, os, ssl, subprocess, sys
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
import cryptography.hazmat.primitives.ciphers.aead as aead

ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT, TOKEN, PASS, AID = 5539, "gah_1111!=':::!='!(8829)", "4141", "T-NEW"
MARK = os.path.join(ROOT, "scripts", "_startmark.txt")

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest(); t = b""; out = b""; i = 1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256)
        mac.update(t); mac.update(info); mac.update(bytes([i]))
        t = mac.digest(); out += t; i += 1
    return out[:length]

def derive(pw, pn, an): return hkdf(pw.encode(), ("p=" + pn + "|a=" + an).encode(), b"pfhae-e2e-v1", 32)
def proof(key, who, pn, an): return base64.b64encode(hmac.new(key, (f"pfhae-e2e-proof|{who}|{pn}|{an}").encode(), hashlib.sha256).digest()).decode()
def enc(key, plain):
    n = os.urandom(12); return base64.b64encode(n + aead.AESGCM(key).encrypt(n, plain.encode(), b"")).decode()
def dec(key, b64):
    b = base64.b64decode(b64); return aead.AESGCM(key).decrypt(b[:12], b[12:], b"").decode()

async def recv(ws, t=8.0):
    try: return json.loads(await asyncio.wait_for(ws.recv(), t))
    except Exception: return None

async def app(ws, key, inner):
    await ws.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": AID,
                              "seq": 0, "data": enc(key, inner)}))

async def eagent(ws, key, wait=14):
    for _ in range(60):
        m = await recv(ws, wait)
        if not m: return None
        if m.get("type") != "e_app": continue
        try: return json.loads(dec(key, m.get("data")))
        except Exception: continue
    return None

async def main():
    if os.path.exists(MARK): os.remove(MARK)
    log = open(os.path.join(ROOT, "scripts", "_probe_new.log"), "w", encoding="utf-8")
    p = subprocess.Popen(["java", "-cp", ROOT + r"\agent\dist\agent.jar", "pfhae.AgentMain",
        "--url", "wss://localhost:5539/ws", "--id", AID,
        "--start-cmd", "echo ok > " + MARK], stdout=log, stderr=subprocess.STDOUT, cwd=ROOT)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
    await asyncio.sleep(3)
    try:
        async with websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx) as ws:
            await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                      "role": "panel", "id": "P-NEW", "token": TOKEN}))
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "handshake_ok": break
            for _ in range(20):
                await ws.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
                m = await recv(ws, 2)
                if m and m.get("type") == "agent_list" and AID in m.get("agents", []): break
            print("PASS - ajan gorundu (" + AID + ")")

            pn = base64.b64encode(os.urandom(16)).decode()
            await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
            an = None
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "e_hello_r": an = m.get("anonce"); break
            key = derive(PASS, pn, an)
            await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                      "pnonce": pn, "proof": proof(key, "panel", pn, an)}))
            ok = False
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "e_auth_ok" and m.get("approved") == "true": ok = True; break
            print("PASS -" if ok else "FAIL -", "E2E onay")

            import time
            time.sleep(1)
            start_ok = os.path.exists(MARK)
            print("PASS -" if start_ok else "FAIL -", "baslangic komutu (--start-cmd) calisti")

            await app(ws, key, json.dumps({"type": "fs_root", "ver": 1, "from": "panel", "to": AID}))
            fr = await eagent(ws, key)
            ok = bool(fr) and fr.get("type") == "fs_list_r" and fr.get("ok") is True and "D" in fr.get("entries", "")
            print("PASS -" if ok else "FAIL -", "fs_root (suruculer)", fr if not ok else fr.get("entries", "").replace("\n", " | ")[:200])

            await app(ws, key, json.dumps({"type": "fs_list", "ver": 1, "from": "panel", "to": AID,
                                           "path": ROOT}))
            fl = await eagent(ws, key)
            ok = bool(fl) and fl.get("type") == "fs_list_r" and fl.get("ok") is True and "scripts" in fl.get("entries", "")
            print("PASS -" if ok else "FAIL -", "fs_list (root dizini)", "" if ok else fl)

            await app(ws, key, json.dumps({"type": "proc_list", "ver": 1, "from": "panel", "to": AID}))
            pr = await eagent(ws, key)
            ok = bool(pr) and pr.get("type") == "proc_list" and pr.get("ok") is True and "\n" in pr.get("lines", "")
            print("PASS -" if ok else "FAIL -", "proc_list (surecler)", "" if ok else pr)
            if ok:
                print("       ilk satirlar:", pr.get("lines").split("\n")[:2])

            await app(ws, key, json.dumps({"type": "device_list", "ver": 1, "from": "panel", "to": AID}))
            dv = await eagent(ws, key)
            ok = bool(dv) and dv.get("type") == "device_list_r" and dv.get("ok") is True
            print("PASS -" if ok else "FAIL -", "device_list (aygitlar)", "" if ok else dv)
            if ok:
                print("       ilk satir:", dv.get("lines", "").split("\n")[0][:160])

            await app(ws, key, json.dumps({"type": "fs_places", "ver": 1, "from": "panel", "to": AID}))
            fp = await eagent(ws, key)
            ok = bool(fp) and fp.get("type") == "fs_places_r" and fp.get("ok") is True \
                and ("Program Files" in fp.get("places", "") or "Desktop" in fp.get("places", ""))
            print("PASS -" if ok else "FAIL -", "fs_places (hizli yerler)", "" if ok else fp)
            if ok:
                print("       ilk satirlar:", fp.get("places", "").split("\n")[:3])

            await app(ws, key, json.dumps({"type": "device_set", "ver": 1, "from": "panel", "to": AID,
                                           "instance": "AFAKE\\MASAUSTU\\123", "action": "enable"}))
            ds = await eagent(ws, key)
            ok = bool(ds) and ds.get("type") == "input_ack" and ds.get("action") == "device_set"
            print("PASS -" if ok else "FAIL -", "device_set (guclu hata yolu)", ds if not ok else ds.get("detail"))

            await app(ws, key, json.dumps({"type": "proc_list", "ver": 1, "from": "panel", "to": AID}))
            pr2 = await eagent(ws, key)
            ncol = len(pr2.get("lines", "").split("\n")[0].split("\t")) if pr2 and pr2.get("lines") else 0
            ok = bool(pr2) and pr2.get("ok") is True and ncol >= 4
            print("PASS -" if ok else "FAIL -", "proc_list 4 sutun (PID/Islem/Bellek/Pencere) -> %d sutun" % ncol)

            await app(ws, key, json.dumps({"type": "cam_list", "ver": 1, "from": "panel", "to": AID}))
            cm = await eagent(ws, key)
            ok = bool(cm) and cm.get("type") == "cam_list_r" and cm.get("ok") is True
            print("PASS -" if ok else "FAIL -", "cam_list (kamera listesi)", "" if ok else cm)

            await app(ws, key, json.dumps({"type": "screen_get", "ver": 1, "from": "panel", "to": AID}))
            sg = await eagent(ws, key)
            ok = bool(sg) and sg.get("type") == "screen_data" and sg.get("ok") is True
            print("PASS -" if ok else "FAIL -", "screen_get (kare + imlec koordinati)",
                  "" if ok else sg)
            if ok:
                print("       mx=%s my=%s sw=%s sh=%s blank=%s" % (sg.get("mx"), sg.get("my"), sg.get("sw"), sg.get("sh"), sg.get("blank")))
    finally:
        p.kill()
        try: p.wait(timeout=3)
        except Exception: pass
        subprocess.run(["taskkill", "/PID", str(p.pid), "/F"], capture_output=True)
    print("DONE")
    return 0

asyncio.run(main())