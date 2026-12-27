"""Real Android captures in each language, for the Google Play page.

Build the debug app with play.patch applied, start an emulator per device (no window), then:
  python3 play.py SERIAL OUT phone|tab all|screen,screen LOCALE...
A full run uses the shared weather budget: about four spots and one map view per language.
"""
import base64, json, math, os, re, subprocess, sys, time
sys.path[:0] = [os.environ.get("KIT", os.path.dirname(os.path.abspath(__file__)))]
from locales import L

ADB = os.path.expanduser("~/Library/Android/sdk/platform-tools/adb")
PKG = "com.dautovri.bitecurve"
SERIAL, OUT, KIND, ONLY, *LOCALES = sys.argv[1:]
HEIGHT = {"phone": 823, "tab": 1280}[KIND]
SCREENS = {"phone": ["detail", "map", "fish", "planner", "factors", "journal", "guide", "tide", "offline"],
           "tab": ["detail", "pick", "map", "factors", "journal"]}[KIND]


def sh(*a, **k): return subprocess.run([ADB, "-s", SERIAL, "shell", *a], capture_output=True, text=True, **k).stdout
def demo(*a): sh("am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", *a)


def bar(online=True):
    """9:41, full battery, no notifications. Offline is real: flight mode, which leaves the bar without a network icon."""
    demo("exit"); sh("cmd", "connectivity", "airplane-mode", "disable" if online else "enable")
    if online:
        for _ in range(40):
            if "1 received" in sh("ping", "-c1", "-W1", "1.1.1.1"): break
            time.sleep(1)
        else: sys.exit(f"{SERIAL}: no network")
    else: time.sleep(2)
    demo("enter"); demo("clock", "-e", "hhmm", "0941"); demo("notifications", "-e", "visible", "false")
    demo("battery", "-e", "level", "100", "-e", "plugged", "false")
    # Demo mode keeps the last Wi-Fi icon it drew, so hide it by hand when the flight mode is on.
    demo("network", "-e", "wifi", *(["show", "-e", "level", "4", "-e", "fully", "true"] if online else ["hide"])); demo("network", "-e", "mobile", "hide")


def zoom(lat, span): return round(math.log2(HEIGHT * 360 * math.cos(math.radians(lat)) / (512 * span)), 2)


def start(*extras): sh("am", "start", "-S", "-n", f"{PKG}/.MainActivity", "--ez", "BCPro", "true", "--ez", "BCSkipWelcome", "true", *extras)


def texts():
    return re.findall(r'(?:text|content-desc)="([^"]+)"', sh("uiautomator dump /sdcard/u.xml >/dev/null; cat /sdcard/u.xml"))


def loaded(screen, t):
    """The forecast has arrived: weather in the spots, the hour bar on the map, a score per fish."""
    weather, repeats = any("Apple Weather" in x for x in t), max(map(t.count, t), default=0)
    return {"spots": sum("°" in x for x in t) >= 2, "offline": sum("°" in x for x in t) >= 2, "map": weather, "pick": weather and len(t) > 45,
            "fish": repeats >= 6, "planner": weather and len(t) > 25, "guide": len(t) > 15}.get(screen, len(t) > 20)


def shot(): return subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True).stdout


def ready(screen, key):
    """The screenshot once the content is there and nothing moves for three seconds."""
    end, last = time.time() + 100, None
    while time.time() < end:
        if not loaded(screen, texts()): time.sleep(1); last = None; continue
        now = shot()
        if now == last: return now
        last = now; time.sleep(3)
    print("NOT READY", key, screen, len(texts()), flush=True)
    return last or shot()


sh("settings", "put", "global", "sysui_demo_allowed", "1")
sh("cmd", "overlay", "enable", "com.android.internal.systemui.navbar.gestural")
for key in LOCALES:
    ui, region, view, fish, spots = L[key]
    tag = "-".join([region.split("_")[0]] + ([ui.split("-")[1]] if ui.startswith("zh") else []) + [region.split("_")[1]])
    seed = [dict(name=a, lat=b, lon=c, water=dict(f="warmFreshwater", c="coldFreshwater", s="inshoreSalt")[w], fish=s) for a, b, c, w, s in spots]
    sh("pm", "clear", PKG); sh("cmd", "locale", "set-app-locales", PKG, "--user", "0", "--locales", tag)
    bar()
    os.makedirs(f"{OUT}/{key}", exist_ok=True)
    # The first start saves the spots and loads their forecasts.
    start("--es", "BCShot", "spots", "--es", "BCSeedJSON", base64.b64encode(json.dumps(seed).encode()).decode()); time.sleep(4); ready("spots", key)
    for screen in SCREENS if ONLY == "all" else ONLY.split(","):
        if screen == "tide" and key != "en-US": continue
        if os.environ.get("RESUME") and os.path.exists(f"{OUT}/{key}/{screen}.png"): continue
        extra = ["--es", "BCShot", screen]
        if screen == "tide": extra += ["--ei", "BCShotSpot", "1"]
        if screen in ("map", "fish"):
            lat, lon, span = map(float, (view if screen == "map" else fish).split(","))
            extra += ["--es", "BCMap", f"'{lat},{lon},{zoom(lat, span)}'"]
        if screen == "pick":
            s = {"ru": spots[0], "ur-PK": spots[-1]}.get(key) or next((x for x in spots if x[3] == "s"), spots[0])
            extra += ["--es", "BCMap", f"'{s[1]},{s[2]},{zoom(s[1], 1.1)}'", "--es", "BCPick", f"'{s[1]},{s[2]}'"]
        if screen == "offline":
            bar(False); extra = ["--es", "BCShot", "spots"]
        start(*extra); time.sleep(3); png = ready(screen, key)
        if PKG not in sh("dumpsys activity activities | grep topResumedActivity"): print("NOT IN FRONT", key, screen, flush=True)
        open(f"{OUT}/{key}/{screen}.png", "wb").write(png)
    print(key, flush=True)
