"""E2E + ekran yolu EXE ile: el sıkışma -> şifreli screen_get -> şifreli screen_data."""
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
import cryptography.hazmat.primitives.ciphers.aead as aead

PORT = 5539
TOKEN = "gah_1111!=':::!='!(8829)"
PASS = "4141"
AGENT_EXE = ROOT / "agent" / "exe" / "pfhae-agent" / "pfhae-agent.exe"

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    t = b""
    out = b""
    i = 1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256)
        mac.update(t); mac.update(info); mac.update(bytes([i]))
        t = mac.digest(); out += t; i += 1
    return out[:length]


def derive_key(passw, pnonce, anonce):
    ikm = passw.encode("utf-8")
    salt = ("p=" + pnonce + "|a=" + anonce).encode("utf-8")
    return hkdf(ikm, salt, b"pfhae-e2e-v1", 32)


def proof(key, who, pnonce, anonce):
    msg = f"pfhae-e2e-proof|{who}|{pnonce}|{anonce}".encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode()


def enc(key, plain):
    nonce = os.urandom(12)
    ct = aead.AESGCM(key).encrypt(nonce, plain.encode("utf-8"), b"")
    return base64.b64encode(nonce + ct).decode()


def dec(key, b64):
    allb = base64.b64decode(b64)
    return aead.AESGCM(key).decrypt(allb[:12], allb[12:], b"").decode("utf-8")


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def main():
    log = ROOT / "scripts" / "_agent_e2e_screen.log"
    proc = subprocess.Popen([str(AGENT_EXE), "--id", "T-E2S"],
                            stdout=open(log, "w"), stderr=subprocess.STDOUT)
    print("agent exe baslatildi", proc.pid)
    await asyncio.sleep(3.0)
    results = []
    async with websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx) as panel:
        await panel.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                     "role": "panel", "id": "P-E2S", "token": TOKEN}))
        for _ in range(6):
            if (m := await recv(panel)) and m.get("type") == "handshake_ok":
                break
        seen = None
        for _ in range(30):
            await panel.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            for _ in range(4):
                m = await recv(panel, timeout=2.0)
                if m and m.get("type") == "agent_list":
                    got = m.get("agents", [])
                    break
            if "T-E2S" in got:
                seen = got; break
            await asyncio.sleep(0.5)
        print("agent gorundu:", seen)
        if "T-E2S" not in (seen or []):
            proc.kill(); return 1

        # E2E el sıkışması
        pnonce = base64.b64encode(os.urandom(16)).decode()
        await panel.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": "T-E2S", "pnonce": pnonce}))
        anonce = None
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "e_hello_r":
                anonce = m.get("anonce"); break
        key = derive_key(PASS, pnonce, anonce)
        await panel.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": "T-E2S",
                                     "pnonce": pnonce, "proof": proof(key, "panel", pnonce, anonce)}))
        ao = None
        for _ in range(6):
            m = await recv(panel)
            if m and m.get("type") == "e_auth_ok":
                ao = m; break
        approved = ao and ao.get("approved") == "true"
        results.append(("E2E onay (exe)", approved, ao))
        if not approved:
            proc.kill()
            for n, o, d in results: print(("PASS - " if o else "FAIL - ") + n, d)
            return 1

        # şifreli screen_get -> şifreli screen_data
        inner = json.dumps({"type": "screen_get", "ver": 1, "from": "panel", "to": "T-E2S"})
        await panel.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": "T-E2S",
                                     "seq": 1, "data": enc(key, inner)}))
        got = None
        for _ in range(10):
            m = await recv(panel)
            if m and m.get("type") == "e_app":
                got = m; break
        if not got:
            results.append(("sifreli screen_data geldi", False, "yanit yok"))
        else:
            inner2 = dec(key, got.get("data"))
            dm = json.loads(inner2)
            ok = dm.get("ok") is True and bool(dm.get("data"))
            results.append(("sifreli screen_data geldi", ok, {k: dm.get(k) for k in ("ok", "sw", "sh", "blank", "headless")}))
    proc.kill()
    for n, o, d in results:
        print(("PASS - " if o else "FAIL - ") + n, "" if o else str(d))
    rc = 0 if all(o for _, o, _ in results) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))