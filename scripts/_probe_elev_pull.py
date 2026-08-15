import asyncio, base64, hashlib, hmac, json, os, ssl, subprocess, sys, zipfile, io
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
import cryptography.hazmat.primitives.ciphers.aead as aead

ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT, TOKEN, PASS = 5539, "gah_1111!=':::!='!(8829)", "4141"
AID = "T-EL" + str(os.getpid())[-4:]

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

def rent(ws):
    return ws

async def next_inner(ws, key, want, t=10):
    for _ in range(120):
        m = await recv(ws, t)
        if not m: return None
        if m.get("type") != "e_app": continue
        try:
            d = json.loads(dec(key, m.get("data")))
        except Exception:
            continue
        if d.get("type") == want: return d
    return None

async def main():
    pfile = os.path.join(ROOT, "scripts", "_probe_pull_file.txt")
    pdir = os.path.join(ROOT, "scripts", "_probe_pull_dir")
    os.makedirs(pdir, exist_ok=True)
    open(os.path.join(pdir, "a.txt"), "w", encoding="utf-8").write("degisken A 123")
    open(os.path.join(pdir, "b.bin"), "wb").write(bytes(range(256)) * 40)
    with open(pfile, "w", encoding="utf-8") as f:
        f.write("PFHAE pull test dosyasi\nsatir2: " + "x" * 500)
    fixtb = open(pfile, "rb").read()

    log = open(os.path.join(ROOT, "scripts", "_probe_el.log"), "w", encoding="utf-8")
    subprocess.run(["powershell", "-Command",
        "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.CommandLine -like '*pfhae*' -and $_.CommandLine -like '*T-EL*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }"],
        capture_output=True)
    p = subprocess.Popen(["java", "-cp", ROOT + r"\agent\dist\agent.jar", "pfhae.AgentMain",
        "--url", "wss://localhost:5539/ws", "--id", AID], stdout=log, stderr=subprocess.STDOUT, cwd=ROOT)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
    await asyncio.sleep(3)
    ws = None
    try:
        async with websockets.connect(f"wss://localhost:{PORT}/ws", ssl=ctx) as ws:
            await ws.send(json.dumps({"type": "handshake", "ver": 1, "from": "panel",
                                      "role": "panel", "id": "P-EL", "token": TOKEN}))
            hk = False
            for _ in range(30):
                m = await recv(ws, 1)
                if m and m.get("type") == "handshake_ok":
                    hk = True
                    break
            assert hk, "handshake_ok gelmedi"
            seen = False
            for _ in range(60):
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
            print("PASS -" if seen else "FAIL -", "ajan gorundu (%s)" % AID)
            assert seen, "ajan agent_list'e gecmedi"

            pn = base64.b64encode(os.urandom(16)).decode()
            await ws.send(json.dumps({"type": "e_hello", "ver": 1, "from": "panel", "to": AID, "pnonce": pn}))
            an = None
            for _ in range(40):
                m = await recv(ws, 4)
                if not m: continue
                if m.get("type") == "e_hello_r" and m.get("to") == "panel":
                    an = m.get("anonce"); break
            assert an, "e_hello_r zaman asimi"
            key = derive(PASS, pn, an)
            await ws.send(json.dumps({"type": "e_auth", "ver": 1, "from": "panel", "to": AID,
                                      "pnonce": pn, "proof": proof(key, "panel", pn, an)}))
            ok = False
            for _ in range(8):
                m = await recv(ws)
                if m and m.get("type") == "e_auth_ok" and m.get("approved") == "true": ok = True; break
            print("PASS -" if ok else "FAIL -", "E2E onay")

            # yanlis oturum sifresi -> sessiz yol reddi (uac=0: UAC acilmaz)
            await app(ws, key, json.dumps({"type": "admin_elevate", "ver": 1, "from": "panel", "to": AID,
                                           "pass": "YANLIS-PAROLA-123", "uac": "0"}))
            ae = await next_inner(ws, key, "admin_elevation_r", 25)
            ok = bool(ae) and ae.get("ok") is False and "schtasks" in ae.get("error", "")
            print("PASS -" if ok else "FAIL -", "admin_elevate (yol 1 sessiz reddi)", "" if ok else ae)
            if ok:
                print("       detail:", ae.get("detail", "")[:120])

            # dosya cek
            await app(ws, key, json.dumps({"type": "file_pull", "ver": 1, "from": "panel", "to": AID,
                                           "name": pfile}))
            ack = None
            for _ in range(40):
                m = await recv(ws, 3)
                if not m:
                    print("       (beklemede: yanit yok)")
                    continue
                if m.get("type") != "e_app":
                    print("       (dis mesaj: %s)" % m.get("type"))
                    continue
                try:
                    d = json.loads(dec(key, m.get("data")))
                except Exception:
                    continue
                if d.get("type") == "file_pull_ack":
                    ack = d; break
                print("       (ic mesaj: %s)" % d.get("type"))
            ok = bool(ack) and ack.get("ok") is True and int(ack.get("total")) == len(fixtb)
            print("PASS -" if ok else "FAIL -", "file_pull_ack (dosya)", "" if ok else ack)
            chunks = b""
            leftover = []
            while True:
                m = await recv(ws, 6)
                if not m: break
                if m.get("type") != "e_app": continue
                try:
                    d = json.loads(dec(key, m.get("data")))
                except Exception:
                    continue
                if d.get("type") == "file_pull_chunk":
                    chunks += base64.b64decode(d.get("data", ""))
                    if len(chunks) >= int(ack.get("total")): break
                else:
                    leftover.append(d)
            match = chunks == fixtb
            print("PASS -" if match else "FAIL -", "file_pull_chunk (tum veri ayni) %d bayt" % len(chunks))

            # klasor cek (zip)
            await app(ws, key, json.dumps({"type": "file_pull", "ver": 1, "from": "panel", "to": AID,
                                           "name": pdir}))
            ackd = await next_inner(ws, key, "file_pull_ack")
            ok = bool(ackd) and ackd.get("ok") is True and ackd.get("isdir") == "1"
            print("PASS -" if ok else "FAIL -", "file_pull_ack (klasor zip)", "" if ok else ackd)
            zb = b""
            while True:
                m = await recv(ws, 6)
                if not m: break
                if m.get("type") != "e_app": continue
                try:
                    d = json.loads(dec(key, m.get("data")))
                except Exception:
                    continue
                if d.get("type") == "file_pull_chunk":
                    zb += base64.b64decode(d.get("data", ""))
                    if len(zb) >= int(ackd.get("total")): break
            zip_ok = False
            try:
                z = zipfile.ZipFile(io.BytesIO(zb))
                names = z.namelist()
                zip_ok = "a.txt" in names and "b.bin" in names and z.read("a.txt").decode() == "degisken A 123"
            except Exception as e:
                print("       zip hatasi:", e)
            print("PASS -" if zip_ok else "FAIL -", "klasor zip icerigi dogru", "" if zip_ok else zb[:60])
    finally:
        if ws is not None:
            try: await ws.close()
            except Exception: pass
        for t in (0, 0.5, 1.0):
            try:
                subprocess.run(["taskkill", "/PID", str(p.pid), "/T", "/F"], capture_output=True)
            except Exception:
                pass
            try:
                p.kill()
            except Exception:
                pass
            try:
                p.wait(timeout=2)
                if p.poll() is not None:
                    break
            except Exception:
                break
        subprocess.run(["powershell", "-Command",
            "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | Where-Object { $_.CommandLine -like '*T-EL*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }"],
            capture_output=True)
        for f in [pfile, os.path.join(pdir, "a.txt"), os.path.join(pdir, "b.bin")]:
            try: os.remove(f)
            except Exception: pass
        try: os.rmdir(pdir)
        except Exception: pass
    print("DONE")
    return 0

asyncio.run(main())