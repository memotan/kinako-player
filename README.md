# kinako-player

きなこプレイヤー — a local music player for Android and Windows.
Starry design, plain wording. Plays local files only; no account, no tracking.
The only network access is the update check described below.

## Layout

- `android/src/` — Android app source (native Java, manual aapt2 build)
- `android/latest.json` — Android update manifest
- `android/kinako-player-vX.Y.Z.apk.b64` — base64-encoded signed APK
- `pc/src/` — Windows app source (Electron; `main.js` is a stable loader,
  `app/` is the updatable code; icons are stored as `.b64` text)
- `pc/latest.json` — PC update manifest
- `pc/payload/<version>/app/**.b64` — base64-encoded app code files

Payloads are base64 text because they are published through a text-only
channel. Both apps verify sha256 from the manifest before applying anything.

## How auto-update works

### Windows (きなこプレイヤーPC)

Installed once via the NSIS setup exe (per-user, no admin). On startup the
loader (main process only) fetches
`https://raw.githubusercontent.com/memotan/kinako-player/main/pc/latest.json`.
If a newer version exists, it downloads the `.b64` payload files, verifies
sha256, expands them into `userData/code/<version>/`, and asks
「新しいバージョン vX があります。再起動して更新しますか？」.
The new code is trial-booted once; if it fails to start, the loader rolls
back to the previous version automatically and does not retry the broken one.
The Electron runtime itself is never re-downloaded — payloads are ~100KB.

### Android (きなこプレイヤー)

On launch the app fetches
`https://raw.githubusercontent.com/memotan/kinako-player/main/android/latest.json`.
If `versionCode` is newer, it shows 「新しいバージョンがあります」 with
[更新する] / [あとで]. Updating downloads the base64 APK, verifies sha256,
and hands it to the system package installer (the final confirmation tap is
Android's own). First time, Android asks to allow installs from this app.

## Publishing a new version (runbook)

Always push payload files first and the `latest.json` manifest **last**, so
apps never see a version whose payload is missing.

### PC

1. Edit code in `pc/src/app/**` (loader `pc/src/main.js` is not updatable;
   changing it requires a new setup exe). Bump the version label.
2. Generate payload + manifest:
   `node pc/src/tools/make-payload.js <version> <repo-dir> [notes] [app-dir]`
   This writes `pc/payload/<version>/app/**.b64` and `pc/latest.json`.
3. Copy updated source into `pc/src/`. Grep for personal data before pushing.
4. Push source + payload, then push `pc/latest.json` in a separate commit.

### Android

1. Edit `android/src/`, bump `versionCode`/`versionName` in
   `AndroidManifest.xml`, build the signed APK (same signing key as before —
   the keystore is intentionally not in this repo).
2. `base64 -w 76 kinako-player-vX.Y.Z.apk > android/kinako-player-vX.Y.Z.apk.b64`
3. Update `android/latest.json` (versionCode, versionName, apk_b64,
   sha256 of the decoded APK, notes).
4. Push source + `.apk.b64`, then push `android/latest.json` last.
