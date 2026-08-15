"""Faz3: server_stat + server_log akışını doğrular (sunucu ayrı process)."""
import asyncio, json, subprocess, sys, os, time, signal
sys.stdout.reconfigure(encoding="utf-8", errors="replace")
sys.stderr.reconfigure(encoding="utf-8", errors="replace")
import websockets

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NODE = "node"; PORT = 9563

async def main():
    env = dict(os.environ); env["PFHAE_PORT"] = str(PORT); env["PFHAE_NAME"] = "Faz3Test"
    p = subprocess.Popen([NODE, os.path.join(ROOT,"server","server.mjs")], env=env,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        import ssl
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        ctx.check_hostname = False
        ctx.verify_mode = ssl.CERT_NONE
        for _ in range(30):
            try:
                ws = await asyncio.wait_for(websockets.connect(f"wss://127.0.0.1:{PORT}/ws", ssl=ctx), 1)
                break
            except Exception:
                await asyncio.sleep(0.4)
        else:
            print("FAIL - sunucu açılmadı"); return 1
        # token: server'dan aynı; burada doğru tokenı üret
        import re
        src = open(os.path.join(ROOT,"server","server.mjs"), encoding="utf-8").read()
        m = re.search(r"const ENCRYPTED = '([^']+)'", src)
        encrypted = m.group(1)
        import base64
        key = b"pfhae24"
        buf = base64.b64decode(encrypted)
        tok = "".join(chr(buf[i] ^ key[i % len(key)]) for i in range(len(buf)))
        await ws.send(json.dumps({"type":"handshake","ver":1,"from":"panel","role":"panel",
                                  "id":"P-F3","token":tok}))
        stat = None; log = None
        end = time.time()+8
        while time.time() < end:
            raw = await asyncio.wait_for(ws.recv(), 2)
            m2 = json.loads(raw)
            if m2.get("type")=="server_stat": stat=m2
            if m2.get("type")=="server_log": log=m2
            if stat and log: break
        if not stat:
            print("FAIL - server_stat alınmadı"); return 1
        info = f"ad={stat.get('name')} port={stat.get('port')} tls={stat.get('tls')} oturum=[{stat.get('sessions')}]"
        print("PASS server_stat:", info)
        print("log satırı var:", bool(log and log.get("lines")))
        await ws.close()
        return 0 if stat.get("name")=="Faz3Test" else 1
    finally:
        p.terminate()
        try: p.wait(3)
        except Exception: p.kill()

if __name__=="__main__":
    import base64 as _b
    raise SystemExit(asyncio.run(main()))