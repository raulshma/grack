# App self-update and "what's new"

Glassrack checks GitHub Releases for a newer Android build and can show the release notes
from the version you upgraded from. The implementation is [Kairn](https://github.com/raulshma/Kairn)
`0.2.0`, consumed as an Android-only dependency.

## Scope

- **Android only.** Kairn's HTTP, download and installer adapters have no Kotlin/Native
  target, so `commonMain` never references Kairn types. Shared code reaches the feature through
  `AppUpdatesBridge` in `core:model`; iOS reports `appUpdatesSupported = false`, hides the
  Settings entry, and is otherwise unchanged.
- **Release source:** Kairn's `GitHubReleaseSource` over `raulshma/grack`, with
  `ReleaseChannel.ALL` for both the source fetch and the update policy. GRack marks every `0.x`
  release as a prerelease with a plain tag; `ALL` is Kairn 0.2.0's generic way to include such
  releases. Hosts with other naming schemes can use `ChannelSelector` or `ChannelFilter` instead.
- **Trigger:** one `STARTUP` check with Kairn's 12 h non-manual cadence, plus a manual check
  from Settings. Automatic checks use conditional requests (ETag/304); no GitHub token.
- **Consent:** Kairn never auto-downloads or auto-installs. The user explicitly downloads,
  then installs, from the update overlay.
- **What's new:** Kairn's markdown parser over the GitHub release body, `PATCH` significance
  threshold, prereleases included, first install silent. The dialog appears automatically on
  the first launch after an upgrade and is also available from Settings.

## Operational requirements

- **Signing.** Kairn audits the candidate APK's signing certificate against the installed app,
  and Android rejects an APK signed by a different key. Self-updates across releases only work
  when the release keystore secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
  `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) are configured. When they are absent, CI falls
  back to an ephemeral keystore and an installed APK cannot update in place.
- **Distribution.** The update path assumes a sideloaded APK. `kairn-android` contributes
  `REQUEST_INSTALL_PACKAGES` and a non-exported install-status receiver through manifest
  merging — do not duplicate either. Kairn 0.2.0 always opens Android Settings to request
  unknown-sources permission; it has no grant-only transition. A Play/AAB install cannot
  self-update.

## Verification

- Android host tests cover the bridge registration and action dispatch.
- Full verification gate: `./scripts/gate.sh`; `0.2.0` resolves from JitPack.

### Verified on device — 2026-11-29

POCO F1 (LineageOS, Android 15, wireless adb), debug build installed over the existing app:

- Settings renders "App & Updates" with `GRack v0.0.3 (1)`; Check, View and Open rows are present.
- A startup check fetched all four GitHub releases (including `v0.0.4`) and cached ETag + JSON.
  The overlay showed "Update available", "Version 0.0.4", "Pre-release", the APK asset and its
  size, with Download / Snooze / Skip actions.
- Download ran and Kairn's audit rejected the release APK with "The update was signed by a
  different certificate" — the signing limitation above confirmed on real hardware. The
  failed artifact was not retained. Install was deliberately not attempted.
- With the stored seen-version set to 0.0.2, restart showed the What's New dialog with
  "Updates from 0.0.2 to 0.0.3", categorized highlights and sanitized release text. Rendering
  advanced the marker to 0.0.3, confirming acknowledge-on-presentation behavior.
- No app crashes or Kairn errors in logcat. Instability warnings from SSH polling against an
  offline node (192.168.1.201:2222) are unrelated.
