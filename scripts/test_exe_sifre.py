"""EXE ile E2E erisim: agent exe (headless) + Node 5539 (wss) + Python panel.

Faz 2 politikasi: duz metin sifre gecmez; onay HMAC kanit (e_hello/e_auth) ile.
- duz metin approval_request reddedilir
- yanlis sifre E2E kaniti reddedilir
- dogru sifre E2E kaniti erisim acar (agent HMAC kaniti dogrulanir)
- sifreli komut + sifreli canli yayin calisir
"""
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
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

PORT = 5539
TOKEN = "gah_1111!=':::!='!(8829)"
AGENT_EXE = ROOT / "agent" / "exe" / "pfhae-agent" / "pfhae-agent.exe"
TARGET = "T-EXE-S"

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def recv_until(ws, pred, timeout=10.0):
    t = time.time()
    while time.time() - t < timeout:
        m = await recv(ws, timeout=timeout)
        if m and pred(m):
            return m
    return None


def hkdf(ikm, salt, info, length):
    return HKDF(algorithm=hashes.SHA256(), length=length, salt=salt, info=info).derive(ikm)


def derive_key(passw, pnonce, anonce):
    ikm = passw.encode("utf-8")
    salt = ("p=" + pnonce + "|a=" + anonce).encode("utf-8")
    return hkdf(ikm, salt, b"pfhae-e2e-v1", 32)


def proof(key, who, pnonce, anonce):
    msg = f"pfhae-e2e-proof|{who}|{pnonce}|{anonce}".encode("utf-8")
    return base64.b64encode(hmac.new(key, msg, hashlib.sha256).digest()).decode()


def e2e_enc(key, obj):
    n = os.urandom(12)
    ct = AESGCM(key).encrypt(n, json.dumps(obj, separators=(",", ":")).encode(), b"")
    return base64.b64encode(n + ct).decode()


def e2e_dec(key, b64):
    allb = base64.b64decode(b64)
    return json.loads(AESGCM(key).decrypt(allb[:12], allb[12:], b"").decode())


async def e2e_auth(panel, target, passw):
    """E2E kanit ile erisim acmayi dener. Dondurur: (ok, key, detail)."""
    pnonce = base64.b64encode(os.urandom(16)).decode()
    await panel.send(json.dumps({
        "type": "e_hello", "ver": 1, "from": "panel", "to": target, "pnonce": pnonce}))
    hr = await recv_until(panel, lambda m: m.get("type") == "e_hello_r")
    if not hr:
        return False, None, "e_hello_r yok"
    anonce = hr.get("anonce", "")
    key = derive_key(passw, pnonce, anonce)
    pa = proof(key, "panel", pnonce, anonce)
    await panel.send(json.dumps({
        "type": "e_auth", "ver": 1, "from": "panel", "to": target,
        "pnonce": pnonce, "proof": pa}))
    ao = await recv_until(panel, lambda m: m.get("type") == "e_auth_ok")
    if not ao:
        return False, key, "e_auth_ok yok"
    ok = ao.get("approved") == "true"
    valid = ao.get("proof", "") == proof(key, "agent", pnonce, anonce)
    return ok and valid, key, ao


async def send_eapp(panel, key, obj):
    obj.setdefault("ver", 1)
    obj["from"] = "panel"
    obj["to"] = TARGET
    await panel.send(json.dumps({
        "type": "e_app", "ver": 1, "from": "panel", "to": TARGET,
        "seq": 1, "data": e2e_enc(key, obj)}))


async def main():
    results = []
    if not AGENT_EXE.exists():
        print("FAIL - agent exe yok:", AGENT_EXE)
        return 1
    log = ROOT / "scripts" / "_agent_exe_sifre.log"
    with open(log, "w", encoding="utf-8") as lf:
        proc = subprocess.Popen([str(AGENT_EXE), "--id", TARGET], stdout=lf, stderr=lf)
    print(f"[test] agent exe baslatildi (pid {proc.pid})")
    await asyncio.sleep(2.5)
    try:
        async with websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx) as panel:
            await panel.send(json.dumps({
                "type": "handshake", "ver": 1,
                "from": "panel", "role": "panel", "id": "P-EXE-S", "token": TOKEN}))
            await recv_until(panel, lambda m: m.get("type") == "handshake_ok")

            seen = None
            for _ in range(20):
                await panel.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
                got = []
                for _ in range(4):
                    m = await recv(panel, timeout=2.0)
                    if m and m.get("type") == "agent_list":
                        got = m.get("agents", [])
                        break
                if TARGET in got:
                    seen = got
                    break
                await asyncio.sleep(0.5)
            print("[test] agent gorundu:", seen)

            # 1) duz metin approval_request reddedilmeli (Faz 2 politikasi)
            await panel.send(json.dumps({
                "type": "approval_request", "ver": 1,
                "from": "panel", "to": TARGET, "session": "P-EXE-S", "password": "4141"}))
            r = await recv_until(panel, lambda m: m.get("type") == "approval_response", timeout=8.0)
            results.append(("duz metin approval reddedilmeli", r is None or r.get("approved") is not True, r))

            # 2) yanlis sifre E2E kaniti reddedilmeli
            okW, _, aoW = await e2e_auth(panel, TARGET, "wrong")
            results.append(("yanlis sifre E2E reddedildi", okW is False, aoW))

            # 3) dogru sifre E2E kaniti onaylar (+ agent kaniti gecerli)
            okR, key, ao = await e2e_auth(panel, TARGET, "4141")
            results.append(("dogru sifre E2E onay (exe)", okR is True, ao))

            # 4) sifreli komut + sifreli yanit
            await send_eapp(panel, key, {"type": "cmd", "cmd": "echo EXE_SIFRE_OK"})
            app = await recv_until(panel, lambda m: m.get("type") == "e_app", timeout=10.0)
            cr = None
            if app:
                try:
                    cr = e2e_dec(key, app.get("data", ""))
                except Exception as e:
                    cr = {"err": str(e), "ok": False, "output": ""}
            results.append(("sifreli komut calisti (exe)", bool(cr) and "EXE_SIFRE_OK" in cr.get("output", ""), cr))

            # 5) sifreli canli yayin smoke (exe frame gonderiyor mu?)
            await send_eapp(panel, key, {"type": "live_start", "fps": 24, "maxW": 1280, "quality": 0.6})
            got = 0
            latest = 0
            t0 = time.time()
            while time.time() - t0 < 2.0:
                m = await recv(panel, timeout=1.5)
                if not m or m.get("type") != "e_app":
                    continue
                try:
                    inner = e2e_dec(key, m.get("data", ""))
                except Exception:
                    continue
                if inner.get("type") == "screen_stream" and inner.get("ok"):
                    got += 1
                    latest = len(inner.get("data", ""))
            await send_eapp(panel, key, {"type": "live_stop"})
            results.append(("sifreli canli yayin frame (exe)", got >= 2, f"{got} kare ({latest} b)"))
    finally:
        if proc.poll() is None:
            proc.kill()

    for name, ok, data in results:
        print(("PASS - " if ok else "FAIL - ") + name, "" if ok else str(data))
    rc = 0 if all(o for _, o, _ in results) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))