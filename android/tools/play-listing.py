#!/usr/bin/env python3
"""Google Play listing in every language: texts, screenshots, feature graphic and release notes.

    python3 tools/play-listing.py                      # only checks the files and lists them, no network
    python3 tools/play-listing.py --check [--texts]    # Google validates the change, then it is discarded
    python3 tools/play-listing.py --go [--texts]       # puts the listing live
    ... --tracks alpha,internal --version-code 9       # also gives that uploaded build its release notes
    ... --cover                                        # only the feature graphic, texts and screenshots stay
    ... de-DE fr-FR                                    # only these languages

Texts: store/listing/<Play language>.json (title, short, full, notes). Screenshots: rendered by
App/marketing/store/compose_160.py into out-play-160 (phone) and out-playtab-160 (7 and 10 inch tablet).
A new edit drops any open one of the account: one run at a time. Key: see play-publish.
"""
import argparse, glob, json, os, sys, time

PACKAGE = "com.dautovri.bitecurve"
ANDROID = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SHOTS = f"{ANDROID}/../App/marketing/store"
LIMITS = {"title": 30, "short": 80, "full": 4000, "notes": 500}
KINDS = {"phoneScreenshots": "out-play-160", "sevenInchScreenshots": "out-playtab-160", "tenInchScreenshots": "out-playtab-160"}


def load(only):
    from PIL import Image
    listing, problems = {}, []
    for path in sorted(glob.glob(f"{ANDROID}/store/listing/*.json")):
        lang = os.path.basename(path)[:-5]
        if only and lang not in only: continue
        text = json.load(open(path))
        problems += [f"{lang}: {k} has {len(text[k])} of {n} characters" for k, n in LIMITS.items() if not 0 < len(text[k]) <= n]
        images = {k: sorted(glob.glob(f"{SHOTS}/{d}/{lang}/*.png")) for k, d in KINDS.items()}
        for kind, files in images.items():
            if not 2 <= len(files) <= 8: problems.append(f"{lang}: {len(files)} {kind}, Play takes 2 to 8")
            for f in files:
                with Image.open(f) as i:
                    if i.mode != "RGB" or max(i.size) > 2 * min(i.size) or not 1080 <= min(i.size) <= max(i.size) <= 3840:
                        problems.append(f"{lang}: {os.path.basename(f)} is {i.mode} {i.size}")
                if os.path.getsize(f) > 8 * 1024 * 1024: problems.append(f"{lang}: {os.path.basename(f)} is over 8 MB")
        listing[lang] = text, images
    missing = set(only) - set(listing)
    return listing, problems + [f"no texts for {m}" for m in sorted(missing)]


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("languages", nargs="*")
    p.add_argument("--texts", action="store_true", help="leave the images as they are")
    p.add_argument("--cover", action="store_true", help="send only the feature graphic")
    p.add_argument("--tracks", default="")
    p.add_argument("--version-code")
    mode = p.add_mutually_exclusive_group()
    mode.add_argument("--check", action="store_true")
    mode.add_argument("--go", action="store_true")
    a = p.parse_args()
    if bool(a.tracks) != bool(a.version_code): p.error("--tracks and --version-code go together")
    if a.cover and (a.texts or a.tracks): p.error("--cover goes alone")
    listing, problems = load(a.languages)
    if a.texts or a.cover: problems = [x for x in problems if "characters" in x or "no texts" in x]
    for lang, (text, images) in listing.items():
        print(f"{lang:7} {text['title']:32} " + " ".join(f"{k} {len(text[k])}" for k in LIMITS) + "  " + ("" if a.texts else " + ".join(str(len(f)) for f in images.values()) + " images"))
    print(f"{len(listing)} languages, {len(problems)} problems", *problems, sep="\n")
    if problems or not listing: return 1
    if not (a.check or a.go):
        print("dry run: nothing was sent")
        return 0

    import google.auth.exceptions, google.auth.transport.requests, requests
    from google.oauth2 import service_account
    key = os.environ.get("PLAY_SERVICE_ACCOUNT_JSON", os.path.expanduser("~/.config/google-play/play-publisher.json"))
    credentials = service_account.Credentials.from_service_account_file(key, scopes=["https://www.googleapis.com/auth/androidpublisher"])
    s = google.auth.transport.requests.AuthorizedSession(credentials)  # renews its token on a long run
    api = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}/edits"
    upload = api.replace(".com/", ".com/upload/", 1)

    def call(method, url, **kw):
        r = s.request(method, url, timeout=300, **kw)
        if r.status_code == 429 or r.status_code >= 500: raise requests.ConnectionError(f"{method} {url} -> {r.status_code}: {r.text[:300]}")
        if not r.ok: raise SystemExit(f"{method} {url} -> {r.status_code}: {r.text[:600]}")
        return r.json() if r.text else {}

    def again(step):
        """All languages take most of an hour, so one bad answer must not lose them."""
        for wait in (5, 20, 60, None):
            try: return step()
            except (requests.RequestException, google.auth.exceptions.TransportError) as e:
                if wait is None: raise SystemExit(f"gave up: {e}")
                print("again in", wait, "s:", str(e)[:200], flush=True); time.sleep(wait)

    def send(place, files):
        # From the start on every try: an upload whose answer got lost would be there twice.
        call("DELETE", api + place)
        for f in files:
            with open(f, "rb") as data:
                call("POST", f"{upload}{place}?uploadType=media", data=data.read(), headers={"Content-Type": "image/png"})

    edit = call("POST", api)["id"]
    try:
        for lang, (text, images) in listing.items():
            here = f"/{edit}/listings/{lang}"
            if not a.cover: again(lambda: call("PUT", api + here, json={"language": lang, "title": text["title"], "shortDescription": text["short"], "fullDescription": text["full"]}))
            if not a.texts:
                for kind, files in {**({} if a.cover else images), "featureGraphic": [f"{ANDROID}/store/feature-graphic-1024x500.png"]}.items():
                    again(lambda: send(f"{here}/{kind}", files))
            print("sent", lang, flush=True)
        for track in filter(None, a.tracks.split(",")):
            # Keeps the release as it is and only sets its notes.
            now = again(lambda: call("GET", f"{api}/{edit}/tracks/{track}"))
            release = next((r for r in now.get("releases", []) if a.version_code in r.get("versionCodes", [])), None)
            if not release: raise SystemExit(f"{track} has no build {a.version_code}: upload it first with play-upload.py")
            notes = {n["language"]: n["text"] for n in release.get("releaseNotes", [])} | {k: t["notes"] for k, (t, _) in listing.items()}
            release["releaseNotes"] = [{"language": k, "text": t} for k, t in notes.items()]
            again(lambda: call("PUT", f"{api}/{edit}/tracks/{track}", json=now))
        if a.check:
            again(lambda: call("POST", f"{api}/{edit}:validate"))
            print("valid; discarded, nothing went live")
        else:
            call("POST", f"{api}/{edit}:commit", params={"changesInReviewBehavior": "ERROR_IF_IN_REVIEW"})
            edit = None
            print("committed")
    finally:
        if edit: s.delete(f"{api}/{edit}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
