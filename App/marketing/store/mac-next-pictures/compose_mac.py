"""Mac App Store pictures, 2880x1800 (store-screenshots method, layout of Tower Watch 3.0.0): an unedited capture of the
real window, caption at the top, brand colour. No prices, no "free"/"Pro" wording, no paywall.

Usage: python3 compose_mac.py RAW_DIR OUT_DIR r,g,b r,g,b WINDOW_WIDTH < captions.json   ([[capture, eyebrow, headline], ...])
"""
import json, os, sys
from PIL import Image, ImageDraw, ImageFilter, ImageFont
RAW, OUT, WIDTH = sys.argv[1], sys.argv[2], int(sys.argv[5])
COLOR, GLOW = (tuple(map(int, a.split(","))) for a in sys.argv[3:5])
W, H = 2880, 1800

def fit(d, text, weight, size):
    while True:
        f = ImageFont.truetype(f"/Library/Fonts/SF-Pro-Display-{weight}.otf", size)
        if d.textlength(text, font=f) <= W - 240: return f
        size -= 4

os.makedirs(OUT, exist_ok=True)
for i, (name, eyebrow, head) in enumerate(json.load(sys.stdin), 1):
    img = Image.new("RGB", (W, H), COLOR)
    m = Image.new("L", (W, H), 0)
    ImageDraw.Draw(m).ellipse((-300, -900, W + 300, 900), fill=255)
    img.paste(Image.new("RGB", (W, H), GLOW), (0, 0), m.filter(ImageFilter.GaussianBlur(300)).point(lambda v: int(v * 0.8)))
    d = ImageDraw.Draw(img)
    for text, weight, size, y, a in ((eyebrow, "Semibold", 62, 84, 0.82), (head.replace("\n", " "), "Heavy", 146, 172, 1)):
        f = fit(d, text, weight, size)
        d.text(((W - d.textlength(text, font=f)) / 2, y + (size - f.size) / 2), text, font=f,
               fill=tuple(round(c + (255 - c) * a) for c in GLOW))
    shot = Image.open(f"{RAW}/{name}.png").convert("RGBA")
    h = round(shot.height * WIDTH / shot.width)
    shot = shot.resize((WIDTH, h), Image.LANCZOS)
    x, y = (W - WIDTH) // 2, 380
    sh = Image.new("RGBA", (W, H + 400), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle((x, y + 24, x + WIDTH, y + 24 + h), radius=44, fill=(0, 8, 20, 110))
    sh = sh.filter(ImageFilter.GaussianBlur(50)).crop((0, 0, W, H))
    img.paste(sh, (0, 0), sh)
    img.paste(shot, (x, y), shot)
    img.save(f"{OUT}/{i:02d}.png")
