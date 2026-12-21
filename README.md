# kinako-player

きなこプレイヤー — a local music player for Android and Windows.
Starry design, plain wording. Plays local files only; no account, no tracking.

- `android/` — Android app source (native Java)
- `pc/` — Windows app source (Electron)
- Auto-update payloads and manifests live under `android/` and `pc/`
  (see each app's `latest.json`). Payloads are base64 text because they are
  published through a text-only channel; apps verify sha256 before applying.

(Setup in progress — full update runbook to follow.)
