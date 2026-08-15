import asyncio, base64, hashlib, hmac, json, os, ssl, sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "server"))
import websockets
import cryptography.hazmat.primitives.ciphers.aead as aead

PORT, TOKEN, PASS, AID = 5539, "gah_1111!=':::!='!(8829)", "4141", "T-HGE"
ctx = ssl.create_default_context(); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE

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

async def main():
    async with websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx) as ws:
        await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                  "role": "panel", "id": "P-HGE", "token": TOKEN}))
        for _ in range(8):
            if (m := await recv(ws)) and m.get("type") == "handshake_ok": break
        pn = base64.b64encode(os.urandom(16)).decode()
        await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
        an = None
        for _ in range(8):
            m = await recv(ws)
            if m and m.get("type") == "e_hello_r": an = m.get("anonce"); break
        key = derive(PASS, pn, an)
        await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                  "pnonce": pn, "proof": proof(key, "panel", pn, an)}))
        ao = None
        for _ in range(8):
            m = await recv(ws)
            if m and m.get("type") == "e_auth_ok": ao = m; break
        approved = bool(ao and ao.get("approved") == "true")
        print("PASS -" if approved else "FAIL -", "E2E onay")
        if not approved: return 1

        for name, inner in [
            ("fare konumu senkronu (mouse_move 122,42)",
             {"type": "mouse_move", "ver": 1, "from": "panel", "to": AID, "x": 122, "y": 42}),
            ("fare tiklamasi (mouse_click sol)",
             {"type": "mouse_click", "ver": 1, "from": "panel", "to": AID, "button": "left", "double": False}),
        ]:
            await app(ws, key, json.dumps(inner))
            got = None
            for _ in range(12):
                m = await recv(ws)
                if m and m.get("type") == "e_app":
                    try: got = json.loads(dec(key, m.get("data")))
                    except Exception: continue
                    break
            ok = bool(got) and got.get("type") == "input_ack" and got.get("ok") is True
            print("PASS -" if ok else "FAIL -", name, "" if ok else got)

        await app(ws, key, json.dumps({"type": "file_get", "ver": 1, "from": "panel",
                                       "to": AID, "name": "kdir.txt"}))
        gotf = None
        for _ in range(16):
            m = await recv(ws)
            if m and m.get("type") == "e_app":
                try: gotf = json.loads(dec(key, m.get("data")))
                except Exception: continue
                if gotf.get("type") == "file_data": break
        if gotf and gotf.get("ok") is True:
            got = base64.b64decode(gotf.get("data", "")).decode("utf-8")
            ok = got.strip() == "merhaba pfhae karsidan dosya testi 123"
            print("PASS -" if ok else "FAIL -", "karsidan dosya icerik dogru" if ok else f"icerik bozuk: {got!r}")
        else:
            print("FAIL -", "karsidan dosya", gotf)
    return 0

asyncio.run(main())