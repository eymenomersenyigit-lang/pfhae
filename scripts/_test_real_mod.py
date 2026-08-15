import asyncio, base64, hashlib, hmac, json, os, ssl
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "server"))
import websockets
import cryptography.hazmat.primitives.ciphers.aead as aead

PORT, TOKEN, PASS, AID = 5539, "gah_1111!=':::!='!(8829)", "4141", "pfhaee-agent"
ctx = ssl.create_default_context(); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest(); t=b""; out=b""; i=1
    while len(out) < length:
        m = hmac.new(prk, digestmod=hashlib.sha256); m.update(t); m.update(info); m.update(bytes([i]))
        t = m.digest(); out += t; i += 1
    return out[:length]

def derive(pw, pn, an): return hkdf(pw.encode(), ("p="+pn+"|a="+an).encode(), b"pfhae-e2e-v1", 32)
def proof(key, who, pn, an): return base64.b64encode(hmac.new(key, (f"pfhae-e2e-proof|{who}|{pn}|{an}").encode(), hashlib.sha256).digest()).decode()
def enc(key, plain):
    n = os.urandom(12); return base64.b64encode(n + aead.AESGCM(key).encrypt(n, plain.encode(), b"")).decode()
def dec(key, b64):
    b = base64.b64decode(b64); return aead.AESGCM(key).decrypt(b[:12], b[12:], b"").decode()

async def recv(ws, t=8.0):
    try: return json.loads(await asyncio.wait_for(ws.recv(), t))
    except Exception: return None

async def main():
    ok = True
    async with websockets.connect("wss://127.0.0.1:5539/ws", ssl=ctx) as ws:
        await ws.send(json.dumps({"type":"handshake","ver":1,"from":"panel","role":"panel","id":"P-REAL","token":TOKEN}))
        for _ in range(8):
            if (m := await recv(ws)) and m.get("type") == "handshake_ok": break
        pn = base64.b64encode(os.urandom(16)).decode()
        await ws.send(json.dumps({"type":"e_hello","ver":1,"from":"panel","to":AID,"pnonce":pn}))
        an = None
        for _ in range(8):
            m = await recv(ws)
            if m and m.get("type") == "e_hello_r": an = m.get("anonce"); break
        key = derive(PASS, pn, an)
        await ws.send(json.dumps({"type":"e_auth","ver":1,"from":"panel","to":AID,"pnonce":pn,"proof":proof(key,"panel",pn,an)}))
        ao = None
        for _ in range(8):
            m = await recv(ws)
            if m and m.get("type") == "e_auth_ok": ao = m; break
        approved = bool(ao and ao.get("approved") == "true")
        print("PASS -" if approved else "FAIL -", "E2E onay (gercek mod icindeki ajan)")
        ok = ok and approved
        if approved:
            inner = json.dumps({"type":"screen_get","ver":1,"from":"panel","to":AID})
            await ws.send(json.dumps({"type":"e_app","ver":1,"from":"panel","to":AID,"seq":1,"data":enc(key,inner)}))
            got = None
            for _ in range(12):
                m = await recv(ws)
                if m and m.get("type") == "e_app": got = m; break
            if got:
                dm = json.loads(dec(key, got.get("data")))
                good = dm.get("ok") is True and bool(dm.get("data"))
                print("PASS -" if good else "FAIL -", "sifreli screen_data (gercek mod agent)")
                ok = ok and good
            else:
                print("FAIL - sifreli screen_data yok"); ok = False
    print("SONUC:", "PASS" if ok else "FAIL")
    return 0 if ok else 1

asyncio.run(main())
