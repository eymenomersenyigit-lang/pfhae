import asyncio, base64, hashlib, hmac, json, os, ssl, subprocess, sys
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
import sys as _s
sys.path.insert(0, r"C:\Users\heyme\Desktop\pfhae\server")
import websockets
ROOT = r"C:\Users\heyme\Desktop\pfhae"
PORT=5539; TOKEN="gah_1111!=':::!='!(8829)"; PASS="4141"

def hkdf(ikm, salt, info, length):
    prk = hmac.new(salt, ikm, hashlib.sha256).digest()
    t=b""; out=b""; i=1
    while len(out)<length:
        mac=hmac.new(prk, digestmod=hashlib.sha256); mac.update(t); mac.update(info); mac.update(bytes([i]))
        t=mac.digest(); out+=t; i+=1
    return out[:length]
def dk(pw,pn,an): return hkdf(pw.encode(), ("p=%s|a=%s"%(pn,an)).encode(), b"pfhae-e2e-v1",32)
def prf(k,who,pn,an): return base64.b64encode(hmac.new(k,("pfhae-e2e-proof|%s|%s|%s"%(who,pn,an)).encode(),hashlib.sha256).digest()).decode()
async def recv(ws,t=6.0):
    try: return json.loads(await asyncio.wait_for(ws.recv(),t))
    except Exception: return None

async def main():
    log=open(r"C:\Users\heyme\Desktop\pfhae\scripts\_probe.log","w",encoding="utf-8")
    p=subprocess.Popen(["java","-cp",ROOT+r"\agent\dist\agent.jar","pfhae.AgentMain",
        "--url","wss://localhost:5539/ws","--id","T-PROBE"],stdout=log,stderr=subprocess.STDOUT,cwd=ROOT)
    await asyncio.sleep(3)
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname=False; ctx.verify_mode=ssl.CERT_NONE
    async with websockets.connect("wss://localhost:5539/ws",ssl=ctx) as ws:
        await ws.send(json.dumps({"type":"handshake","ver":1,"from":"panel","role":"panel","id":"P-PROBE","token":TOKEN}))
        for _ in range(6):
            m=await recv(ws)
            if m and m.get("type")=="handshake_ok": print("handshake_ok"); break
        for _ in range(15):
            await ws.send(json.dumps({"type":"list_agents","ver":1,"from":"panel"}))
            for _ in range(4):
                m=await recv(ws,2)
                if m and m.get("type")=="agent_list" and "T-PROBE" in m.get("agents",[]): break
            else: continue
            print("agent gorundu"); break
        pn=base64.b64encode(os.urandom(16)).decode()
        await ws.send(json.dumps({"type":"e_hello","ver":1,"from":"panel","to":"T-PROBE","pnonce":pn}))
        hr=None
        for _ in range(6):
            m=await recv(ws)
            print("  <-", m and m.get("type"))
            if m and m.get("type")=="e_hello_r": hr=m; break
        an=hr.get("anonce","") if hr else ""
        print("anonce len", len(an))
        key=dk(PASS,pn,an)
        await ws.send(json.dumps({"type":"e_auth","ver":1,"from":"panel","to":"T-PROBE","pnonce":pn,"proof":prf(key,"panel",pn,an)}))
        ao=None
        for _ in range(6):
            m=await recv(ws)
            print("  <-",m.get("type"))
            if m and m.get("type")=="e_auth_ok": ao=m; break
        print("approved:", ao.get("approved") if ao else None,
              "agent-proof-ok:", bool(ao) and prf(key,"agent",pn,an)==ao.get("proof",""))
    p.kill()

asyncio.run(main())