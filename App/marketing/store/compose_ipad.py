"""BiteCurve iPad 13-inch screenshots (2064x2752), English, with shotkit.py.

Same look as the iPhone set: teal canvas, white headline at the top, the real
iPad capture (full display, never a phone column) in a frame running off the
bottom edge. Captures in raw-ipad/ come from an iPad Pro 13-inch simulator,
iOS 27.2, Debug build with the sample spots. No prices, no "free"/"Pro".

Usage: python3 compose_ipad.py raw-ipad out-ipad
"""
import os, sys
from PIL import Image
import shotkit
from shotkit import Slide

shotkit.W, shotkit.H = 2064, 2752
shotkit.SCREEN_W, shotkit.BEZEL = 1760, 44
shotkit.PHONE_W = shotkit.SCREEN_W + 2 * shotkit.BEZEL
shotkit.MARGIN = 140

RAW, OUT = sys.argv[1], sys.argv[2]
TEAL, GLOW = (0, 137, 150), (48, 190, 201)
SLIDES = [
    ("detail", "Fishing forecast for your spots", "Know today's best\nhours to fish"),
    ("map", "Lakes, rivers and coast", "Every spot you\nfish on one map"),
    ("journal", "Fish, length, bait and photo", "A catch log that\nlearns your water"),
    ("hourly", "Wind, pressure, light, moon", "See what helps\nand what hurts"),
    ("tide", "Tide times and sea temperature", "Made for the\ncoast too"),
]
os.makedirs(OUT, exist_ok=True)
for i, (name, eyebrow, headline) in enumerate(SLIDES, 1):
    s = Slide(color=TEAL, glow=GLOW, ink=(255, 255, 255))
    s.text(eyebrow, headline)
    s.phone(Image.open(f"{RAW}/{name}.png"), top=700)
    s.save(f"{OUT}/{i:02d}.png")
print(len(SLIDES), "slides")
