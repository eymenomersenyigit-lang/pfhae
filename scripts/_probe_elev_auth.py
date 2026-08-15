import asyncio, json, ssl, sys, os, subprocess, base64, hashlib, hmac, time
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT, TOKEN, PASS = 5539, "gah_1111!=':::!='!(8829)", "4141"
AID = "T-ELVA"
LOG = os.path.join(ROOT, "scripts", "_elev_auth.log")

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
    iv = os.urandom(12)
    ct = AESGCM(key).encrypt(iv, plain.encode(), None)
    return base64.b64encode(iv + ct).decode()
def dec(key, b64):
    raw = base64.b64decode(b64)
    return AESGCM(key).decrypt(raw[:12], raw[12:], None).decode()

def log(f, s):
    with open(LOG, "a", encoding="utf-8") as fh:
        fh.write(f"[{time.strftime('%H:%M:%S')}] {s}\n")

async def recv_until(ws, pred, timeout=5):
    dl = asyncio.get_running_loop().time() + timeout
    while asyncio.get_running_loop().time() < dl:
        task = asyncio.ensure_future(ws.recv())
        try:
            m = json.loads(await asyncio.wait_for(task, max(0.05, dl - asyncio.get_running_loop().time())))
        except (asyncio.TimeoutError, asyncio.CancelledError, websockets.exceptions.ConnectionClosed):
            return None
        if pred(m): return m
    return None

async def auth_flow(ws, pw, label):
    pn = base64.b64encode(os.urandom(16)).decode()
    await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
    hr = await recv_until(ws, lambda m: m.get("type") == "e_hello_r")
    if hr is None:
        log(LOG, f"{label}: e_hello_r yok"); return None, None, None, None
    an = hr.get("anonce", "")
    adm = hr.get("admin")
    k = derive(pw or "", pn, an)
    await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                              "pnonce": pn, "proof": proof(k, "panel", pn, an)}))
    ao = await recv_until(ws, lambda m: m.get("type") == "e_auth_ok")
    if ao is None:
        log(LOG, f"{label}: e_auth_ok yok"); return pn, an, None, None
    ok = ("true" == ao.get("approved"))
    log(LOG, f"{label}: admin={adm} approved={ao.get('approved')}")
    return pn, an, ok, (k if ok else None)

async def main():
    open(LOG, "w", encoding="utf-8").close()
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
    exe = os.path.join(ROOT, r"agent\exe\pfhae-agent\pfhae-agent.exe")
    p = subprocess.Popen([exe, "--url", "wss://localhost:5539/ws", "--id", AID],
                         stdout=open(os.path.join(ROOT, "scripts", "_elev_agent_run.log"), "w", encoding="utf-8"),
                         stderr=subprocess.STDOUT, cwd=ROOT)
    await asyncio.sleep(8)
    ws = None
    try:
        ws = await websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx)
        await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-ELV", "token": TOKEN}))
        for _ in range(10):
            m = json.loads(await asyncio.wait_for(ws.recv(), 3))
            if m.get("type") == "handshake_ok": break
        # agent listede görünene kadar bekle (kaydolmak ~2-4 sn sürer)
        seen = False
        for _ in range(40):
            await ws.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            m = await recv_until(ws, lambda m: m.get("type") == "agent_list", 1.5)
            if m and AID in m.get("agents", []):
                seen = True; break
            await asyncio.sleep(1)
        assert seen, "agent listeye giremedi"
        log(LOG, "1. yukseltilmemis ajan listede (admin beklenen: false)")

        pn0, an0, ok0, key0 = await auth_flow(ws, PASS, "DOKGUN non-elevated")
        assert ok0 is True, "non-elevated dogru sifre onayi basarisiz!"
        log(LOG, "2. erisim sifresi ile onay OK (E2E oturum anahtari alindi)")

        await ws.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": AID,
                                  "data": enc(key0, json.dumps({"type": "admin_elevate", "ver": 1, "from": "panel", "to": AID, "pass": PASS}))}))
        elev_r = await recv_until(ws, lambda m: m.get("type") == "e_app", 10)
        if elev_r is None:
            log(LOG, "3. admin_elevation_r gelmedi"); print("FAIL: admin_elevation_r gelmedi"); return
        inner = json.loads(dec(key0, elev_r["data"]))
        log(LOG, "3. admin_elevation_r: " + json.dumps(inner))
        print("YUKSELTME ISTENDI ->", inner.get("ok"), inner.get("status"), inner.get("detail"))
        print("  >>> SIMDI UAC PENCERESINDE EVET DEYIN <<<")

        # eski cikar, yeni (yukseitilmiş) kopya kaydolanakadar bekle
        elev_reg = False
        for _ in range(100):
            await asyncio.sleep(1)
            await ws.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            m = await recv_until(ws, lambda m: m.get("type") == "agent_list", 1.5)
            if m and AID in m.get("agents", []):
                # henüz yeni kopya mı eski mi bilinmez; admin=süyle anlıyoruz
                pn = base64.b64encode(os.urandom(16)).decode()
                await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
                hr = await recv_until(ws, lambda m: m.get("type") == "e_hello_r", 2)
                if hr and hr.get("admin") == "true":
                    an = hr.get("anonce", "")
                    kx = derive("", pn, an)
                    await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                              "pnonce": pn, "proof": proof(kx, "panel", pn, an)}))
                    ao = await recv_until(ws, lambda m: m.get("type") == "e_auth_ok", 2)
                    if ao is not None:
                        log(LOG, f"4.yukseitilmis: admin=true empty-pass approved={ao.get('approved')}")
                        print("YUKSELTILMIS KOPYA admin=true, bos-sifre onay:", ao.get("approved"))
                        elev_reg = True
                        break
        if not elev_reg:
            log(LOG, "4. yukseitilmis kopya ile temiz bos-sifre testi yapilamadi")
            print("FAIL: yukseitilmis kopya ele geçirilrken sorun — loglara bak")
    except Exception as e:
        log(LOG, "HATA: " + str(e))
        print("HATA:", e)
    finally:
        try:
            if ws: await ws.close()
        except Exception: pass
        try:
            p.kill()
            subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], capture_output=True)
        except Exception: pass

asyncio.run(main())