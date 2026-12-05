# MonoBrowser Mobile

A minimalist, strictly monochrome browser for Android: the mobile sibling of [MonoBrowser](../monobrowser) (desktop, Electron). It is a native rewrite, not a port.

- Kotlin, Jetpack Compose and Android System WebView (`androidx.webkit`), with an ad blocker in Rust (adblock-rust over JNI)
- Black / white / grey and rectangular, light and dark, English and Polish
- Package `com.voluene.monobrowser`, minSdk 26 (Android 8.0), target SDK 36 (Android 16)
- Current release: **0.3.3** ([release notes](.github/release-notes/v0.3.3.md), [0.3.2](.github/release-notes/v0.3.2.md), [0.3.1](.github/release-notes/v0.3.1.md), [0.3.0](.github/release-notes/v0.3.0.md)). Features marked *(0.3)* below are new in the 0.3 releases.

## Contents

- [Install](#install)
- [Features](#features)
- [Address bar commands](#address-bar-commands)
- [Gestures](#gestures)
- [Samsung Now Bar and Live Updates](#samsung-now-bar-and-live-updates)
- [Updates](#updates)
- [Build](#build)
- [Releasing](#releasing)
- [Project layout](#project-layout)
- [Sync file format](#sync-file-format)
- [Status and known limitations](#status-and-known-limitations)
- [License](#license)

## Install

1. Download `MonoBrowser-<version>.apk` from the [latest release](https://github.com/4tmwz7/monobrowser-mobile/releases/latest). You can also download `MonoBrowser-<version>.apk.sha256` and check the APK with `sha256sum -c`.
2. Open the APK and allow installing from that app when Android asks.

MonoBrowser is not in the Play Store, so **Google Play Protect** may offer to scan it. Choose "Scan app", or install without scanning.

Release builds are signed with the project key, which differs from a debug build's key. To switch from a debug build to a release build, uninstall once. This deletes the app's data, so export bookmarks or sync to a file first.

## Features

### Browsing

- **Start page** on new tabs:
  - clock, search field, pinned and most visited sites (long-press a tile to pin or remove it);
  - reading list and recently closed tabs;
  - private tabs get an inverted page explaining what is not kept.
  - *(0.3)* **Wide landscape windows** (DeX, tablets, unfolded foldables; at least 840 × 480 dp): two columns. Left: the clock, **quick settings** (ad blocking, HTTPS-Only, light / dark, new private tab, Settings) and **statistics**: pages visited today, ads and trackers blocked (today and in total; a URL a page retries counts once; private tabs are not counted), an estimate of data and time saved, and the browser's own memory use (page processes cannot be measured). Right: search, tab counter and menu, then the tiles and lists. The address bar is hidden while this page shows, so there is only one search field. Settings → Privacy → Reset statistics clears the counters.
- **Address bar** at the bottom or at the top, hiding while you scroll (*(0.3)* or always on screen: Settings → Appearance → Always show the address bar). *(0.3)* **Automatic** (the default for new installs) puts it at the top on wide landscape windows and at the bottom on phones, and follows window resizes and folding:
  - shows the site with a lock (the full URL is a setting);
  - tap the lock for **site information**: connection and certificate, ad blocker and desktop site for this site, the site's zoom (with Reset) *(0.3)*, remembered permissions;
  - a reader-view chip appears on article pages.
- **Tabs and private tabs.** Private tabs use a separate WebView `Profile` when the WebView supports it. Normal tabs survive restarts with their back/forward history.
- **Tab grid** with greyscale page previews:
  - swipe a card to close it (with Undo), "close all", a filter field;
  - per-tab "Never sleep" and "move to workspace".
  - *(0.3)* **Pinned tabs** (long-press a card → Pin): listed first in their workspace, never put to sleep, kept by "close all"; a swipe asks before closing one. The order is saved with the session.
  - *(0.3)* **Drag to reorder:** long-press a card and move it (with a haptic tick and auto-scroll at the edges); long-press and release opens the card's menu.
  - *(0.3)* **Sound:** a speaker icon on tabs that play audio; tap it to mute or unmute the tab (kept while the page changes).
- **Workspaces:** named groups of tabs (create, rename, icon, reorder, delete). The tab grid shows one workspace at a time.
- **Memory:** at most 5 live WebViews. The least recently used tabs sleep and wake when shown. Tabs playing media and the floating video never sleep.
- **Glance:** long-press a link for a quick preview in a bottom sheet (own WebView, same profile, ad blocking on). "Open in tab" turns it into a real tab without reloading. A classic link menu (new / background / private tab, copy, share, preview) is available instead.
- *(0.3)* **Images:** long-press (or right-click with a mouse) a picture for Save image (to Downloads, also `data:` and `blob:` images), Open image in a new / background tab, Share and Copy image link. A picture that is a link shows the link's actions first.
- **Links:** `target=_blank` and `window.open` open new tabs, and pop-ups without a tap are blocked. Back on a tab opened from a link returns to the tab it came from.
- **Page tools:**
  - find in page;
  - desktop site per tab, text size, pinch-to-zoom; *(0.3)* the desktop site also sends desktop client hints (not mobile, Linux), so sites such as YouTube serve their desktop version, and a page on a mobile address (`m.youtube.com`, `en.m.wikipedia.org`) moves to the desktop one;
  - *(0.3)* **per-site zoom:** the page zoom (50–200 %, the whole page like a desktop browser: the − / + row in the menu, Ctrl + = / − / 0, Ctrl + wheel), the text size (text size dialog) and the pinch zoom are remembered for each site and applied when it loads; Reset in the site information and in Settings. Private tabs remember nothing after the private session.
  - translate page (Google Translate, into the phone's language);
  - print / save as PDF;
  - full-screen video.
- **Pull to refresh** shows a thin line instead of a spinner. It only starts when the page itself is pulled past its top, so scrolling a list inside a page never reloads it. It also respects `overscroll-behavior`.
- **Bookmarks** with folders: import and export as HTML and as JSON, compatible with the desktop app. *(0.3)* "Open all in tabs" on a folder (asks first above 10 tabs).
- **History**, "Reopen closed tab", and **downloads** through the system DownloadManager, including `blob:` and `data:` downloads. *(0.3)* Finished downloads can be shared (the file itself, with its type).
- **Notes:** Markdown notes with a live preview, stored as plain `.md` files. "Add page to note" appends the page's title and URL. *(0.3)* `#tags` in the text become filters above the list, and a search field finds notes by title and text (case and accents ignored); the files stay plain Markdown.
- **Messages with actions:** "Downloaded x · Open", "Undo", "Switch". They slide in and can be swiped away.

### Reading

- **Reader view:** article text only, with text size and serif / sans options. It handles long Wikipedia-style pages, collapsed sections included.
- **Read aloud:** text-to-speech in the page's language, with speed control. The current paragraph is highlighted and followed.
  - It keeps going after reader view closes.
  - It is a regular media session: notification, lock screen, Now Bar, paired watch.
  - *(0.3)* "Read aloud" in the menu works on any page, not only in reader view (the article text when there is one, otherwise the page's text). Private pages show no title or site in the notification.
- **"Read later" list:** articles are saved with their text, so they open offline.

### Video and music

- **Every page's audio and video becomes a media session**, like a music app's:
  - cover, title and artist, with previous / play-pause / next / stop and a seek bar;
  - shown in the notification, on the lock screen, in Samsung's Now Bar and on a paired watch (e.g. Galaxy Watch);
  - private tabs show no title or cover on the lock screen.
- **Where the metadata comes from:**
  - the page's Media Session;
  - YouTube's own player data, with the video thumbnail in the best available size;
  - otherwise the page title without the site suffix and the video poster or `og:image`.
  - Players that never put their element in the page (`new Audio()`: SoundCloud and many music sites) are detected too, and so are Web Audio players that declare their playback through the Media Session.
- **Background playback:** with the screen off, after leaving the app and after switching to another tab. The page always sees itself as visible.
  - While nobody can see it (background, floating window), a page cannot pause its own playback.
  - Pauses you ask for (notification, Now Bar, lock screen, window buttons) always work.
- **Picture in picture:**
  - Leaving the app while a video plays in the current tab shrinks it into the system floating window (setting, on by default).
  - The window shows only the video. Optionally it shows the whole page made small, with the site's own player controls.
  - Buttons: back 10 s / play-pause / forward 10 s, or previous / next track for playlists.
  - Closing the window pauses the video.
- **Floating video window inside the app** ("Video window" in the menu while a video plays), similar to Chromium browsers:
  - The playing tab moves into a window over the browser. Drag it anywhere and it settles into the nearest corner.
  - Tap it for back-to-tab, play-pause and close; double-tap to go back to the tab.
  - The same page opens underneath without autoplay, so comments and links can be read meanwhile.
  - Leaving the app turns it into the system window.

### Downloads

- Progress with the percentage, the size and a Cancel button in one notification.
- Android 16+: the notification is a **Live Update** (status bar chip, lock screen).
- Samsung devices also get the **Now Bar** (see [below](#samsung-now-bar-and-live-updates)).
- The first download asks for permission to post notifications. Without it, the system's own download notification shows the progress.

### Sync

- Sync goes through a file in your own cloud (Google Drive, OneDrive, Dropbox, Nextcloud ...). There is no account or server; the system file picker chooses the file.
- It covers bookmarks with folders, pinned sites, the reading list (with the saved text) and notes.
- It runs when the app opens and is left, and with "Sync now". Status: last sync, which device wrote the file, errors.
- Three-way merge with deletion records, so a deleted bookmark does not come back from another device. See the [file format](#sync-file-format).
- Setup: Settings → Sync → "Create a new sync file" on the first device, "Use an existing file" on the others.
- *(0.3)* **Backup** (Settings → Sync and backup → Backup): one JSON file with settings, workspaces and tabs, bookmarks, notes, site exceptions, site themes and zoom, userscripts, filter lists and your rules, and optionally the history. Restore merges it with what is here or replaces each part it contains. Private tabs are never included; the sync file and the start page image stay on the device.

### Privacy and control

- **Built-in ad blocker:** adblock-rust over JNI, the desktop app's filter lists (including cookie banner lists), per-site exceptions and a blocked counter. Lists update in the background, optionally only on Wi-Fi.
  - *(0.3)* **Custom filter lists and My rules** (Settings → Privacy → Custom filter lists): up to 20 extra lists (https only), downloaded and updated with the built-in ones; your own rules in Adblock Plus / uBlock Origin syntax. Scriptlets (`##+js`) and redirect resources are not supported.
- *(0.3)* **Userscripts** (Settings → Pages → Userscripts): your own `.user.js` scripts from a file or pasted, with `@match`, `@include` / `@exclude`, `@run-at` and `@noframes`. Only `GM_addStyle` and `GM_info` are available. Off in private tabs unless you switch them on.
- **Tracking parameters** (`utm_*`, `fbclid`, `gclid` ...) are removed from links you open, copy and share.
- **Search engines:** Google, DuckDuckGo, Bing, Brave Search, Ecosia, Startpage or a custom URL. Search suggestions are optional and never used in private tabs.
- **Per-site permissions:**
  - camera, microphone and location prompts; decisions are remembered, and in private tabs only for the session;
  - a list of decisions in Settings.
- **Pages and links:** JS dialogs, file upload, and safe handling of `mailto:`, `tel:` and `intent:` links.
- **Clear browsing data;** first-run onboarding with search engine and toolbar choice; *(0.3)* "Set as default browser" in Settings → General (it says so when MonoBrowser already is the default).
- *(0.3)* **Certificate errors:** a warning page that says what is wrong (expired, not yet valid, another site's certificate, untrusted issuer). "Go back" is the main button; "Proceed to <site> (unsafe)" is behind "Advanced" and is remembered only for that site and that exact certificate until the app closes (never on disk, private tabs separately). Such a page shows "Not secure" in the address bar. Nothing ever proceeds without that tap.
- *(0.3)* **HTTPS-Only mode** (Settings → Privacy, off by default): `http://` addresses and links load over `https://`. When a site has no working HTTPS (or sends you back to HTTP), a warning page offers "Go back" or "Continue on HTTP for this site" (for the rest of the session; it covers the site's subdomains too, but never a whole public suffix such as `.com`, `co.uk` or `github.io`). A site whose HTTPS certificate is invalid gets the certificate warning instead, never an offer to fall back to HTTP. Reloading a warning page tries HTTPS again. Local addresses (localhost, private networks, `.local`) and custom ports are never upgraded.
- *(0.3)* **Lock private tabs** (Settings → Privacy, needs a screen lock): after the app was away (every time, or after 1 / 5 / 15 minutes) private tabs ask for your fingerprint, face or screen lock. The lock also covers a private Glance, a private video in the floating window and picture in picture (it is paused there); the tab grid blanks private tabs. "Hide private tabs in Recents" blocks screenshots, screen recording and the Recents preview while a private page is on screen.
- *(0.3)* **Old WebViews without profiles:** private tabs share cookies and site storage with normal tabs there. The app says so once per private session and can delete all cookies and site data when the last private tab closes (off by default, because it also signs you out in normal tabs).
- *(0.3)* **Clear data on exit** (Settings → Privacy): choose history, cookies, cache, site storage and/or open tabs. It runs when you leave on purpose: **Exit** in the menu, **Back** when only one tab is open and it has nothing left to go back to, or swiping the app away from **Recents** (while Android still keeps the app's watcher; long after leaving the app it may not see the swipe). Going to the home screen, or Android closing the app in the background, is not an exit. Clearing tabs keeps your workspaces. Private tabs, with their cookies and site storage, are always cleared on exit.

### Look and feel

- Strictly black / white / grey and rectangular, light and dark, with optional flat colour themes from the desktop app.
- **Page theme** independent of the browser theme (for example a dark browser with light pages):
  - the global setting is system / light / dark, and each site can override it from the menu or the palette (applies to its subdomains too);
  - sites with a dark design use it, and sites without one can be darkened automatically (Android 13+).
- **Corners** that touch the phone's rounded screen corners follow them (concentric radius, Android 12+). Everything else stays square.
- **Motion:**
  - sheets rise from the bottom, dialogs pop in with a soft spring, menu tiles arrive one after another;
  - the tab grid zooms out of the tab counter and into the tab you pick;
  - the address-bar palette rises from the bar, reader view slides up, settings pages and the note editor slide in from the side.
  - Animations only change how layers are drawn (no layout work per frame), so they run at the display's full refresh rate.
- **Predictive back** (Android 14+, also on Samsung): pages lift off and follow the finger, and sheets and dialogs shrink towards their edge. Releasing completes, cancelling springs back. With nothing to go back to, the system shows its back-to-home preview.
- **Menu:** two rows of the main actions and "More" for the rest. While a video plays, "Video window" is one of the main tiles.
- **Settings:**
  - search field;
  - "Gestures and shortcuts" page (also in the first-run flow).

### Home screen and system integration

- **Home screen search widget:** a search bar plus a private-tab button, using the launcher's corner radius on Android 12+.
- **Launcher shortcuts:** New tab, Private tab, *(0.3)* Search and Private search (a new tab with the keyboard up).
- **Quick Settings tile:** private tab.
- **Text selection menu:** "Search in MonoBrowser".
- **Sharing:** share links or text to the browser.

### Phones, tablets, foldables and DeX *(0.3)*

- **Adaptive layout** for every window size, from a 320 dp phone to a DeX monitor: wider tab grid, menu, start page and dialogs; two-pane settings on wide windows; display cut-outs and side navigation bars are kept clear; large font sizes are respected without breaking the bar.
- **Keyboard shortcuts** (DeX, Bluetooth keyboards): Ctrl+T/W/Shift+T/Shift+N, Ctrl+L/K/E, Ctrl+Tab / Ctrl+Shift+Tab / Ctrl+PgUp / Ctrl+PgDn, Ctrl+1…9, Ctrl+R/F5, Alt+←/→, Alt+Home (homepage or a new tab), Ctrl+F/G (Enter / Shift+Enter in the find bar), Ctrl+D, Ctrl+P (print), Ctrl+= / − / 0 (text size of the site; the reader's text size while it is open), Ctrl+H/J, Ctrl+\ / Ctrl+Shift+\ / F6 (split view, below), Esc. In the address bar's command palette: ↑/↓ choose a row, Enter opens it, Alt+Enter in a new tab, Ctrl+Enter completes a bare word to `www.word.com`. Shortcuts that act on the page do nothing while a full-screen screen (settings, history, …) covers it.
- **Split view**: two tabs side by side on windows at least 720 × 420 dp (DeX, tablets, an unfolded foldable). Start it from the menu or the command palette ("Split view"), with Ctrl+\, from a tab card's menu in the tab switcher, or with "Open in split view" on a link (long press or right click); it opens the most recently used other tab (else a new one) on the right. Each pane has its own address bar with back, forward, reload and a close button, and the shared tab counter, menu and swap buttons end the right pane's bar; the focused pane (the one you touched or clicked, or F6 / Ctrl+Shift+\ moved to) has the heavier border, and every command, shortcut and menu acts on it. Drag the divider (or double click it to reset to half and half; each pane stays at least 320 dp wide), the swap button (or the menu / palette) swaps the panes, Ctrl+W closes the focused tab and ends the split, and the pane's × or "Close split view" ends it keeping both tabs. Each workspace remembers its own split (also across restarts, normal tabs only). On a narrow window (or in picture in picture) only the focused pane shows and the split returns when the window is wide again. A private tab in either pane protects the whole window (FLAG_SECURE, the private lock covers both panes).
- **Mouse** (DeX): right click = the long-press menu of the address bar, Back / Forward history, tab counter, tab cards, workspace chips, start tiles and bookmarks; middle click closes a tab card; a mouse drag on a tab card reorders it (touch keeps swipe to close); Ctrl + wheel zooms the page, Ctrl + click opens a link in a background tab; on wide windows with the toolbar at the top the browser menu, site information, address and history menus drop down from the bar.
- **Mouse:** right click on a link or a picture opens its menu, middle click opens a link in a background tab.
- **Tab bar** on windows from 840 dp wide (Settings → Appearance → Tab bar on wide windows: Top, Side or Off): the current workspace's tabs as a strip above the address bar or as a side list that collapses to icons, with a workspace button, pinned tabs first, private tabs marked (a locked private tab shows no title), sound / mute, close and "+". Click switches (in a split: the focused pane), middle click closes, right click opens the tab's menu, a mouse drag reorders, the wheel scrolls the strip, double click on empty space opens a new tab.
- **Right click on a page:** on empty space Back, Forward, Reload, Save / Print, Translate, Read aloud, Add to note, Copy page link, Page info, Select all; on selected text Copy, Search, Read aloud, Add to note. Pages with their own context menu (editors, maps) keep it, text fields keep Android's menu.
- **Drag and drop:** drop a link or text from another app on the address bar, the start page, the tab bar (a tab, empty space or "+") to open it (other text is searched); files dropped on a page reach its upload fields.
- **Pages at the monitor's scale:** on DeX and external displays pages are drawn at the display's own density (they were drawn at the phone's, about 2.6 × too big); moving between the phone and DeX re-creates the open pages at the new scale and keeps their history.
- **Big windows:** switching tabs by swiping the address bar needs at most 140 dp of travel on windows from 840 dp wide (a third of the bar on phones), and pulling the tab grid down at most 180 dp. On wide windows the browser menu has a − / + page zoom row.
- **HDR video:** full-screen videos switch the window to HDR on displays that support it.

### Stability *(0.3)*

- The first frame appears before any WebView exists; the ad blocker loads off the main thread.
- A page whose renderer crashes or is killed shows "Reload" instead of taking the app down; a missing or disabled System WebView gets an explanation instead of a crash.
- After two launches in a row that crash, the next start is a **safe start** (tabs stay asleep). A crash report is kept locally (Settings → About → share or delete); nothing is sent anywhere.
- Fewer live WebViews on low-memory and 32-bit phones.
- The ad blocker answers a page that retries the same blocked request in a loop without asking the engine again.

### Performance

- **Page previews** are copied from the screen on the GPU (PixelCopy), stored at half size and dropped under memory pressure.
- **Tabs off screen** are paused and their renderers deprioritised. In the background, JavaScript timers stop unless a page plays media.
- **Fewer recompositions:** load progress and blocked-request counts do not recompose the whole UI.
- **Palette search** keeps a per-list index: well under 1 ms per keystroke over thousands of bookmarks.
- **Start-up:** baseline profile for the app's own code; bookmarks and settings load off the main thread.

## Address bar commands

Tapping the address bar gives an ordinary URL box with go / search, the search engine's suggestions, bookmarks and history. The page stays visible behind the results, and a tap on it closes them.

Typing **`/`** lists the commands; open tabs that match follow them. A command matches its name typed without spaces, in English or in Polish, and a prefix is enough (`/nowak`, `/sett`):

| Command | English | Polish |
| --- | --- | --- |
| New tab / private tab | `/newtab`, `/newprivatetab` | `/nowakarta`, `/nowakartaprywatna` |
| Settings | `/opensettings` | `/otworzustawienia` (also `/ustawienia`) |
| History, downloads, bookmarks | `/history`, `/downloads`, `/bookmarks` | `/historia`, `/pobrane`, `/zakladki` |
| Notes, new note, add page to note | `/notes`, `/newnote`, `/addpagetonote` | `/notatki`, `/nowanotatka`, `/dodajstronedonotatki` |
| Find in page, reader view | `/findinpage`, `/readerview` | `/znajdznastronie`, `/trybczytania` |
| Print / PDF | `/printpdf` (also `/print`) | `/drukujpdf` (also `/drukuj`) |
| Translate page, text size | `/translatepage`, `/textsize` | `/przetlumaczstrone`, `/rozmiartekstu` |
| Reading list, save for offline reading | `/readinglist`, `/saveforofflinereading` | `/doprzeczytania`, `/zapiszdoczytaniaoffline` |
| Reload, close tab, reopen closed tab, share | `/reload`, `/closetab`, `/reopenclosedtab`, `/sharelink` | `/odswiez`, `/zamknijkarte`, `/przywroczamknietakarte`, `/udostepnijlink` |
| New workspace, switch to a workspace | `/newworkspace`, `/switchtoworkspace<name>` | `/nowaprzestrzen`, `/przelacznaprzestrzen<nazwa>` |

Every command also has keyword aliases in both languages, for example `/ustawienia` or `/preferences`.

## Gestures

| Where | Gesture | Does |
| --- | --- | --- |
| Address bar | swipe sideways | previous / next tab (a new tab past the last one) |
| Address bar | swipe up | tab grid |
| Address bar | long-press | copy, paste and go, pin, edit, translate, share |
| Back / forward buttons | long-press | the tab's history |
| Tab counter | long-press | new tab |
| Link | long-press | Glance preview (or the link menu) |
| Picture | long-press | image menu (save, open, share, copy; link actions first for a linked picture) |
| Tab card | long-press | card menu (pin, mute, never sleep, move, close); long-press and drag = reorder |
| Start page tile | long-press | open in new tab, copy, pin / unpin, remove |
| Tab card, message | swipe sideways | close / dismiss |
| Floating video | drag / tap / double-tap | move / buttons / back to the tab |
| Screen edge | back gesture | predictive back on pages, sheets and dialogs |

## Samsung Now Bar and Live Updates

- **Media and read aloud** use a regular media session. They appear in the Now Bar on One UI 7+ without anything else.
- **Downloads** appear as an Android 16 Live Update with Samsung's own Live Notification fields (title, percentage, size, progress bar), which the Now Bar displays. The manifest declares `com.samsung.android.support.ongoing_activity`.
- **Third-party apps in the Now Bar:** One UI 8 only shows these when *Developer options → Live notifications for all apps* is on. Samsung's documentation is not public, so this follows what other apps found.
- Before Android 16, download progress is an ordinary notification with a progress bar.

## Updates

- **When it checks:** release builds look for a newer GitHub release on start and every 6 hours. It can be turned off in Settings → About, which also has a manual check.
- **When it downloads:** nothing is downloaded until you tap **Update** in the banner or in Settings → About.
- **Verification:** the APK's SHA-256, package name and signing key are checked before the system installer opens.
- The first time, Android asks you to allow MonoBrowser to "install unknown apps".
- Debug builds never check for updates.

## Build

Requirements:
- JDK 17 (Gradle toolchain) and JDK 21;
- Android SDK platform 36, build-tools 36.0.0, NDK 27.1.12297006;
- for the ad blocker: Rust with `cargo-ndk` and the Android targets (`aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`, `i686-linux-android`). The APK carries all four ABIs (arm64-v8a, armeabi-v7a, x86_64 and, *(0.3)*, x86); `-Padblock.abis=` limits them.

```sh
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Add `-Padblock.skipNative=true` to build without the Rust library; the ad blocker is then off. Rust tests: `cargo test --manifest-path native/adblock/Cargo.toml`.

### UI tests (opt-in)

Robolectric renders the real Compose screens on the JVM, without a device or emulator. The tests drive the app (menu, settings, tabs, back gestures, reading list, dark pages, sync between two "devices", widget through `RemoteViews`, media services) and save screenshots to `build/screenshots/`:

```sh
./gradlew testDebugUnitTest -Pui.tests=true -Padblock.skipNative=true
```

The first run downloads Robolectric's Android image (~200 MB), which is why CI does not run them on every push.

## Releasing

The version comes from `monobrowser.version` in `gradle.properties` (`versionCode = major*10000 + minor*100 + patch`). Release notes live in `.github/release-notes/vX.Y.Z.md`.

```sh
./gradlew assembleRelease   # -> app/build/outputs/apk/release/MonoBrowser-<version>.apk
```

**Signing:**
- The release is signed when `keystore.properties` exists in the project root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; git-ignored).
- Alternatively, set the env vars `MONO_KEYSTORE_FILE`, `MONO_KEYSTORE_PASSWORD`, `MONO_KEY_ALIAS`, `MONO_KEY_PASSWORD`.
- Otherwise the APK is left unsigned.
- Create a keystore with `keytool -genkeypair -keystore release.jks -alias monobrowser -keyalg RSA -keysize 4096 -validity 10000`. Keep it and its passwords backed up: updates only install over builds signed with the same key.

**Publishing** runs `.github/workflows/release.yml`, which tests, builds, signs, verifies (package, version, signature) and publishes the APK with its `.sha256`. It starts in either of two ways:
- push a tag `vX.Y.Z` that matches `monobrowser.version`, or
- **Actions → Release → Run workflow** on `main` with the version. The workflow creates the tag on the commit it built.

Secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. `scripts/print-keystore-secret.sh` prints the first one.

To test the updater against a local server, build with `-Pupdate.baseUrl=http://10.0.2.2:PORT/repos/<owner>/<repo>`.

## Project layout

```
app/src/main/kotlin/com/voluene/monobrowser/
  MainActivity.kt        window, picture in picture, system pickers, PixelCopy
  MonoApp.kt             process-wide read aloud and page media
  browser/               TabManager (tabs, WebViews, sleep, media bridge, floating video), WebView client, intents
  adblock/               filter lists, Rust engine (JNI), cosmetic filtering, exceptions
  media/                 media sessions (notification, Now Bar, watch), page media script, cover art
  download/              DownloadManager, blob: downloads, progress notification / Live Update / Now Bar
  reader/                reader extraction, read aloud, reading list
  sync/                  sync file (SAF), three-way merge, bookmark mapping
  data/                  bookmarks, history, session, top sites, workspaces
  backup/                full backup file (export, validation, merge / replace)
  userscripts/           userscript parser, match patterns, injection
  notes/  search/  settings/  update/  util/
  ui/                    Compose screens: browser (address bar, menu, sheets, floating video), tabs, palette,
                         start page, reader, settings, bookmarks, history, downloads, notes, common (motion,
                         modals, predictive back, screen corners)
native/adblock/          Rust JNI bridge around adblock-rust
app/src/test/            unit tests;  app/src/uiTest/  Robolectric UI tests (opt-in)
```

## Sync file format

`monobrowser-sync.json` is plain JSON, so other MonoBrowser builds can share it (desktop, e.g. through Google Drive for desktop):

```json
{"format": "monobrowser-sync", "version": 1, "updatedAt": 1730000000000, "updatedBy": "Samsung SM-S921B",
 "collections": {
   "bookmarks": {"f\u001EWork": {"v": "", "t": 1730000000000},
                 "b\u001EWork\u001F\u001Fhttps://kotlinlang.org/": {"v": "Kotlin", "t": 1730000000000}},
   "pinned":    {"https://github.com/": {"v": "GitHub", "t": 1730000000000}},
   "reading":   {"https://example.com/a": {"v": "<saved article JSON>", "t": 1730000000000}},
   "notes":     {"n-abc123": {"v": "# Markdown text", "t": 1730000000000}}}}
```

- **Entries:** every entry is `{v: value, t: last change (epoch ms)}`. `v: null` records a deletion, kept for 90 days.
- **Bookmark keys:**
  - a folder's key is its path (folder names joined by U+001F) after the prefix `f` + U+001E;
  - a bookmark's key is the folder path, then U+001F U+001F and the URL, after the prefix `b` + U+001E.
- **Merging:** each device keeps the state of its last sync and merges three-way. Its own changes since then win; everything else comes from the file.

## Status and known limitations

The browsing core, settings, ad blocker (with custom lists and rules), bookmarks, palette, Glance, workspaces, notes, reader, media, picture in picture, sync, backup, userscripts, the private tab lock and widget are implemented. Parts have been tried on a Samsung phone (One UI 8); a lot has only been tested with unit and Robolectric tests.

Known limitations:
- **Floating window:** the page under the floating video is a second copy of the page. Actions there (likes, comments) do not know the video's position.
- **Whole-page picture in picture:** shows the page as it is scrolled. Pages whose player is not fixed at the top may show other content.
- **Downloads on Samsung:** the Now Bar and the standard Live Update chip may not show at the same time (Samsung moves the notification to its own Live Notification lane).
- **Play Protect:** offers to scan the app on install because it is not in the Play Store.
- **Not implemented yet:** a custom theme editor.
- **Tab muting** uses the WebView's own mute where available (`WebViewCompat.setAudioMuted`); older WebViews mute the page's `<audio>` / `<video>` elements by script, which does not cover Web Audio.
- **Clear data on exit from Recents** depends on a background watcher that Android stops some time after the app leaves the screen.
- **Launcher shortcuts** point at the release package, so they do not open a debug build.
- **Userscripts:** no `GM_*` API beyond `GM_addStyle` / `GM_info`; on old WebViews without document-start scripts they run after the page has loaded.
- **Private lock on Android 8–9** uses the system's own confirm screen; if the device offers none, private tabs stay locked and the lock pane points to the screen lock settings.

## License

Apache License 2.0 (see [LICENSE](LICENSE)). You may use, modify and redistribute the code, also commercially, as long as you keep the copyright notice and the [NOTICE](NOTICE) file and credit the original project in your documentation and in your app's credits / licences screen. Third-party components keep their own licences ([THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)).
