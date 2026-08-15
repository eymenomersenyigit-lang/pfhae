"""Faz 5 Fabric modu iskeleti dogrulamasi (loom gerektirmeden, kaynak/kayır kontrolu)."""
import json
import re
import sys
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent.parent
MOD = ROOT / "mc_easteregg" / "fabric_mod"


def main():
    results = []

    # 1) fabric.mod.json
    modjson = json.loads((MOD / "src" / "main" / "resources" / "fabric.mod.json").read_text(encoding="utf-8"))
    entry = modjson["entrypoints"]["main"][0]
    entry_file = MOD / "src" / "main" / "java" / Path(*entry.split(".")).with_suffix(".java")
    results.append(("fabric.mod.json entrypoint java dosyasi var", entry_file.exists(), str(entry_file)))
    results.append(("depends fabric-api var", "fabric-api" in modjson.get("depends", {})))

    # 2) java brace dengesi + turlu temel sembol
    java = (MOD / "src" / "main" / "java" / "com" / "pfhae" / "mc" / "PfhaeEasterEgg.java").read_text(encoding="utf-8")
    bal = java.count("{") == java.count("}") and java.count("(") == java.count(")")
    results.append(("java brace/parantez dengeli", bal))
    results.append(("CommandRegistrationCallback kullaniliyor",
                    "CommandRegistrationCallback" in java and "CommandManager.literal" in java))

    # 3) lang key'leri Java'da kullaniliyor, lang dosyalari bu key'leri iceriyor
    used = set(re.findall(r'command\.pfhaee\.[\w.]+', java))
    missing_keys = []
    for lang in (MOD / "src" / "main" / "resources" / "assets" / "pfhaee" / "lang").glob("*.json"):
        data = json.loads(lang.read_text(encoding="utf-8"))
        for key in used:
            if key not in data:
                missing_keys.append(f"{lang.name}:{key}")
    results.append(("lang key'leri Java'da kullanilanlari kapsar", not missing_keys, missing_keys))

    # 4) gradle dosyalari
    for f in ("build.gradle", "settings.gradle", "gradle.properties"):
        results.append((f + " var", (MOD / f).exists()))

    for n, o, *d in results:
        print(("PASS - " if o else "FAIL - ") + n, ("" if o else (str(d[0]) if d else "")))
    rc = 0 if all(o for _, o, *_ in results) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(main())