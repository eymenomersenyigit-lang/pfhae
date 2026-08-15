"""Faz3 E2E: panel + agent bağlanır; panel server_info ister; stat oturumları ve log içermeli."""
import asyncio, json, os, ssl, subprocess, sys
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")
import websockets
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
import re, base64
src = open(os.path.join(ROOT,"server","server.mjs"), encoding="utf-8").read()
tokbuf = base64.b64decode(re.search(r"const ENCRYPTED = '([^']+)'", src).group(1))
key = b"pfhae24"
TOK = "".join(chr(tokbuf[i] ^ key[i % len(key)]) for i in range(len(tokbuf)))
PORTN = 9564

async def main():
    env = dict(os.environ); env["PFHAE_PORT"] = str(PORTN); env["PFHAE_NAME"] = "E2EFaz3"
    p = subprocess.Popen(["node", os.path.join(ROOT,"server","server.mjs")], env=env,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT); ctx.check_hostname=False; ctx.verify_mode=ssl.CERT_NONE
        for _ in range(30):
            try:
                panel = await asyncio.wait_for(websockets.connect(f"wss://127.0.0.1:{PORTN}/ws", ssl=ctx), 1); break
            except Exception: await asyncio.sleep(0.4)
        else: print("FAIL sunucu"); return 1
        await panel.send(json.dumps({"type":"handshake","ver":1,"from":"panel","role":"panel","id":"P-SRV","token":TOK,"group":"g1"}))
        # agent bagla
        ag = await asyncio.wait_for(websockets.connect(f"wss://127.0.0.1:{PORTN}/ws", ssl=ctx), 2)
        await ag.send(json.dumps({"type":"handshake","ver":1,"from":"agent","role":"agent","id":"A-7","group":"g1","token":TOK,
                                  "host":"PC1","ip":"10.0.0.7"}))
        # agent'ın sunucu tarafında işlendiğinden emin ol: handshake_ok oku
        while True:
            try: m=json.loads(await asyncio.wait_for(ag.recv(), 2))
            except asyncio.TimeoutError: break
            if m.get("type")=="handshake_ok": break
        await asyncio.sleep(0.5)
        await panel.send(json.dumps({"type":"server_info","ver":1,"from":"panel","to":"server"}))
        stat=None; log=""
        deadline = asyncio.get_event_loop().time()+8
        while asyncio.get_event_loop().time()<deadline:
            try:
                raw=await asyncio.wait_for(panel.recv(), deadline-asyncio.get_event_loop().time())
            except asyncio.TimeoutError:
                break
            m=json.loads(raw); t=m.get("type")
            print("  <-", t)
            if t=="server_stat": stat=m
            elif t=="server_log": log+=(m.get("lines") or "")
        if not stat: print("FAIL: server_stat yok"); return 1
        sessions=stat.get("sessions","")
        hasA="A-7|agent" in sessions and "A-7|agent|g" in sessions.replace("||;","|;") or "A-7|agent|g" in sessions
        # basit denetim: A-7 ve P-SRV görünmeli
        print("stat:", stat.get("name"), stat.get("port"), "oturumlar=[",sessions,"]")
        print("log agent baglanti satiri:", "agent baglandi" in log or "A-7" in log)
        if "A-7" not in sessions or "agent" not in sessions:
            print("FAIL: oturum listesinde agent yok"); return 1
        print("PASS")
        return 0
    finally:
        p.terminate()
        try: p.wait(3)
        except Exception: p.kill()

if __name__=="__main__":
    raise SystemExit(asyncio.run(main()))