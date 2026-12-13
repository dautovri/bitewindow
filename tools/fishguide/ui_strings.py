#!/usr/bin/env python3
"""Put the fish guide's interface strings into both apps.

English keys: ui_strings.json. Translations: ui_l10n/<lang>.json ({key: text}, iOS placeholders).
iOS: adds or updates each key in App/BiteWindow/Localizable.xcstrings.
Android: adds or replaces just these strings in res/values*/strings.xml (the full
xcstrings_to_android.py run also rewrites strings this change does not own).
"""
import html, json, pathlib, re, sys

HERE = pathlib.Path(__file__).parent
ROOT = HERE.parent.parent
sys.path.insert(0, str(ROOT / "android/tools"))
import xcstrings_to_android as x  # noqa: E402

CATALOG = ROOT / "App/BiteWindow/Localizable.xcstrings"
RES = ROOT / "android/app/src/main/res"


def placeholders(s):
    return sorted(re.findall(r"%(?:\d+\$)?(?:@|lld|d)", re.sub(r"%(\d+)\$", "%", s)))


def android_name(key):
    return x.name_for(key, set())


def main():
    keys = json.loads((HERE / "ui_strings.json").read_text())
    tr = {p.stem: json.loads(p.read_text()) for p in sorted((HERE / "ui_l10n").glob("*.json"))}
    cat = json.loads(CATALOG.read_text())
    problems = []
    for key in keys:
        entry = cat["strings"].setdefault(key, {})
        locs = entry.setdefault("localizations", {})
        for lang, table in tr.items():
            value = table.get(key)
            if not value:
                problems.append(f"{lang}: missing {key!r}")
                continue
            if placeholders(value) != placeholders(key):
                problems.append(f"{lang}: placeholders differ in {key!r}: {value!r}")
                continue
            if "stringUnit" in locs.get(lang, {}) and lang not in ("en",) and key in ("Done", "Water", "Water temperature"):
                continue  # already translated and reviewed with the app
            locs[lang] = {"stringUnit": {"state": "translated", "value": value}}
    CATALOG.write_text(json.dumps(cat, ensure_ascii=False, indent=2, separators=(",", ": ")) + "\n")

    folders = {"values": None}
    for lang in tr:
        folders[x.FOLDERS.get(lang, f"values-{lang}")] = lang
    for folder, lang in folders.items():
        path = RES / folder / "strings.xml"
        if not path.exists():
            problems.append(f"no {path}")
            continue
        s = path.read_text()
        for key in keys:
            value = key if lang is None else (tr[lang].get(key) or "")
            if not value:
                continue
            text, _ = x.to_android(value)
            name = android_name(key)
            line = f'    <string name="{name}">{text}</string>\n'
            pattern = re.compile(rf'    <string name="{re.escape(name)}"[^>]*>.*?</string>\n', re.S)
            if pattern.search(s):
                if name in ("water", "water_temperature", "done") and lang is not None:
                    continue
                s = pattern.sub(lambda _: line, s, count=1)
            else:
                s = s.replace("</resources>", line + "</resources>")
        path.write_text(s)
    print(f"{len(keys)} keys, {len(tr)} languages, {len(problems)} problems")
    for p in problems[:40]:
        print(" ", p)


if __name__ == "__main__":
    main()
