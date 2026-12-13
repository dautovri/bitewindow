#!/usr/bin/env python3
"""Fetch per-species facts from Wikidata (CC0) and photo licences from Wikimedia Commons.

Writes tools/fishguide/wikidata/facts.json: {id: {qid, labels{lang}, iucn, image{file,url,author,license,licenseUrl}}}.
Run again to refresh; nothing here is hand-edited.
"""
import json, pathlib, time, urllib.parse, urllib.request

HERE = pathlib.Path(__file__).parent
UA = {"User-Agent": "BiteCurveFishGuide/1.0 (fish guide data build)"}
LANGS = ['ar', 'bn', 'ca', 'cs', 'da', 'de', 'el', 'en', 'es', 'fi', 'fr', 'gu', 'he', 'hi', 'hr', 'hu', 'id',
         'it', 'ja', 'kn', 'ko', 'ml', 'mr', 'ms', 'nb', 'nl', 'or', 'pa', 'pl', 'pt', 'pt-br', 'ro', 'ru', 'sk',
         'sl', 'sv', 'ta', 'te', 'th', 'tr', 'uk', 'ur', 'vi', 'zh-hans', 'zh-hant', 'zh', 'zh-cn', 'zh-tw', 'no']
IUCN = {"Q211005": "LC", "Q719675": "NT", "Q278113": "VU", "Q11394": "EN", "Q219127": "CR",
        "Q237350": "EX", "Q3245245": "DD", "Q239509": "EW"}


def get(url):
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30) as r:
                return json.load(r)
        except Exception as e:  # noqa: BLE001
            time.sleep(2 + attempt * 3)
            err = e
    raise err


def sparql(q):
    return get("https://query.wikidata.org/sparql?format=json&query=" + urllib.parse.quote(q))


def main():
    rows = [l.split("\t") for l in (HERE / "catalog.tsv").read_text().splitlines() if l and not l.startswith("#")]
    names = sorted({r[1] for r in rows})
    values = " ".join(json.dumps(n) for n in names)
    res = sparql(f"""SELECT ?item ?name ?iucn ?image WHERE {{
      VALUES ?name {{ {values} }} ?item wdt:P225 ?name . ?item wdt:P105 wd:Q7432 .
      OPTIONAL {{ ?item wdt:P141 ?iucn }} OPTIONAL {{ ?item wdt:P18 ?image }} }}""")
    by_name = {}
    for b in res["results"]["bindings"]:
        n = b["name"]["value"]
        e = by_name.setdefault(n, {"qid": b["item"]["value"].rsplit("/", 1)[1], "iucn": None, "images": []})
        if "iucn" in b:
            e["iucn"] = IUCN.get(b["iucn"]["value"].rsplit("/", 1)[1], e["iucn"])
        if "image" in b and b["image"]["value"] not in e["images"]:
            e["images"].append(b["image"]["value"])
    missing = [n for n in names if n not in by_name]
    if missing:
        print("not found on Wikidata:", missing)
    qids = [e["qid"] for e in by_name.values()]
    labels = {}
    for i in range(0, len(qids), 40):
        chunk = qids[i:i + 40]
        d = get("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=labels|aliases&ids="
                + "|".join(chunk) + "&languages=" + "|".join(LANGS))
        for q, ent in d["entities"].items():
            labels[q] = {k: v["value"] for k, v in ent.get("labels", {}).items()}
    overrides = json.loads((HERE / "image_overrides.json").read_text())
    files = {}
    for e in by_name.values():
        e["files"] = [urllib.parse.unquote(u.rsplit("/", 1)[1]) for u in e["images"]]
        files.update({f: None for f in e["files"]})
    files.update({f: None for k, f in overrides.items() if not k.startswith("_")})
    names_list = list(files)
    for i in range(0, len(names_list), 20):
        chunk = names_list[i:i + 20]
        time.sleep(1.5)
        info = get("https://commons.wikimedia.org/w/api.php?action=query&format=json&prop=imageinfo"
                   "&iiprop=url|extmetadata|size&iiurlwidth=900&titles="
                   + urllib.parse.quote("|".join("File:" + f for f in chunk)))
        norm = {n["to"]: n["from"] for n in info["query"].get("normalized", [])}
        for page in info["query"]["pages"].values():
            ii = (page.get("imageinfo") or [None])[0]
            if not ii:
                continue
            m = ii.get("extmetadata", {})
            title = norm.get(page["title"], page["title"])
            files[title.split(":", 1)[1]] = {
                "file": page["title"].split(":", 1)[1], "url": ii.get("thumburl") or ii["url"],
                "page": ii.get("descriptionurl"), "author": m.get("Artist", {}).get("value", ""),
                "license": m.get("LicenseShortName", {}).get("value", ""),
                "licenseUrl": m.get("LicenseUrl", {}).get("value", ""),
                "width": ii.get("thumbwidth"), "height": ii.get("thumbheight")}
    out = {}
    for r in rows:
        sid, sci = r[0], r[1]
        e = by_name.get(sci)
        if not e:
            continue
        wanted = [overrides[sid]] if sid in overrides else e["files"]
        image = next((files[f] for f in wanted if files.get(f)), None)
        out[sid] = {"qid": e["qid"], "scientific": sci, "iucn": e["iucn"], "labels": labels.get(e["qid"], {}),
                    "image": image, "otherImages": [files[f] for f in e["files"][1:] if files.get(f)]}
    (HERE / "wikidata" / "facts.json").write_text(json.dumps(out, ensure_ascii=False, indent=1))
    print(len(out), "species written")


if __name__ == "__main__":
    main()
