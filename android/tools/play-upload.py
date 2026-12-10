#!/usr/bin/env python3
"""Publishes BiteCurve to Google Play through the Play Developer API (no browser).

    # upload a new bundle to one or more tracks
    python3 tools/play-upload.py --tracks alpha,internal --notes "..."
    # promote an already uploaded version code (no bundle upload)
    python3 tools/play-upload.py --tracks production --version-code 4 --notes "..."
    # replace the store listing icon (en-US and every other listing language)
    python3 tools/play-upload.py --listing-icon store/icon-512.png

Tracks: internal, alpha (closed test), beta (open test), production.
--status completed (default) rolls out; draft leaves it for Play Console.
--rollout 0.2 makes a staged production rollout (status inProgress).
Auth: the service account key in ~/.config/google-play/play-publisher.json (or
$PLAY_SERVICE_ACCOUNT_JSON); it never lives in the repo. The account needs, in Play Console →
Users and permissions: release to testing tracks, release to production, manage store presence.
"""
import argparse
import os
import sys

import google.auth.transport.requests
import requests
from google.oauth2 import service_account

PACKAGE = "com.dautovri.bitecurve"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PACKAGE}"


def main() -> int:
    p = argparse.ArgumentParser()
    p.add_argument("--tracks", default="", help="comma separated, e.g. alpha,internal or production")
    p.add_argument("--aab", default="app/build/outputs/bundle/release/app-release.aab")
    p.add_argument("--version-code", help="promote this uploaded version code instead of uploading --aab")
    p.add_argument("--notes", default="", help="en-US release notes (max 500 chars)")
    p.add_argument("--status", default="completed", choices=["completed", "draft"])
    p.add_argument("--rollout", type=float, help="staged rollout fraction for production, e.g. 0.2")
    p.add_argument("--listing-icon", help="512x512 PNG to set as the store listing icon")
    a = p.parse_args()
    tracks = [t for t in a.tracks.split(",") if t]
    if not tracks and not a.listing_icon:
        p.error("nothing to do: give --tracks and/or --listing-icon")
    if len(a.notes) > 500:
        p.error("release notes exceed 500 characters")

    key = os.environ.get("PLAY_SERVICE_ACCOUNT_JSON", os.path.expanduser("~/.config/google-play/play-publisher.json"))
    creds = service_account.Credentials.from_service_account_file(
        key, scopes=["https://www.googleapis.com/auth/androidpublisher"])
    creds.refresh(google.auth.transport.requests.Request())
    s = requests.Session()
    s.headers["Authorization"] = f"Bearer {creds.token}"

    def check(r: requests.Response) -> dict:
        if not r.ok:
            hint = ""
            if r.status_code == 403:
                hint = "\n→ the service account lacks a Play Console permission for this step (see docstring)."
            elif "Precondition" in r.text:
                hint = "\n→ Play refused the track: production access usually needs the 14-day closed test first."
            sys.exit(f"{r.request.method} {r.url.split('?')[0]} -> {r.status_code}: {r.text[:600]}{hint}")
        return r.json() if r.text else {}

    edit = check(s.post(f"{API}/edits"))["id"]
    try:
        code = a.version_code
        if tracks and not code:
            with open(a.aab, "rb") as f:
                code = str(check(s.post(f"{UPLOAD}/edits/{edit}/bundles?uploadType=media", data=f,
                                        headers={"Content-Type": "application/octet-stream"}, timeout=900))["versionCode"])
            print(f"uploaded versionCode {code}")
        for t in tracks:
            rel = {"versionCodes": [str(code)], "status": a.status}
            if a.notes:
                rel["releaseNotes"] = [{"language": "en-US", "text": a.notes}]
            if t == "production" and a.rollout and a.status == "completed":
                rel.update(status="inProgress", userFraction=a.rollout)
            check(s.put(f"{API}/edits/{edit}/tracks/{t}", json={"track": t, "releases": [rel]}))
            print(f"track {t}: versionCode {code} ({rel['status']})")
        if a.listing_icon:
            langs = [l["language"] for l in check(s.get(f"{API}/edits/{edit}/listings")).get("listings", [])]
            for lang in langs:
                check(s.delete(f"{API}/edits/{edit}/listings/{lang}/icon"))
                with open(a.listing_icon, "rb") as f:
                    check(s.post(f"{UPLOAD}/edits/{edit}/listings/{lang}/icon?uploadType=media", data=f,
                                 headers={"Content-Type": "image/png"}))
            print(f"listing icon set for {', '.join(langs)}")
        check(s.post(f"{API}/edits/{edit}:commit"))
        edit = None
        print("committed")
    finally:
        if edit:
            s.delete(f"{API}/edits/{edit}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
