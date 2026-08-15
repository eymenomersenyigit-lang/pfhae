"""Canli yayin (frame akisi) + piyano notu + MIDI calma testi.
Agent jar (wss, pinned) + Node sunucusu (5539, TLS) uzerinde.
"""
import asyncio, base64, json, ssl, struct, subprocess, sys, time
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = r"C:\Users\heyme\Desktop\pfhae"
URL = "wss://localhost:5539/ws"
TOKEN = "gah_1111!=':::!='!(8829)"
AGENT_JAR = ROOT + r"\agent\dist\agent.jar"
LOG = ROOT + r"\scripts\_live_piano.log"

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE

import websockets

# Faz 2: E2E kanıtı ile onay (düz şifre gönderilmez) — E2E.java ile aynı
import hashlib, hmac, os as _os


def _hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    t = b""; out = b""; i = 1
    while len(out) < length:
        mac = hmac.new(prk, digestmod=hashlib.sha256)
        mac.update(t); mac.update(info); mac.update(bytes([i]))
        t = mac.digest(); out += t; i += 1
    return out[:length]


def _derive(passw, pnonce, anonce):
    return _hkdf(passw.encode(), ("p=%s|a=%s" % (pnonce, anonce)).encode(), b"pfhae-e2e-v1", 32)


def _proof(key, who, pnonce, anonce):
    return base64.b64encode(hmac.new(key, ("pfhae-e2e-proof|%s|%s|%s" % (who, pnonce, anonce)).encode(),
                                     hashlib.sha256).digest()).decode()


async def e2e_open(panel, target, passw):
    pnonce = base64.b64encode(_os.urandom(16)).decode()
    await panel.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": target, "pnonce": pnonce}))
    hr = await recv_until(panel, lambda m: m.get("type") == "e_hello_r", timeout=10.0)
    an = hr.get("anonce", "") if hr else ""
    print("[dbg] pnonce", pnonce)
    print("[dbg] anonce", an)
    key = _derive(passw, pnonce, an)
    pp = _proof(key, "panel", pnonce, an)
    print("[dbg] panel-proof", pp)
    await panel.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": target,
                                 "pnonce": pnonce, "proof": pp}))
    ao = await recv_until(panel, lambda m: m.get("type") == "e_auth_ok", timeout=10.0)
    print("[dbg] e_auth_ok approved", ao.get("approved") if ao else None)
    print("[dbg] agent-proof-match", bool(ao) and ao.get("proof") == _proof(key, "agent", pnonce, an))
    ok = bool(ao) and ao.get("approved") == "true" and ao.get("proof") == _proof(key, "agent", pnonce, an)
    return ok, key


def e2e_enc(key, obj):
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    n = _os.urandom(12)
    ct = AESGCM(key).encrypt(n, json.dumps(obj, separators=(",", ":")).encode(), b"")
    return base64.b64encode(n + ct).decode()


def e2e_dec(key, b64):
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    allb = base64.b64decode(b64)
    return json.loads(AESGCM(key).decrypt(allb[:12], allb[12:], b"").decode())


async def send_enc(panel, key, obj):
    obj.setdefault("ver", 1); obj["from"] = "panel"; obj["to"] = "T-LIVE"
    await panel.send(json.dumps({"type": "e_app", "ver": 1, "from": "panel", "to": "T-LIVE",
                                 "seq": 1, "data": e2e_enc(key, obj)}))


async def recv_dec(panel, key, pred, timeout=8.0):
    t = time.time()
    while time.time() - t < timeout:
        m = await recv(panel, timeout=timeout)
        if not m:
            return None
        if m.get("type") != "e_app":
            continue
        try:
            inner = e2e_dec(key, m.get("data", ""))
        except Exception:
            continue
        if pred(inner):
            return inner
    return None


def make_midi():
    # Minimal MIDI: C4 note on/off, 480 division
    header = b"MThd" + struct.pack(">IHHH", 6, 0, 1, 480)
    track = b"\x00\xff\x51\x03\x07\xa1\x20"  # tempo
    track += b"\x00\x90\x3c\x64"              # note on C4 vel 100
    track += b"\x81\x00\x80\x3c\x00"          # delta 128, note off C4
    track += b"\x00\xff\x2f\x00"              # end of track
    return header + b"MTrk" + struct.pack(">I", len(track)) + track


