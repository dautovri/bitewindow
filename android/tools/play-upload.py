#!/usr/bin/env python3
"""BiteCurve on Google Play: thin wrapper around the shared ~/.claude/skills/play-publish/play_publish.py.

    python3 tools/play-upload.py --tracks alpha,internal --notes "..."
    python3 tools/play-upload.py --tracks production --version-code N --notes "..."
    python3 tools/play-upload.py --listing-icon store/icon-512.png
"""
import os, sys
script = os.path.expanduser("~/.claude/skills/play-publish/play_publish.py")
os.execvp(sys.executable, [sys.executable, script, "--package", "com.dautovri.bitecurve", *sys.argv[1:]])
