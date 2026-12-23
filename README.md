# MonoBrowser Mobile

A minimalist, strictly monochrome browser for Android — the native mobile sibling of [MonoBrowser](../monobrowser) (desktop).

- **Stack:** Kotlin, Jetpack Compose, Android System WebView (`androidx.webkit`), and a native Rust ad blocker (`adblock-rust` over JNI)
- **Design:** monochrome rectangular UI by default, light and dark, English and Polish, zero telemetry
- **Compatibility:** Android 8.0+ (`minSdk 26`, `targetSdk 36`), package `com.voluene.monobrowser`
- **Current release:** **0.4.2** ([latest release](https://github.com/4tmwz7/monobrowser-mobile/releases/latest) · [release notes](.github/release-notes/v0.4.2.md))

## Install and Updates

1. Download `MonoBrowser-<version>.apk` from [GitHub Releases](https://github.com/4tmwz7/monobrowser-mobile/releases/latest) (optionally verify it with `MonoBrowser-<version>.apk.sha256` via `sha256sum -c`).
2. Open the APK and allow installing from that app when Android prompts. Because the app is distributed outside Google Play, Play Protect may ask to scan it.

Release builds check GitHub Releases for updates on startup and every 6 hours (can be toggled in **Settings → About and updates**). Nothing downloads until you tap **Update**; the APK's SHA-256, package name, and signing certificate are verified before installation. Debug builds use a separate package (`com.voluene.monobrowser.dev`) and never check for updates.

## Features

### Browsing and Navigation
- **One-hand address bar:** bottom, top, or automatic (top on wide landscape windows, bottom on phones), auto-hiding while scrolling or pinned. Tap the lock icon for site info (certificate, per-site ad blocker, desktop site, zoom, permissions, page cost).
- **Start page:** clock, search bar, pinned and most-visited tiles, reading list, and recently closed tabs. Wide landscape windows add quick settings and local browsing/blocking statistics.
- **Tabs and workspaces:** named workspaces, tab grid with greyscale previews, pinned tabs, drag-to-reorder, swipe-to-close with Undo, per-tab mute and "Never sleep", and automatic tab sleeping (up to 5 live WebViews depending on device memory).
- **Glance previews:** long-press a link to preview it in a bottom sheet and optionally promote it into a full tab without reloading (or switch to a classic link menu).
- **Page tools:** find in page, desktop site with desktop client hints, per-site page/text/pinch zoom (50–200%), page translation, print / save as PDF, pull-to-refresh (thin monochrome bar), image long-press/right-click actions, and an icon of a page on the home screen.
- **Bookmarks, history, downloads, notes:** foldered bookmarks (HTML/JSON import & export compatible with desktop), searchable history, downloads that can be paused and resumed (Android 10+; the system DownloadManager before that) with `blob:`/`data:` support, a built-in PDF viewer (pages drawn in an isolated process), and Android 16 Live Update / Samsung Now Bar progress notifications, and plain `.md` Markdown notes with live preview, `#tags`, and full-text search.
- **System integration:** home-screen search widget, launcher shortcuts, Quick Settings private-tab tile, text-selection "Search in MonoBrowser", and Share sheet target.

### Privacy and Ad Blocking
- **Native Rust ad blocker:** `adblock-rust` over JNI with built-in and cookie-banner lists, scriptlets (`##+js(...)`), resource redirects (`$redirect`), per-site exceptions, custom filter lists (up to 20 HTTPS URLs), and personal rules. Filter updates use `ETag` / `304 Not Modified` to skip unnecessary rebuilds.
- **Private tabs:** isolated WebView `Profile` (where supported), optional biometric / screen-lock protection, Recents/screenshot blocking (`FLAG_SECURE`), and automatic cleanup on exit.
- **Per-site identities:** optional WebView profile isolation per registrable domain with built-in and custom SSO link groups, LRU/age pruning, and per-site data clearing.
- **Fingerprint randomization:** optional deterministic per-site/per-session noise on small canvas, WebGL, and Web Audio readbacks plus coarsened hardware/screen values, with per-site exceptions.
- **Passwords and passkeys:** no vault of its own. Logins are filled by the Android autofill service you choose; passkeys (WebAuthn) go through the system's password manager, which has to trust the browser (Settings → Privacy and security).
- **Link & transport hardening:** tracking-parameter stripping (`utm_*`, `fbclid`, `gclid`, ...), optional HTTPS-Only mode, certificate error interstitials, per-site camera/microphone/location permissions, clear-data-on-exit, a per-site switch for third-party cookies, the Global Privacy Control signal, and `.user.js` userscripts (stored values, cross-site requests limited by `@connect`, styles).

### Reading and Highlights
- **Reader view & offline list:** clean article extraction with serif/sans and font-size controls, plus offline "Read later" storage.
- **Read aloud:** TTS in the page's language on any page or article, exposed as a system media session (lock screen, Samsung Now Bar, paired watch).
- **Highlights → notes:** select text to highlight it via the CSS Custom Highlight API (no DOM modification); highlights persist across visits and sync into a per-site `#highlights` Markdown note.

### Media
- **Media sessions & background playback:** audio and video pages publish rich metadata and playback controls to notifications, the lock screen, Samsung Now Bar, and watches. Background playback keeps page visibility active only while media is actually playing so idle background tabs can sleep.
- **Picture-in-Picture & floating window:** system PiP (video-only or whole-page) and an in-app draggable floating video window; full-screen HDR video on supported displays.

### Page Cost and Background Throttling
- **Page cost (`monobrowser://cost`):** per-tab and 30-day per-site estimates of battery, data, and CPU use (plus Android's app-wide counters), shown on the Page cost screen and in Site info.
- **Background throttling:** slows script timers on hidden tabs that stay busy or wake excessively, while exempting visible, audible/media, pinned, and "Never sleep" tabs.

### On-Device AI
- **Page summaries:** powered by Gemini Nano via Android AICore / ML Kit GenAI. Everything runs locally on supported phones (e.g. Pixel 9+, Galaxy S25+); unsupported devices hide the entry and ML Kit is only initialized lazily when AI is used.

### Devices (LAN Handoff and Live Sharing)
- **Opt-in local networking:** off by default; connects over LAN only (no accounts or relay servers) using Noise (`XX` / `XXpsk3`) with X25519 keys protected by Android Keystore.
- **Pairing & actions:** pair via QR code (CameraX + ZXing, no Play Services) or text code over mDNS, send tabs (with scroll/media/optional form state), continue open tabs from another MonoBrowser, or live-share a workspace. Protocol spec: [docs/handoff-protocol.md](docs/handoff-protocol.md).

### Appearance, Tablets, Foldables and DeX
- **Themes & shape:** monochrome default + 14 flat colour presets + live custom theme editor with contrast warnings, optional concentric rounded corners, independent per-site page theme & algorithmic darkening (Android 13+), and predictive back (Android 14+).
- **Adaptive layouts:** responsive from 320 dp phones to tablets, foldables, and Samsung DeX — two-pane settings, split view (`Ctrl+\`), top/side tab bar on wide screens, desktop keyboard shortcuts, mouse context menus / middle-click / `Ctrl`+wheel zoom, drag-and-drop, and display-density scaling on external monitors.

## Address Bar Commands and Internal Pages

Tap the address bar for URL entry, search suggestions, bookmarks, and history. Type **`/`** to search commands in English or Polish by prefix (e.g. `/newtab`, `/settings`, `/cost`, `/notes`, `/reader`, `/split`, `/nowakarta`, `/ustawienia`).

Type **`monobrowser://<page>`** to open built-in screens directly:

| Address | Screen |
| --- | --- |
| `monobrowser://settings` | Settings |
| `monobrowser://history` | History |
| `monobrowser://bookmarks` | Bookmarks |
| `monobrowser://downloads` | Downloads |
| `monobrowser://notes` | Notes |
| `monobrowser://reading-list` | Reading list |
| `monobrowser://cost` | Page cost |
| `monobrowser://new-tab` | New tab (start page) |

## Gestures

| Where | Gesture | Action |
| --- | --- | --- |
| Address bar | Swipe right / left / towards the page | Tab sidebar / tab used before / new tab (the start page rises with the finger). Settings → Address bar gestures: the Classic set (neighbouring tab, tab grid) or any action per swipe |
| Address bar | Long-press | Copy, paste & go, pin, edit, translate, share |
| Back / Forward / Tab counter | Long-press | Tab history / new tab |
| Link / Image | Long-press | Glance preview (or link menu) / image actions |
| Tab card | Swipe / long-press / drag | Close (with Undo) / tab menu / reorder |
| Floating video | Drag / tap / double-tap | Move to corner / controls / return to tab |

## Sync and Backup

- **Cloud-file sync:** pick a single `monobrowser-sync.json` file via Android's file picker (Drive, Nextcloud, Syncthing, etc.) — no account or server required. Syncs bookmarks, pinned sites, offline reading list, and notes using a three-way merge with 90-day deletion tombstones.
- **Full backup:** export or restore (merge/replace) settings, custom theme, workspaces, tabs, bookmarks, notes, highlights, adblock lists/rules/exceptions, site themes/zoom, userscripts, and optionally history as one JSON file. Private tabs and local AI form details are never included.

## Build and Test

Requirements:
- JDK 17 and JDK 21
- Android SDK platform 36, build-tools 36.0.0, NDK `27.1.12297006`
- Rust toolchain with `cargo-ndk` and targets `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`, `i686-linux-android`

```sh
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
cargo test --manifest-path native/adblock/Cargo.toml
./gradlew testDebugUnitTest assembleDebug
```

- Pass `-Padblock.skipNative=true` to build without Rust (disables the ad blocker), or `-Padblock.abis=arm64-v8a` to build a single ABI.
- Run opt-in Robolectric UI tests (saves screenshots to `build/screenshots/`):
  ```sh
  ./gradlew testDebugUnitTest -Pui.tests=true -Padblock.skipNative=true
  ```

## Releasing

The version is defined in `gradle.properties` (`monobrowser.version=X.Y.Z`, `versionCode = major*10000 + minor*100 + patch`) with notes in `.github/release-notes/vX.Y.Z.md`.

```sh
./gradlew testDebugUnitTest assembleRelease   # -> app/build/outputs/apk/release/MonoBrowser-<version>.apk
```

Release APKs are signed when `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) or `MONO_KEYSTORE_*` environment variables are provided. Pushing tag `vX.Y.Z` (or running **Actions → Release**) triggers [`.github/workflows/release.yml`](.github/workflows/release.yml) to test, build, sign, verify, and publish the APK + `.sha256`.

## Project Layout

```text
app/src/main/kotlin/com/voluene/monobrowser/
  MainActivity.kt, MonoApp.kt    app entry, PiP, lifecycle, background services
  browser/                       TabManager and feature controllers, WebView clients/pool
  adblock/                       filter lists, Rust JNI wrapper, cosmetics, exceptions
  ai/                            on-device page summarization, ML Kit GenAI backend
  cost/                          page cost model, per-site store, throttling policy, probe script
  data/                          bookmarks, SQLite history (WAL), sessions, workspaces
  download/                      DownloadManager integration, blob/data downloads, Live Updates
  handoff/                       LAN pairing, Noise protocol, mDNS discovery, live co-browsing
  highlights/                    highlight store, URL normalization, Markdown mirror, page script
  media/                         media sessions, Now Bar/watch controls, artwork, page media script
  notes/ reader/ search/         Markdown notes, reader/TTS/offline list, search suggestions
  backup/ sync/                  JSON backup and SAF cloud-file 3-way sync
  settings/ update/ userscripts/ themes, settings, GitHub updater, .user.js engine
  ui/                            Jetpack Compose screens and monochrome components
native/adblock/                  Rust JNI library wrapping adblock-rust + Apache-2.0 scriptlets
app/src/test/                    JVM unit tests
app/src/uiTest/                  opt-in Robolectric UI tests
```

## Known Limitations

- **Adblock scriptlets & redirects:** supports a bundled Apache-2.0 set of common scriptlets and redirect stand-ins (plus four permissive Brave scripts), rather than uBlock Origin's GPLv3 resource set. Unknown scriptlets are ignored; redirects to unknown resources fall back to blocking.
- **On-device AI:** requires a Gemini Nano / Android AICore-supported phone; smaller on-device context (~4000 tokens) means long pages are truncated and answers should be verified.
- **Per-site identities & fingerprinting:** each active profile uses extra memory/disk (~2–10 MB + site data); cross-domain SSO requires linking sites, and cross-identity back/forward history segments live in memory only. Fingerprint randomization skips large canvases (>256k px) and large audio buffers (>65k samples) and can be toggled off per site.
- **LAN Devices:** receives tabs only while the app process is alive (no persistent background service) and requires a local network allowing peer-to-peer traffic and mDNS.
- **Samsung Now Bar (One UI 8):** third-party Live Update download notifications require *Developer options → Live notifications for all apps*.
- **Userscripts:** `GM_getValue`/`setValue`/`deleteValue`/`listValues`, `GM_xmlhttpRequest`, `GM_addStyle`, `GM_log` and `GM_info` are implemented (also as `GM.*`); other `GM_*` functions and `@require` are not. Values that scripts store are not part of a backup.
- **Global Privacy Control:** pages always see `navigator.globalPrivacyControl`; the `Sec-GPC` header goes only with pages the app opens itself, a WebView cannot add it to links and subresources.
- **Floating video & whole-page PiP:** the page under the in-app floating video is a separate non-autoplay copy; whole-page PiP mirrors the current scroll position.
- **Recents exit cleanup:** relies on Android keeping the exit-watch service alive long enough to observe the swipe from Recents.

## License

Apache License 2.0 ([LICENSE](LICENSE), [NOTICE](NOTICE)). Third-party licenses are listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
