# THIRD-PARTY NOTICES

MonoBrowser Mobile uses the following third-party components. Each keeps its own licence.

## Ad blocking engine

### adblock-rust (crate `adblock` 0.13)
- Copyright: Brave Software
- License: Mozilla Public License, Version 2.0 (MPL-2.0) - https://www.mozilla.org/MPL/2.0/
- Source: https://github.com/brave/adblock-rust

The crate is used unmodified as a Cargo dependency of `native/adblock` (JNI bridge, which is part of this app).
Together with its own dependencies (`jni`, `log`, `android_logger`, `regex`, `serde` ... under MIT / Apache-2.0)
it is compiled into `libmonoadblock.so`.

### Scriptlets and redirect resources (compiled into `libmonoadblock.so`)

Used by `##+js(...)`, `$redirect=` and `$redirect-rule=` rules (`native/adblock/resources/`, `native/adblock/src/resources.rs`).

- `scriptlets/` and `redirects/`: original MonoBrowser code (Apache-2.0), written from the documented behaviour of
  the common scriptlet and redirect names. They contain no uBlock Origin code: uBlock Origin's scriptlets and
  redirect resource files are GPLv3, which is not compatible with distributing this Apache-2.0 app, so they are not
  bundled.
- `brave/`: four files copied unmodified from Brave's resource repository
  https://github.com/brave/adblock-resources (commit a86585bd603301d51f0719f66f9930c728d908d8).
  - License of the repository: Mozilla Public License, Version 2.0 (MPL-2.0) - https://www.mozilla.org/MPL/2.0/ ;
    the licence text is in `native/adblock/resources/brave/LICENSE-MPL-2.0`. The files are unchanged, kept as
    separate files and their source is the upstream repository above (MPL-2.0 section 3.2), so the notice stays
    with them; nothing else in this app is covered by the MPL.
  - `touch-fix.js`: Brave Software, MPL-2.0.
  - `brave-disable-pageview-api.js`: based on the Firefox add-on "Disable Page Visibility"; BSD licence stated in the
    file header (https://www.opensource.org/licenses/bsd-license.php).
  - `brave-video-bg-play.js`, `brave-video-bg-play-update.js`: based on https://github.com/mozilla/video-bg-play,
    MIT licence stated in the file headers.
  - Not bundled from that repository: the 17 `*-reject*` / `*-accept*` cookie-consent scripts (consent-rr,
    GPLv3), the two Twitch scripts (`vaft-ublock-origin.js`, `video-swap-new-ublock-origin.js`; derived from
    GPLv3 / differently licensed Twitch ad-block userscripts, no clear licence), `async-sugarcoat-*.js` and
    `brave-yt-sabr-fix.js` (third-party origin without a stated licence), and Brave-specific workarounds that do
    nothing useful outside Brave.
- Rust crate `base64` (MIT / Apache-2.0) encodes the resources for the engine.

## Filter lists (downloaded at runtime)

The lists keep the licence chosen by their authors; the licences cover the list content, not the application code.

- EasyList, EasyPrivacy, EasyList Cookie - CC BY-SA 3.0 (dual GPLv3) - https://easylist.to/
- EasyList Polish - CC BY-SA 3.0 - https://easylist-downloads.adblockplus.org/easylistpolish.txt
- uBlock Origin filter lists (filters, badware, privacy, quick-fixes, resource-abuse, unbreak, annoyances) -
  GPLv3 - https://github.com/uBlockOrigin/uAssets
- Peter Lowe's server and tracker blocklist - https://pgl.yoyo.org/adservers/
- Lists are fetched through the Ghostery adblocker assets mirror (MPL-2.0) -
  https://github.com/ghostery/adblocker

## Libraries

- AndroidX (Core, Activity, Lifecycle, Compose, WebKit) - Apache-2.0
- Kotlin, kotlinx.coroutines, kotlinx.serialization - Apache-2.0
- AndroidSVG (`com.caverock:androidsvg-aar` 1.4), Copyright Paul LeBeau (Cave Rock Software) - Apache-2.0 - https://github.com/BigBadaboom/androidsvg. Draws SVG site icons.
- Google Tink for Android (`com.google.crypto.tink:tink-android` 1.24.0) - Apache-2.0. X25519 key agreement of the device handoff (works on every API level; the platform has it only from API 33).
- ZXing core (`com.google.zxing:core` 3.5.4) - Apache-2.0. Draws and reads the QR codes of device pairing; no Google Play services.
- AndroidX CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view` 1.5.1) - Apache-2.0. The in-app QR scanner of Settings -> Devices.
- Google ML Kit GenAI (`com.google.mlkit:genai-prompt` 1.0.0, `genai-summarization` 1.0.0-beta1, `genai-common`) - talks to the
  system's Android AICore (Gemini Nano) on the device; distributed by Google under the ML Kit terms
  (https://developers.google.com/ml-kit/terms) and the Android SDK licence; the libraries' own third-party notices are
  listed in their artifacts. The model is not part of the app: AICore downloads it on the phone.

## Color theme palettes

The colour themes use only palette values (hex codes) of the following themes; no theme code or assets are
bundled. Some values (muted text) were adjusted slightly to keep a text contrast of at least 4.5:1.

| Theme | Author | Source | License |
| --- | --- | --- | --- |
| Rose Pine (Main, Moon, Dawn) | Rose Pine contributors | https://github.com/rose-pine/rose-pine-palette | MIT |
| Everforest (Dark/Light) | sainnhe | https://github.com/sainnhe/everforest | MIT |
| Gruvbox (Dark, Light) | Pavel Pertsev (morhetz) | https://github.com/morhetz/gruvbox | MIT |
| Nord | Arctic Ice Studio / Sven Greb | https://github.com/nordtheme/nord | Apache-2.0 / MIT |
| Dracula | Dracula Theme | https://github.com/dracula/dracula-theme | MIT |
| Tokyo Night | enkia | https://github.com/enkia/tokyo-night-vscode-theme | MIT |
| Solarized (Dark, Light) | Ethan Schoonover | https://github.com/altercation/solarized | MIT |
| Kanagawa (Wave) | Tommaso Laurenzi (rebelot) | https://github.com/rebelot/kanagawa.nvim | MIT |
| One Dark | GitHub Inc. (Atom) | https://github.com/atom/one-dark-syntax | MIT |

The desktop edition lists the full licence texts in its own THIRD-PARTY-NOTICES.md.
