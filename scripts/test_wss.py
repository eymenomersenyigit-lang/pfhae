"""Java agent wss (pinned sertifika) baglanti testi."""
import subprocess, sys, time
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

JAR = r"C:\Users\heyme\Desktop\pfhae\agent\dist\agent.jar"
with open(r"C:\Users\heyme\Desktop\pfhae\scripts\_wss.log", "w", encoding="utf-8") as f:
    p = subprocess.Popen(
        ["java", "-cp", JAR, "pfhae.AgentMain", "--url", "wss://localhost:5539/ws", "--id", "T-WSS"],
        stdout=f, stderr=subprocess.STDOUT)
    time.sleep(5)
    p.kill()

log = open(r"C:\Users\heyme\Desktop\pfhae\scripts\_wss.log", encoding="utf-8", errors="replace").read()
print(log)
ok = "Handshake başarılı" in log or "Handshake ba" in log
print("RESULT:", "PASS - wss baglanti kuruldu" if ok else "FAIL - wss baglanti kurulamadi")
