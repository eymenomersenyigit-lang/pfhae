"""E2E (uÃ§tan uca) doÄŸrulama: sunucu kÃ¶r; ÅŸifre dÃ¼z metin geÃ§mez; iÃ§erik AES-GCM."""
import asyncio
import base64
import hashlib
import hmac
import json
import os
import ssl
import subprocess
import sys
import time
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))
import websockets

PORT = 5539
TOKEN = "gah_1111!=':::!='!(8829)"
PASS = "4141"
AGENT_JAR = ROOT / "agent" / "dist" / "agent.jar"

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


# ---- E2E.java ile birebir aynÄ± (HKDF-SHA256 + HMAC kanÄ±t) ----

def hkdf(ikm: bytes, salt: bytes, info: bytes, length: int) -> bytes:
    mac = hmac.new(salt, digestmod=hashlib.sha256)
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    t = b""
    out = b""
    i = 1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256)
        mac.update(t)
        mac.update(info)
        mac.update(bytes([i]))
        t = mac.digest()
        out += t
        i += 1
    return out[:length]


def derive_key(passw: str, pnonce: str, anonce: str) -> bytes:
    ikm = passw.encode("utf-8")
    salt = ("p=" + pnonce + "|a=" + anonce).encode("utf-8")
    return hkdf(ikm, salt, b"pfhae-e2e-v1", 32)


def proof(key: bytes, who: str, pnonce: str, anonce: str) -> str:
    msg = f"pfhae-e2e-proof|{who}|{pnonce}|{anonce}".encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode()


def aes_gcm_encrypt(key, plain: str) -> str:
    import cryptography.hazmat.primitives.ciphers.aead as aead
    nonce = os.urandom(12)
    ct = aead.AESGCM(key).encrypt(nonce, plain.encode("utf-8"), b"")
    return base64.b64encode(nonce + ct).decode()


def aes_gcm_decrypt(key, b64: str) -> str:
    import cryptography.hazmat.primitives.ciphers.aead as aead
    allb = base64.b64decode(b64)
    return aead.AESGCM(key).decrypt(allb[:12], allb[12:], b"").decode("utf-8")


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


def treekill(p):
    subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], capture_output=True)


async def main():
    jar = ROOT / "scripts" / "_agent_e2e.log"
    env = dict(os.environ)
    proc = subprocess.Popen(
        ["java", "-jar", str(AGENT_JAR), "--url", f"wss://127.0.0.1:{PORT}/ws", "--id", "T-E2E"],
        stdout=open(jar, "w"), stderr=subprocess.STDOUT, cwd=str(AGENT_JAR.parent))
    print("[test] agent (jar) baslatildi", proc.pid)
    await asyncio.sleep(3.0)
    results = []

    async with websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx) as panel:
        await panel.send(json.dumps({
            "type": "handshake", "ver": 1, "from": "panel", "role": "panel", "id": "P-E2E", "token": TOKEN,
        }))
        for _ in range(6):
            if m := await recv(panel):
                if m.get("type") == "handshake_ok":
                    break
        seen = None
        for _ in range(30):
            await panel.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            for _ in range(4):
                m = await recv(panel, timeout=2.0)
                if m and m.get("type") == "agent_list":
                    got = m.get("agents", [])
                    break
            if "T-E2E" in got:
                seen = got
                break
            await asyncio.sleep(0.5)
        print("[test] agent gorundu:", seen)
        if "T-E2E" not in (seen or []):
            print("[test] agent gelmedi; log surada:", jar)
            treekill(proc)
            return 1

        pnonce = base64.b64encode(os.urandom(16)).decode()
        await panel.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": "T-E2E", "pnonce": pnonce}))
        hr = None
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "e_hello_r":
                hr = m
                break
        anonce = hr.get("anonce", "") if hr else ""
        results.append(("e_hello_r alindi", bool(anonce), hr))
        if not anonce:
            treekill(proc)
            for n, o, d in results:
                print(("PASS - " if o else "FAIL - ") + n, "" if o else d)
            return 1

        key = derive_key(PASS, pnonce, anonce)
        p_proof = proof(key, "panel", pnonce, anonce)
        await panel.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": "T-E2E",
                                     "pnonce": pnonce, "proof": p_proof}))
        ao = None
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "e_auth_ok":
                ao = m
                break
        approved = ao and ao.get("approved") == "true"
        results.append(("e_auth_ok onaylandi (+devreye alindi)", approved, ao))
        if not approved:
            treekill(proc)
            for n, o, d in results:
                print(("PASS - " if o else "FAIL - ") + n, "" if o else d)
            return 1
        # agent kanÄ±tÄ±nÄ± doÄŸrula
        results.append(("agent HMAC kaniti gecerli",
                        proof(key, "agent", pnonce, anonce) == ao.get("proof", ""), ao.get("proof")))

        # ÅŸifreli komut + ÅŸifreli yanÄ±t
        inner = json.dumps({"type": "cmd", "ver": 1, "from": "panel", "to": "T-E2E", "cmd": "echo E2E_OK"})
        enc = aes_gcm_encrypt(key, inner)
        print("[dbg] inner len:", len(inner), "enc len:", len(enc))
        await panel.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": "T-E2E",
                                     "seq": 1, "data": enc}))
        got = None
        for _ in range(8):
            m = await recv(panel)
            if m and m.get("type") == "e_app":
                got = m
                print("[dbg] e_app alindi seq=", m.get("seq"), "datalen=", len(m.get("data","")))
            elif m:
                print("[dbg] ara mesaj:", m.get("type"), str(m)[:120])
            if got:
                break
        plain = aes_gcm_decrypt(key, got.get("data")) if got else ""
        print("[dbg] plain len:", len(plain))
        dm = json.loads(plain)
        ok = dm.get("ok") is True and "E2E_OK" in dm.get("output", "")
        results.append(("sifreli cmd sifreli yanit", ok, plain[:120]))

        # yanlÄ±ÅŸ ÅŸifre â†’ red
        await panel.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": "T-E2E", "pnonce": "x"}))
        for _ in range(3):
            m = await recv(panel)
            if m and m.get("type") == "e_hello_r":
                wan = m.get("anonce")
                break
        wkey = derive_key("wrongpass", "x", wan)
        await panel.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": "T-E2E",
                                     "pnonce": "x", "proof": proof(wkey, "panel", "x", wan)}))
        wr = None
        for _ in range(3):
            m = await recv(panel)
            if m and m.get("type") == "e_auth_ok":
                wr = m
                break
        results.append(("yanÄ±s sifre reddedildi", wr and wr.get("approved") == "false", wr))

    treekill(proc)
    for n, o, d in results:
        print(("PASS - " if o else "FAIL - ") + n, "" if o else str(d))
    rc = 0 if all(o for _, o, _ in results) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
