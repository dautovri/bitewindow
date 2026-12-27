"""Google Play feature graphic (1024x500), the same in every language: icon, name and a bite curve.

Usage: python3 feature_graphic.py ROBOTO_TTF OUT
"""
import math, os, sys
from PIL import Image, ImageDraw, ImageFont
HERE = os.path.dirname(os.path.abspath(__file__))
roboto, out = sys.argv[1:]
W, H, K = 1024, 500, 4
TOP, BOTTOM = (22, 142, 156), (0, 92, 104)
img = Image.new("RGB", (W * K, H * K))
d = ImageDraw.Draw(img)
for y in range(H * K):
    t = y / (H * K)
    d.line((0, y, W * K, y), fill=tuple(round(a + (b - a) * t) for a, b in zip(TOP, BOTTOM)))


def curve(x):  # a dawn and a dusk peak, as in the app
    return 440 - 70 * math.exp(-((x - 250) / 70) ** 2) - 105 * math.exp(-((x - 800) / 80) ** 2) - 10 * math.sin(x / 95)


line = [(x * K, curve(x) * K) for x in range(-4, W + 5)]
for color, alpha, area in (((255, 255, 255), 26, line), ((126, 226, 150), 120, [p for p in line if 715 * K <= p[0] <= 885 * K])):
    layer = Image.new("L", img.size, 0)
    ImageDraw.Draw(layer).polygon([(area[0][0], H * K), *area, (area[-1][0], H * K)], fill=alpha)
    img.paste(color, (0, 0), layer)
d.line(line, fill=(255, 255, 255), width=5 * K, joint="curve")
size = 210 * K
icon = Image.open(f"{HERE}/../../../android/store/icon-512.png").convert("RGB").resize((size, size), Image.LANCZOS)
mask = Image.new("L", (size, size), 0)
ImageDraw.Draw(mask).rounded_rectangle((0, 0, size - 1, size - 1), radius=46 * K, fill=255)
img.paste(icon, (140 * K, 95 * K), mask)
f = ImageFont.truetype(roboto, 112 * K)
f.set_variation_by_axes([800, 100, 0])
d.text((390 * K, 200 * K), "BiteCurve", font=f, fill="white", anchor="lm")
img.resize((W, H), Image.LANCZOS).save(out)
