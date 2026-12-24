# BiteCurve

Fishing forecast for iPhone, iPad, Android and the web. It was called BiteWindow; targets, folders and the GitHub repo keep that name. `README.md` describes the engine, data and free/Pro split.

## Build and test

`App/BiteWindow.xcodeproj` is not in git: run `xcodegen generate` in `App/` first. Scheme `BiteWindow` runs the unit and UI tests.

```sh
xcrun --toolchain default swift test
(cd backend && npm test)
(cd web && node --test test/*.test.ts)
```

Debug launch arguments take a value: `-BCSkipWelcome YES -BCSeedSpots YES -BCPro YES`. Failure drill: `-BCAPIBase http://127.0.0.1:9 -BCNoDeviceWeather YES`.

## Rules

- The forecast rules exist three times: Swift (`Sources/`), Kotlin (`android/`) and TypeScript (`web/`). Change all three together and regenerate both `golden.json` files with `tools/parity` and `android/parity`; never edit them by hand.
- iOS and Android ship the same version number and features.
- It must work with no signal: saved spots show their last forecast offline.
- SwiftData changes beyond optional or defaulted fields need a new schema version and a migration stage. Never delete a store that cannot be opened.
- The Australian listing makes no claims about solunar times, tides or Australian species.
- Never switch on catch sharing in a Release build while testing: it writes test catches to the live backend.
- Android test bundles that open Pro for testers never go to production.

## Before pushing to main

1. Run the tests above that cover what changed.
2. Run `/code-review` on the diff and fix what it confirms.
3. Merge the latest `origin/main`, then push. No pull requests, no force-push. Commit only your own files: other sessions often have work open in this checkout.

Testing, versions, uploads and store listings follow the `apple-app-shipping` skill. Load it first.
