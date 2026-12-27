"""BiteCurve 1.6.0 store screenshots: iPhone 6.9" and iPad 13", every App Store language.

RAW/<locale>/<screen>.png are real simulator captures in that language, each with
spots and a map of its own country. captions_160.json: locale -> screen ->
[eyebrow, headline]. Teal canvas, caption at the top, the real screen in a frame
running off the bottom edge. No prices, no "free"/"Pro".

Usage: python3 compose_160.py phone|ipad RAW OUT [locale ...]
"""
import json, os, subprocess, sys, tempfile
from concurrent.futures import ProcessPoolExecutor
from PIL import Image
import shotkit
from shotkit import Slide

HERE = os.path.dirname(os.path.abspath(__file__))
KIND, RAW, OUT, ONLY = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
TEAL, GLOW = (0, 118, 132), (32, 164, 178)
ORDER = {
    "phone": ["detail", "map", "fish", "planner", "offline", "factors", "journal", "tide", "guide"],
    "ipad": ["detail", "pick", "map", "planner", "factors", "journal"],
}[KIND]
# NOAA tide tables are for US coasts. The Australian page makes no claims about solunar
# times, tides or Australian species, so it leaves out the slides that show them.
SKIP = {"en-AU": {"factors", "fish", "guide", "pick", "tide"}}
TOP = 640
if KIND == "ipad":
    shotkit.W, shotkit.H, TOP = 2064, 2752, 660
    shotkit.SCREEN_W, shotkit.BEZEL = 1760, 44
    shotkit.PHONE_W = shotkit.SCREEN_W + 2 * shotkit.BEZEL
    shotkit.RADIUS = 52
SCALE = 1.0 if KIND == "phone" else 1.12
CAPTIONS = json.load(open(f"{HERE}/captions_160.json"))


def screens(locale):
    return [s for s in ORDER if s not in SKIP.get(locale, ()) and (s != "tide" or locale == "en-US")]


def compose(job):
    locale, i, screen, layer = job
    s = Slide(color=TEAL, glow=GLOW, ink=(255, 255, 255))
    text = Image.open(layer)
    s.img.paste(text, (0, 40), text)
    s.phone(Image.open(f"{RAW}/{locale}/{screen}.png"), top=TOP)
    s.save(f"{OUT}/{locale}/{i:02d}.png")


if __name__ == "__main__":
    tmp = tempfile.mkdtemp()
    tool = f"{tmp}/textlayer"
    subprocess.run(["xcrun", "--toolchain", "default", "swiftc", "-O", f"{HERE}/textlayer.swift", "-o", tool], check=True)
    texts, jobs = [], []
    for locale in ONLY or CAPTIONS:
        os.makedirs(f"{OUT}/{locale}", exist_ok=True)
        for i, screen in enumerate(screens(locale), 1):
            eyebrow, headline = CAPTIONS[locale][screen]
            layer = f"{tmp}/{locale}-{screen}.png"
            texts.append(dict(out=layer, width=shotkit.W, height=TOP - 60, scale=SCALE, eyebrow=eyebrow, headline=headline, lang=locale.split("-")[0]))
            jobs.append((locale, i, screen, layer))
    json.dump(texts, open(f"{tmp}/jobs.json", "w"))
    sizes = subprocess.run([tool, f"{tmp}/jobs.json"], check=True, capture_output=True, text=True).stdout
    for row in sizes.splitlines():
        if int(row.split()[-1]) < 92: print("small caption:", row)
    with ProcessPoolExecutor(8) as pool: list(pool.map(compose, jobs))
    print(len(jobs), "slides")
