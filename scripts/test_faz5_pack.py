"""Faz 5 datapack dogrulamasi: JSON'lar parse edilir, fonksiyon/tag/yaygin baglari tutarli mi?"""
import json
import sys
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent.parent
PACK = ROOT / "mc_easteregg" / "pfhaee"
DATA = PACK / "data"


def main():
    results = []

    # 1) tum json parse
    jsons = list(DATA.rglob("*.json")) + [PACK / "pack.mcmeta"]
    ok_json = True
    for p in jsons:
        try:
            json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            ok_json = False
            print("  JSON HATASI:", p, e)
    results.append(("json dosyalari gecerli", ok_json))

    # 2) gerekli dosyalar var
    funcs = {
        "pfhaee:load": DATA / "pfhaee" / "function" / "load.mcfunction",
        "pfhaee:loop": DATA / "pfhaee" / "function" / "loop.mcfunction",
        "pfhaee:special": DATA / "pfhaee" / "function" / "special.mcfunction",
        "pfhaee:secret": DATA / "pfhaee" / "advancement" / "secret.json",
    }
    missing = [k for k, v in funcs.items() if not v.exists()]
    results.append(("core fonksiyon/adv dosyalari var", not missing))

    # 3) load tag -> pfhaee:load
    load_tag = json.loads((DATA / "minecraft" / "tags" / "function" / "load.json").read_text(encoding="utf-8"))
    results.append(("load tag pfhaee:load iceriyor", "pfhaee:load" in load_tag.get("values", [])))

    # 4) fonksiyonlar birbirine referans veriyor
    loop = (DATA / "pfhaee" / "function" / "loop.mcfunction").read_text(encoding="utf-8")
    special = (DATA / "pfhaee" / "function" / "special.mcfunction").read_text(encoding="utf-8")
    results.append(("loop -> special cagiriyor", "pfhaee:special" in loop))
    results.append(("special -> advance pfhaee:secret", "pfhaee:secret" in special))
    results.append(("special advancement grant kullaniyor",
                    "advancement grant" in special and "only" in special))

    # 5) degiskenler tutarli
    load = (DATA / "pfhaee" / "function" / "load.mcfunction").read_text(encoding="utf-8")
    results.append(("scoreboard tutarli (#t + pfhae_time)",
                    "#t" in load and "pfhae_time" in load and "pfhae_time" in special))

    for n, o in results:
        print(("PASS - " if o else "FAIL - ") + n)
    rc = 0 if all(o for _, o in results) else 1
    print("SONUC:", "PASS" if rc == 0 else "FAIL")
    return rc


if __name__ == "__main__":
    raise SystemExit(main())