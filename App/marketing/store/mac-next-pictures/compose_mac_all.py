"""Mac App Store pictures, 2880x1800, in every store language: an unedited capture of the real window, one-line caption at
the top (textlayer.swift, so every script is shaped), brand colour. No prices, no "free"/"Pro" wording, no paywall.

RAW/<store locale>/<screen>.png. JOBS is JSON: {locale: [[screen, eyebrow, headline, optional window width], ...]}.
Usage: python3 compose_mac_all.py JOBS RAW OUT r,g,b r,g,b WINDOW_WIDTH TEXTLAYER_SWIFT
"""
import json, os, subprocess, sys, tempfile
from concurrent.futures import ProcessPoolExecutor
from PIL import Image, ImageDraw, ImageFilter
JOBS, RAW, OUT, WIDTH, SWIFT = json.load(open(sys.argv[1])), sys.argv[2], sys.argv[3], int(sys.argv[6]), sys.argv[7]
COLOR, GLOW = (tuple(map(int, a.split(","))) for a in sys.argv[4:6])
W, H, TOP = 2880, 1800, 380

def compose(job):
    raw, layer, out, width = job
    img = Image.new("RGB", (W, H), COLOR)
    m = Image.new("L", (W, H), 0)
    ImageDraw.Draw(m).ellipse((-300, -900, W + 300, 900), fill=255)
    img.paste(Image.new("RGB", (W, H), GLOW), (0, 0), m.filter(ImageFilter.GaussianBlur(300)).point(lambda v: int(v * 0.8)))
    text = Image.open(layer)
    img.paste(text, (0, 30), text)
    shot = Image.open(raw).convert("RGBA")
    h = round(shot.height * width / shot.width)
    shot = shot.resize((width, h), Image.LANCZOS)
    x = (W - width) // 2
    sh = Image.new("RGBA", (W, H + 400), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle((x, TOP + 24, x + width, TOP + 24 + h), radius=44, fill=(0, 8, 20, 110))
    sh = sh.filter(ImageFilter.GaussianBlur(50)).crop((0, 0, W, H))
    img.paste(sh, (0, 0), sh)
    img.paste(shot, (x, TOP), shot)
    img.save(out)

if __name__ == "__main__":
    tmp = tempfile.mkdtemp()
    subprocess.run(["xcrun", "--toolchain", "default", "swiftc", "-O", SWIFT, "-o", f"{tmp}/textlayer"], check=True)
    texts, jobs = [], []
    for loc, slides in JOBS.items():
        os.makedirs(f"{OUT}/{loc}", exist_ok=True)
        lang = loc if loc.startswith("zh") else loc.split("-")[0]
        for i, (screen, eyebrow, head, *width) in enumerate(slides, 1):
            layer = f"{tmp}/{loc}-{i}.png"
            texts.append(dict(out=layer, width=W, height=TOP - 50, scale=1.07, eyebrow=eyebrow, lang=lang,
                              headline=head.replace("-\n", "-").replace("\n", "" if lang[:2] in ("ja", "zh", "th") else " ")))
            jobs.append((f"{RAW}/{loc}/{screen}.png", layer, f"{OUT}/{loc}/{i:02d}.png", (width or [WIDTH])[0]))
    json.dump(texts, open(f"{tmp}/jobs.json", "w"))
    for row in subprocess.run([f"{tmp}/textlayer", f"{tmp}/jobs.json"], check=True, capture_output=True, text=True).stdout.splitlines():
        if int(row.split()[-1]) < 100: print("small caption:", row.split("/")[-1])
    with ProcessPoolExecutor(4) as pool: list(pool.map(compose, jobs))
    print(len(jobs), "slides")
