"""Faz2 — SUNUCU-KÖR kanıtı: sunucu (RawLog) trafikte şifreyi/komut içeriğini DÜZ METİN göremez.
- e_hello/e_auth kanıtı üzerinden E2E aç; şifreli 'cmd' gönder; yanıtı AES-GCM çöz.
- Sunucunun gördüğü tüm ham çerçevelerde gizli marker YOK olmalı ve uygulama iletimi yalnızca e_app (şifreli)."""
import asyncio, base64, hashlib, hmac, json, os, ssl, subprocess, sys, time
from pathlib import Path
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")
sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "server"))
import websockets

ROOT = Path(__file__).resolve().parent.parent
PORT = 9566
PASS = "4141"
TOKEN = "gah_1111!=':::!='!(8829)"
SECRET = "SILENT_MARKER_K9xyz"
RAW = ROOT / "scripts" / "_raw_blind.log"
AGENT_JAR = ROOT / "agent" / "dist" / "agent.jar"

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    t=b""; out=b""; i=1
    while len(out)<length:
        mac=hmac.new(prk, digestmod=hashlib.sha256); mac.update(t); mac.update(info); mac.update(bytes([i]))
        t=mac.digest(); out+=t; i+=1
    return out[:length]
def derive_key(pw, pn, an):
    return hkdf(pw.encode(), ("p="+pn+"|a="+an).encode(), b"pfhae-e2e-v1", 32)
def proof(key, who, pn, an):
    return base64.b64encode(hmac.new(key, ("pfhae-e2e-proof|%s|%s|%s"%(who,pn,an)).encode(), hashlib.sha256).digest()).decode()
def enc(key, plain):
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    n=os.urandom(12); ct=AESGCM(key).encrypt(n, plain.encode(), b"")
    return base64.b64encode(n+ct).decode()
def dec(key, b64):
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    allb=base64.b64decode(b64); return AESGCM(key).decrypt(allb[:12], allb[12:], b"").decode()

async def recv(ws, to=8.0):
    try: return json.loads(await asyncio.wait_for(ws.recv(), to))
    except Exception: return None

async def main():
    if RAW.exists(): RAW.unlink()
    env = dict(os.environ); env["PFHAE_PORT"]=str(PORT); env["PFHAE_RAWLOG"]=str(RAW)
    srv = subprocess.Popen(["node", str(ROOT/"server"/"server.mjs")], env=env,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    c_agent = subprocess.Popen(["java","-jar",str(AGENT_JAR),"--url",f"wss://127.0.0.1:{PORT}/ws","--id","T-BLIND"],
                               stdout=(ROOT/"scripts"/"_agent_blind.log").open("wb"), stderr=subprocess.STDOUT)
    results=[]
    try:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname=False; ctx.verify_mode=ssl.CERT_NONE
        for _ in range(30):
            try:
                ws = await asyncio.wait_for(websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx),1); break
            except Exception: await asyncio.sleep(0.4)
        else:
            print("FAIL sunucu"); return 1
        await ws.send(json.dumps({"type":"handshake","ver":1,"from":"panel","role":"panel","id":"P-BLIND","token":TOKEN}))
        for _ in range(6):
            if (m:=await recv(ws)) and m.get("type")=="handshake_ok": break
        for _ in range(20):
            await ws.send(json.dumps({"type":"list_agents","ver":1,"from":"panel"}))
            for _ in range(4):
                m=await recv(ws,2.0)
                if m and m.get("type")=="agent_list" and "T-BLIND" in m.get("agents",[]): break
            else: continue
            break
        # E2E el sıkışması
        pn = base64.b64encode(os.urandom(16)).decode()
        await ws.send(json.dumps({"type":"e_hello","ver":1,"from":"panel","to":"T-BLIND","pnonce":pn}))
        hr=None
        for _ in range(6):
            m=await recv(ws)
            if m and m.get("type")=="e_hello_r": hr=m; break
        an = hr.get("anonce","")
        results.append(("e_hello_r", bool(an)))
        key = derive_key(PASS, pn, an)
        await ws.send(json.dumps({"type":"e_auth","ver":1,"from":"panel","to":"T-BLIND","pnonce":pn,
                                  "proof":proof(key,"panel",pn,an)}))
        ao=None
        for _ in range(6):
            m=await recv(ws)
            if m and m.get("type")=="e_auth_ok": ao=m; break
        results.append(("e_auth_ok onay", ao and ao.get("approved")=="true"))
        # şifreli tek komut + yanıt
        inner=json.dumps({"type":"cmd","ver":1,"from":"panel","to":"T-BLIND","cmd":"echo "+SECRET})
        await ws.send(json.dumps({"type":"e_app","ver":1,"from":"panel","to":"T-BLIND","seq":7,"data":enc(key,inner)}))
        got=None
        for _ in range(10):
            m=await recv(ws)
            if m and m.get("type")=="e_app": got=m; break
        plain=dec(key, got.get("data")) if got else ""
        results.append(("şifreli cmd → şifreli yanıt (E2E_OK içerir)", SECRET in plain))
        await asyncio.sleep(0.6)
        await ws.close()
    finally:
        c_agent.kill(); srv.terminate()
        try: srv.wait(3)
        except Exception: srv.kill()
    # —— SUNUCU-KÖR denetimi: ham çerçeveler ——
    rawlines = RAW.read_text(encoding="utf-8", errors="replace").splitlines() if RAW.exists() else []
    frames = []
    for ln in rawlines:
        try: frames.append(json.loads(ln))
        except Exception: frames.append({"__raw": ln})
    types=[f.get("type","?") for f in frames]
    joined_all="\n".join(rawlines)
    results.append(("ham log mevcut", len(frames) > 0))
    results.append(("MARKER hiçbir çerçevede düz metin YOK", SECRET not in joined_all))
    results.append(("PASS 'password' düz metin yok", 'password' not in joined_all))
    has_cmd_plain = any(f.get("type")=="cmd" for f in frames if isinstance(f, dict))
    results.append(("düz 'cmd' çerçevvesi yok (yalnız e_app/control)", not has_cmd_plain))
    anon_types = sorted({f.get("type") for f in frames if isinstance(f,dict)})
    print("sunucunun gördüğü türler:", anon_types)
    for n,o in results:
        print(("PASS - " if o else "FAIL - ")+n)
    rc = 0 if all(o for _,o in results) else 1
    print("SONUC:", "PASS" if rc==0 else "FAIL")
    return rc

if __name__=="__main__":
    try:
        raise SystemExit(asyncio.run(main()))
    except SystemExit as e:
        sys.exit(e.code)