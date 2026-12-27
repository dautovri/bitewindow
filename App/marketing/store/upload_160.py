"""Puts the 1.6.0 texts and screenshots on an editable App Store version. Submits nothing.

Usage: python3 upload_160.py VERSION [--go] [--texts|--shots] [locale ...]
Without --go it only checks the limits and lists what it would send.
"""
import json, os, subprocess, sys

HERE, APP = os.path.dirname(os.path.abspath(__file__)), "6834430484"
flags = {a for a in sys.argv[1:] if a.startswith("--")}
version, *only = [a for a in sys.argv[1:] if not a.startswith("--")]
os.environ["ASC_BYPASS_KEYCHAIN"] = "1"


def asc(*args):
    print("asc", " ".join(a if len(a) < 60 else a[:40].replace("\n", " ") + "…" for a in args))
    if "--go" in flags: subprocess.run(["asc", *args], check=True, stdout=subprocess.DEVNULL)


files = sorted(f for f in os.listdir(f"{HERE}/listing-1.6.0") if f.endswith(".json"))
version_id = None
if "--go" in flags:
    found = json.loads(subprocess.run(["asc", "versions", "list", "--app", APP, "--platform", "IOS", "--output", "json"], check=True, capture_output=True, text=True).stdout)["data"]
    version_id = next(v["id"] for v in found if v["attributes"]["versionString"] == version)
for name in files:
    locale = name[:-5]
    if only and locale not in only: continue
    text = json.load(open(f"{HERE}/listing-1.6.0/{name}"))
    assert len(text["description"]) <= 4000 and len(text["whatsNew"]) <= 4000 and len(text["promotionalText"]) <= 170, locale
    if "--shots" not in flags:
        asc("localizations", "update", "--version", version_id or version, "--locale", locale, "--description", text["description"],
            "--whats-new", text["whatsNew"], "--promotional-text", text["promotionalText"])
    if "--texts" not in flags:
        for folder, device in (("out-160", "IPHONE_69"), ("out-ipad-160", "IPAD_PRO_3GEN_129"), ("out-duo-160", "IPHONE_DUO")):
            path = f"{HERE}/{folder}/{locale}"
            if os.path.isdir(path):
                asc("screenshots", "upload", "--app", APP, "--version", version, "--locale", locale, "--path", path, "--device-type", device, "--replace", "--confirm")