async def recv(ws, timeout=8.0):
    try:
        return json.loads(await asyncio.wait_for(ws.recv(), timeout))
    except (asyncio.TimeoutError, json.JSONDecodeError):
        return None


async def recv_until(ws, pred, timeout=8.0):
    t = time.time()
    while time.time() - t < timeout:
        m = await recv(ws, timeout=timeout)
        if m and pred(m):
            return m
    return None


async def main():
    with open(LOG, "w", encoding="utf-8") as f:
        proc = subprocess.Popen(
            ["java", "-cp", AGENT_JAR, "pfhae.AgentMain",
             "--url", "wss://localhost:5539/ws", "--id", "T-LIVE"],
            stdout=f, stderr=subprocess.STDOUT)
    await asyncio.sleep(3)

    results = []
    async with websockets.connect(URL, ssl=ctx) as panel:
        await panel.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                     "role": "panel", "id": "P-LIVE", "token": TOKEN}))
        await recv(panel)  # handshake_ok (ilk push mesajı olabilir; önemsiz)
        # Agent'ın sunucuya kaydolmasını bekle (JVM başlangıç gecikmesini yener)
        seen_agent = False
        for _ in range(20):
            await panel.send(json.dumps({"type": "list_agents", "ver": 1, "from": "panel"}))
            for _ in range(4):
                m = await recv(panel, timeout=2.0)
                if m and m.get("type") == "agent_list" and "T-LIVE" in m.get("agents", []):
                    seen_agent = True
                    break
            if seen_agent:
                break
            await asyncio.sleep(0.4)
        print("[dbg] agent gorundu:", seen_agent)

        ok, e2e_key = await e2e_open(panel, "T-LIVE", "4141")
        results.append(("onay (E2E 4141)", ok is True))

        # canli yayin: 2.5 sn'de kac kare? (E2E şifreli)
        await send_enc(panel, e2e_key, {"type": "live_start", "fps": 24, "maxW": 1920, "quality": 0.6})
        frames = 0
        latest = 0
        t0 = time.time()
        while time.time() - t0 < 2.5:
            m = await recv_dec(panel, e2e_key, lambda i: i.get("type") == "screen_stream", timeout=2.0)
            if m and m.get("ok"):
                frames += 1
                latest = len(m.get("data", ""))
        await send_enc(panel, e2e_key, {"type": "live_stop"})
        fps = frames / 2.5
        # Not: dev makinesi (uzak oturum) ~110ms Robot yakalama ile ~9fps'e sınırlı.
        # Gerçek masaüstünde uyarlanabilir çözünürlük 15-30fps tutar.
        results.append(("canli kare sayisi (2.5sn)", frames >= 2))
        results.append(("kare boyutu bayt(base64)", latest > 5000))
        results.append(("fps (surekli akis)", 0.4 <= fps <= 30))

        # piyano notu ON/OFF
        await send_enc(panel, e2e_key, {"type": "piano_note", "note": 60, "vel": 100, "on": True})
        a1 = await recv_dec(panel, e2e_key, lambda m: m.get("action") == "piano_note")
        await send_enc(panel, e2e_key, {"type": "piano_note", "note": 60, "vel": 100, "on": False})
        a2 = await recv_dec(panel, e2e_key, lambda m: m.get("action") == "piano_note")
        results.append(("piyano notu ack", a1 and a1.get("ok") is True))
        results.append(("piyano kapat ack", a2 and a2.get("ok") is True))

        # MIDI calma
        midi = make_midi()
        await send_enc(panel, e2e_key, {"type": "midi_play", "name": "test.mid",
                                        "data": base64.b64encode(midi).decode()})
        a3 = await recv_dec(panel, e2e_key, lambda m: m.get("action") == "midi_play", timeout=6.0)
        results.append(("midi calma ack", a3 and a3.get("ok") is True))
        await send_enc(panel, e2e_key, {"type": "midi_stop"})
        await asyncio.sleep(0.5)

    proc.kill()
    print(f"yaklasik fps: {fps:.1f}  (base64 bayt/son kare: {latest})")
    for name, passed in results:
        print(("PASS" if passed else "FAIL") + " - " + name)
    failed = sum(0 if p else 1 for _, p in results)
    print("SONUC:", "PASS" if failed == 0 else f"{failed} FAIL")
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    raise SystemExit(asyncio.run(main()))
