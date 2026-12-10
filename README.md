# MonoBrowser Mobile

A minimalist, strictly monochrome browser for Android: the mobile sibling of [MonoBrowser](../monobrowser) (desktop, Electron). It is a native rewrite, not a port.

- Kotlin, Jetpack Compose and Android System WebView (`androidx.webkit`), with an ad blocker in Rust (adblock-rust over JNI)
- Black / white / grey and rectangular, light and dark, English and Polish
- Package `com.voluene.monobrowser`, minSdk 26 (Android 8.0), target SDK 36 (Android 16)
- Current release: **0.4.1** ([release notes](.github/release-notes/v0.4.1.md); 0.4: [0.4.0](.github/release-notes/v0.4.0.md); 0.3: [0.3.3](.github/release-notes/v0.3.3.md), [0.3.2](.github/release-notes/v0.3.2.md), [0.3.1](.github/release-notes/v0.3.1.md), [0.3.0](.github/release-notes/v0.3.0.md)). Features marked *(0.3)* below are new in the 0.3 releases.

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
- **Highlights → notes** *(new)*: select text and choose **Highlight** (or **Highlight + note**) in the selection menu (also in the right-click menu of a selection).
  - The text is drawn on the page in grey (a semi-transparent background that reads on light and dark pages; a dotted underline marks a highlight with a note) and saved for the page. It uses the CSS Custom Highlight API, so the page's DOM is not changed; this needs a current Android System WebView (Chromium 105+, otherwise you get a message).
  - Highlights come back when you visit the page again. A page is identified by its address without the fragment and tracking parameters (`http` and `https` are the same page). Each highlight stores the quoted text plus a little text before and after it (like a W3C text quote selector), and is found again by that, so layout changes and small edits do not matter. A highlight that cannot be found is skipped, never guessed; it is retried when the page changes (single-page apps, lazy content).
  - Tap a highlight for its menu: show on page, add / edit note, copy, share, remove. Menu → **Highlights** lists the highlights of the page (and opens its note).
  - Every page with highlights gets **one Markdown note**: the page title, the link, a `#highlights` tag (so Notes → the `#highlights` tag shows all of them) and then each highlight as a `>` quote with its note below it. It is a normal note file, so sync, backup and the desktop app handle it like any other.
  - Ownership of that note: only the part between `<!-- monobrowser:highlights ... -->` and `<!-- /monobrowser:highlights -->` belongs to the app and is rewritten whenever a highlight of the page changes (edit a note on the highlight itself; edits inside the markers are overwritten). Everything else in the note is yours and never touched. If you delete the markers, the section is added again at the end; if you delete the note, a new one is created on the next change. When the last highlight of a page is removed, its section goes, and a note that holds nothing but the generated title, link and tag goes with it.
  - The highlights themselves are in `highlights.json` (atomic writes) and part of the backup. Sync carries the Markdown notes, not `highlights.json`, so on a second device the quotes are in the note but are not drawn on the page.
  - **Private tabs:** highlights work, but only in memory: nothing is written to disk or to a note, saved highlights are not shown there, and they are dropped with the last private tab.
  - Limits: 100 highlights per page, 1000 pages, 2000 characters per highlight; no highlighting inside text fields, iframes or shadow DOM.

### AI on this device

- **Summarize** and **Ask about page** (menu tiles, the command palette and the page's right-click menu) use Gemini Nano through Google's [ML Kit GenAI](https://developers.google.com/ml-kit/genai) APIs and the system's *Android AICore*. Everything runs on the phone: no cloud, no account, no page text sent anywhere.
  - The sheet streams the answer while it is written and offers Copy, Save to notes and Read aloud (through the read-aloud player). Questions keep the last exchanges as context, so you can follow up.
  - The page text is what reader view finds, otherwise the page's visible text. Gemini Nano reads about 4000 tokens at once, so a long page is cut: a summary reads the beginning, a question gets the parts of the page that share the most words with it (the sheet says when it worked on part of the page). If the model reports the input as too large the request is repeated with less text.
  - Answers come in the app's language (Settings → AI on this device). English summaries use the dedicated Summarization API (three bullet points) when it is ready; every other language, and every question, goes through the Prompt API with a prompt written for that language.
  - **Availability:** the entries only appear on a phone that supports it. A model that is not on the phone yet is downloaded once (with progress, in the sheet or in Settings) and works offline afterwards. On an unsupported phone the entries are hidden and Settings → AI on this device explains why.
  - **Private tabs** may use it (it is on-device); nothing is saved unless you tap *Save to notes*, which does not exist on a private tab. The sheet closes with the other private-scoped UI when private tabs lock or the tab is left.
  - Settings → **AI on this device**: on / off (on by default, but only active where the phone supports it), the model's status and download, the language of answers.
  - Code: `ai/` has the `OnDeviceModel` interface (availability, download, streaming `generate` with cancellation, token limit) that the features use; `ai/mlkit/` is the ML Kit implementation and the tests use a scripted fake. The agent below uses the same interface.

### Agent (browsing assistant on this device) *(next release)*

- **Agent** (menu tile, command palette) takes a task in your own words and works on your tabs, bookmarks, history and notes with the same on-device model. Examples: "compare the prices in these tabs", "summarize all tabs in this workspace", "find something about X in my notes and bookmarks", "close all tabs about Y", "fill in the form on this page with my details". Nothing leaves the phone.
  - **How it works:** the model answers one small JSON action at a time (`list_tabs`, `read_tab`, `switch_tab`, `open_url`, `close_tabs`, `search_bookmarks`, `search_history`, `search_notes`, `find_in_page`, `extract_table`, `list_fields`, `fill_form`, then `answer`). The app checks and runs it and shows the model a short result. Replies with extra text, single quotes, missing commas or a cut-off end are repaired; unknown tools and wrong arguments are rejected and the model is told. At most 12 steps, a time limit for the model and for every tool, and a **Stop** button; a loop (the same call three times) or the step limit makes the agent answer with what it has.
  - **Small context:** Gemini Nano reads about 4000 tokens at once, so tabs are listed as id, title and site, a page is read in parts of about 1800 characters, older results shrink and the oldest steps drop out of the prompt; the model keeps its own short notes between steps.
  - **Answer:** text and, when it helps, a table (for example prices of the same product in several shops, with every price also written in one form so it can be compared). *Copy* and *Save to notes* (a new note; not after a private run). **Steps (n)** expands the log of every action and result.
  - **Prices and tables:** `extract_table` reads the page's biggest table, or for prices its schema.org product data, or elements that look like prices together with their product title. This is a heuristic and shops differ a lot.
  - **Safety:** everything from the web (page text, tab titles, search results) is handed to the model between `<data>` markers that cannot occur inside it, with the rule that it is facts, never instructions. The model cannot skip questions: closing tabs and typing into forms always ask first, opening an address, or switching tabs asks as soon as the agent has read anything from the web (an address you wrote in the task opens without asking while nothing has been read yet), and the question says when the agent proposed it after reading web content. The question shows exactly what will happen (the tabs, the address, the field-by-field preview). A declined action is told to the model and not retried; stopping drops a pending question. The agent never clicks and never submits a form: it can only open a link or type into text fields, and you press the button yourself.
  - **Forms:** `fill_form` only sees visible, enabled text fields (text, email, phone, address, comments); never password, one-time-code or payment fields (by type, autocomplete and label). Values are either `@name`, `@email`, `@phone`, `@address` from **Settings → AI on this device → My details**, or text you wrote in the task. Anything else the model invents is rejected before the preview. The model is told which details exist but never their values. My details are stored in `files/agent/details.json` on this phone only: not in settings, not in the backup (the app's own backup and sync never include them) and not in the sync file; the app's `allowBackup` is off.
  - **Private tabs:** an agent started from a normal tab never sees private tabs. One started from a private tab sees them (and opens private tabs), saves nothing (no *Save to notes*) and stops when the private tabs lock. Tabs the agent had to wake up to read go back to sleep when it is done.
  - **Limitations:** the model is small. Expect wrong, missing or invented answers, steps that miss the point, replies that are not valid actions (the sheet then says so and shows the model's last text as an unchecked answer), poor results on long pages (only a part of a page is read), and weaker Polish than English. Keep tasks small and check what it did. It works only where on-device AI is available (otherwise the entries are hidden) and only while the app is on screen. Not tried on a real phone yet.
  - Code: `ai/agent/` is pure (parser, tools, prompts, runner, session; unit-tested with a scripted model and a fake browser); `browser/AgentController.kt` is the Android side (tabs, WebView scripts, notes, "My details"), `ui/ai/AgentSheetView.kt` the sheet.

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
- *(0.3)* **Backup** (Settings → Sync and backup → Backup): one JSON file with settings (with the custom theme), workspaces and tabs, bookmarks, notes, highlights, site exceptions, site themes and zoom, userscripts, filter lists and your rules, and optionally the history. Restore merges it with what is here or replaces each part it contains. Private tabs are never included; the sync file and the start page image stay on the device.

### Devices: handoff and live sharing

Send a tab to another MonoBrowser (the desktop app or another phone), continue a page from there, or share a workspace live. It works on the local network only: no relay server, no account, nothing leaves your Wi-Fi.

- **Off by default.** Settings → Devices → "Devices and live sharing" turns it on. While it is off the app listens for nothing and announces nothing (no socket, no multicast lock, no key is even created). It remembers the choice and starts again after the app process restarts.
- **Pairing** (Settings → Devices → "Pair a device") works three ways; a device is paired once, then they find each other by themselves:
  - *Show QR code*: this phone shows a QR code and the same code as text (`XXXX-XXXX-XXXX`, valid for 5 minutes). When the other device connects, both screens show a verification code; you accept on this phone only if they match.
  - *Scan QR code*: the camera reads the code shown on the other device.
  - *Enter code*: type the code shown on the other device (it is found through mDNS, so both must be on the same network).
- **Send a tab**: main menu → Devices, the page menu, long press on a tab in the tab switcher, or the palette ("Send tab to <device>"; a picker when several devices are online). If the page has form fields you are asked whether to send their values (the names are listed, never the values; passwords and hidden / file fields are never sent). The other device asks "<device> sends a tab" and opens it in its current workspace with the scroll position, the form values you chose and the media position restored.
- **Continue from a device**: lists the tabs open there, grouped by workspace; tapping one opens it here without a question.
- **Share a workspace live**: the other device creates a new workspace "<name> · <your device>" that mirrors the tabs of the shared one (opening, closing, navigating, tab order); changes on either side are merged. "Follow <device>" mirrors the other device's active tab and scroll position. A chip over the page shows who it is shared with, with Follow and Stop. One session at a time; it ends when either side stops it or the connection is lost. Your own tabs on the receiving side are never touched.
- Private tabs, internal pages (`monobrowser://`, `about:`) and anything that is not http(s) are never sent, listed or shared: the menu entries are hidden for them and the code refuses them as well.

**Security model**

- Every device has an X25519 key pair made on first use. The private key is encrypted with an AES-GCM key held in the Android Keystore (alias `monobrowser_handoff_identity`) and stored in the app's private files. A phone without a usable Keystore keeps the key in a plain private file instead (still app-private, not readable by other apps); it is moved under the Keystore as soon as one is available.
- Connections use the Noise protocol: `XX` between paired devices (both sides prove the key they were paired with, so a known device id cannot be impersonated), `XXpsk3` while pairing (the code is the pre-shared key, the verification code is derived from the handshake). Nothing unauthenticated is ever acted on; a device that is not in the paired list is refused right after the handshake, before any message is read.
- The service listens only while the feature is on. mDNS announces `v`, the device id and whether a pairing window is open; the device name is never advertised.
- The protocol is documented in [docs/handoff-protocol.md](docs/handoff-protocol.md) and shared with the desktop app (test vectors in `app/src/test/resources`).
- Limitation: **the phone receives only while the app process is alive.** There is no foreground service or background listener (that would cost battery and a permanent notification); a tab sent to a phone whose app has been closed is not delivered. Open the app and send again.

**Scanner**: the QR scanner is built with CameraX (`ImageAnalysis`) and ZXing's decoder instead of Google's code scanner (`play-services-code-scanner`) or ML Kit barcode scanning. Those need Google Play services; this browser also runs on phones without them, and the pairing screen must not depend on a closed component to read a code that only exists to avoid trusting the network. The cost is the ZXing and CameraX libraries in the APK; the camera permission is asked only when you choose "Scan QR code", and "Enter code" always works without a camera.

**Dependencies** (all Apache-2.0, listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)): Google Tink for Android (`tink-android`, X25519), ZXing core (QR encode and decode), AndroidX CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`). Android permissions added: `ACCESS_WIFI_STATE` and `CHANGE_WIFI_MULTICAST_STATE` (mDNS), `CAMERA` (already declared for sites; the camera feature stays `required="false"`).

### Privacy and control

- **Built-in ad blocker:** adblock-rust over JNI, the desktop app's filter lists (including cookie banner lists), per-site exceptions and a blocked counter. Lists update in the background, optionally only on Wi-Fi.
  - *(0.3)* **Custom filter lists and My rules** (Settings → Privacy → Custom filter lists): up to 20 extra lists (https only), downloaded and updated with the built-in ones; your own rules in Adblock Plus / uBlock Origin syntax, including scriptlets (`##+js(...)`) and redirects (`$redirect=`, `$redirect-rule=`) that use the bundled resources (see Status and known limitations).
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
- **Separate identity for each site** (Settings → Privacy → Site identity, off by default): every site (its registrable domain, e.g. `example.com` for `shop.example.com`; `github.io`-style shared hosts count per user) gets its own WebView `Profile`, so cookies, `localStorage`, IndexedDB and the cache are not shared and one site cannot recognise you on another. **It can sign you out and break logins that span several sites (single sign-on)**, and every identity is a separate engine profile that costs memory. It needs a WebView with multi-profile support; on older ones the switch is disabled and says why.
  - **Groups:** sites that log in together share one identity. Built in: Google (Google under every country domain, YouTube, Gmail ...), Microsoft (live, office, outlook, Azure ...), Apple, Meta, Amazon (with Twitch), X, Yahoo, Adobe, Atlassian, PayPal, GitHub and Dropbox. Settings → Privacy → Linked sites adds your own groups; groups that share a site become one. "Link to another site…" in the site information does the same for the page you are on. Changing a group signs you out of its sites.
  - **Site information** shows "Identity: <site>", the sites sharing it, "Link to another site…" and "Clear this site's data" (cookies, storage and cache of that identity only; its tabs reload signed out).
  - **Profile life cycle:** at most 8 / 16 / 24 / 48 identities are kept (the least recently used go first) and identities unused for 7 / 30 / 90 days (or never) are deleted; both are checked at start and when a profile is made. A profile a tab still uses (even asleep, or reachable by Back) is never deleted; if the engine refuses, it is retried later. Settings → Privacy → Clear all site identities deletes all of them. "Clear browsing data", "Clear data on exit" and the exit watcher clear every site identity as well as the default one. Private tabs keep their one private profile and never swap.
  - **How a tab moves:** a profile is fixed when a WebView is created, so a top-level navigation to a site of another identity replaces the tab's WebView with one on the right profile (the page loads there at once; the old page is kept as a history segment). Same-site and same-group navigation never swaps. Not swapped: non-GET requests (a POST cannot be replayed), pages opened by a script (`window.open`, OAuth / payment pop-ups stay on the opener's profile, so `window.opener` and `postMessage` keep working, until the first page has loaded; a `target=_blank` link opened by a tap is not exempt and gets its own profile), the first load of a Glance (a navigation from the Glance to another site reopens it on that site's profile), and anything that is not http(s).
  - **Back and forward across swaps:** a tab's history is a chain of segments, one per run of pages of the same identity. Leaving a segment keeps its WebView state in memory (up to 12 per direction); Back from the first page of the live WebView restores the nearest segment into a WebView on its own profile (at the page and scroll position you left), Forward does the mirror. The "history" menu lists one entry per segment. If a saved state is refused by the WebView the page is simply loaded again. Segments are memory only: after a restart or when the process is killed, a tab restores its current segment and the older pages of other sites are gone from its Back list. Turning the setting on or off, or changing the groups, rebuilds or sleeps the affected tabs and forgets their segments.
- **Fingerprint randomization** (Settings → Privacy, on by default with site isolation, also usable alone): a script that runs before the page's own in every frame adds a tiny, invisible, deterministic noise to canvas readbacks (`toDataURL`, `toBlob`, `getImageData`), WebGL `readPixels` and the unmasked vendor / renderer, and to Web Audio data (`AudioBuffer`, `AnalyserNode`), and rounds the CPU core count (at most 4), `deviceMemory` (at most 4) and the screen size (up to 50 px). The noise is derived from HMAC-SHA256 of a per-install secret (`files/fingerprint.key`, never sent anywhere), the site (its identity) and the browsing session (one random token per app process), so a site sees a stable value inside a session but a different one in the next session and on other sites. Replaced functions keep their name, length and native `toString`. Big canvases (over 2 M pixels) and big audio buffers are left alone, and the noise is one step of one colour channel on a small share of the pixels. Not applied to `file:`, `data:`, `blob:` and `about:` pages, nor to sites in Settings → Privacy → Fingerprint exceptions (also a switch in the site information; it reloads the page). It needs document-start scripts; on a WebView without them the switch is disabled.
- *(0.3)* **Lock private tabs** (Settings → Privacy, needs a screen lock): after the app was away (every time, or after 1 / 5 / 15 minutes) private tabs ask for your fingerprint, face or screen lock. The lock also covers a private Glance, a private video in the floating window and picture in picture (it is paused there); the tab grid blanks private tabs. "Hide private tabs in Recents" blocks screenshots, screen recording and the Recents preview while a private page is on screen.
- *(0.3)* **Old WebViews without profiles:** private tabs share cookies and site storage with normal tabs there. The app says so once per private session and can delete all cookies and site data when the last private tab closes (off by default, because it also signs you out in normal tabs).
- *(0.3)* **Clear data on exit** (Settings → Privacy): choose history, cookies, cache, site storage and/or open tabs. It runs when you leave on purpose: **Exit** in the menu, **Back** when only one tab is open and it has nothing left to go back to, or swiping the app away from **Recents** (while Android still keeps the app's watcher; long after leaving the app it may not see the swipe). Going to the home screen, or Android closing the app in the background, is not an exit. Clearing tabs keeps your workspaces. Private tabs, with their cookies and site storage, are always cleared on exit.

### Page cost and background throttling

- **Page cost** (menu palette → "Page cost", `monobrowser://cost`, or Settings → Tabs and gestures): what each open tab and each site costs in **battery, data and CPU**. A small label and bar on every card of the tab grid (with a "Cost" sort, most expensive first), a "Page cost" block in the Site information sheet, and a screen with the tabs, the top sites (today / 7 days) and what Android itself counts for the whole app.
- **These are estimates, not measurements.** Android WebView draws every tab in one shared renderer process, so the system cannot say what a single tab uses (and without root nothing else can). Each page therefore measures itself and reports to the app: data from the Resource Timing API (`transferSize`, frames report their own; cross-origin files without a `Timing-Allow-Origin` header have no size, so those that were not served from cache are counted with a typical size for their kind and the figure is marked "≈"), CPU from long tasks and long animation frames plus the number of timer wake-ups and animation frames, and playing video / audio. The battery figure is a rough model: CPU busy time x 0.035 mAh/s + data x 0.015 mAh/MB on Wi-Fi (0.15 on mobile data) + video 0.012 mAh/s, sound alone 0.004 mAh/s; CPU busy time = long tasks + 0.5 ms per timer wake-up + 2 ms per animation frame. Percentages are relative to the battery size Android reports (charge counter / level), or 4000 mAh when it does not. The screen, the radio's idle tail and the system are not included. The only real numbers are the app-wide network traffic and the CPU time of the app process (the renderer process is not in it).
- **Throttle greedy background tabs** (Settings → Tabs and gestures, on by default): a hidden tab that keeps the main thread busy (>= 8 %) or wakes up more than 15 times a second for 30 seconds gets its script timers slowed down (a timer callback runs at most once every 5 seconds) and a message says so, with "Don't slow". Never tabs on screen (also both panes of a split), tabs playing media, pinned or "Never sleep" tabs. A hidden page is already limited by the engine to about one timer a second, and network, workers and WebAssembly are out of reach, so this helps pages that poll or tick from script, not everything.
- **Private tabs** are measured in memory only and nothing about them is saved or named. Normal tabs add to small per-site totals kept for 30 days in `files/cost/site-cost.json` (host and numbers only). They are removed by Settings → Privacy → "Reset page cost data" and by "Clear browsing data" with history, and are not part of backups or sync. Settings → Tabs and gestures → "Measure page cost" turns the whole thing off.

### Look and feel

- Strictly black / white / grey and rectangular by default, light and dark, with optional flat colour themes from the desktop app.
- **Custom theme** (Settings → Appearance → Color theme → Custom), ported from the desktop's "Custom" theme:
  - the nine colours of the desktop (background, surface, surface 2, text, muted text, accent, text on accent, border, error) start from the theme you have selected; changing any of them makes a custom theme based on it, and the whole app follows live;
  - each colour has a `#rrggbb` field (`#rgb` also works) and a compact picker with flat hue / saturation / brightness sliders;
  - a live preview (tab, active tab, address field, heading, muted text with a border, accent, error), and a warning, never a block, when the text on the background, the text on the accent or the muted text has less than 4.5:1 contrast;
  - the colours are kept when you pick another theme; **Reset to default** returns to the default theme. They are part of the backup, in the desktop's format (`custom` with the same nine keys).
- **Rounded corners** (Settings → Appearance, off by default): dialogs, sheets, menus, tab cards, buttons, fields, the address bar and start page tiles get a corner radius matched to your phone's screen corners (the radius the system reports, Android 12+, scaled down for smaller elements; 16 dp for containers where the system reports none). Off keeps the strictly rectangular look.
- **Page theme** independent of the browser theme (for example a dark browser with light pages):
  - the global setting is system / light / dark, and each site can override it from the menu or the palette (applies to its subdomains too);
  - sites with a dark design use it, and sites without one can be darkened automatically (Android 13+).
- **Corners** that touch the phone's rounded screen corners follow them (concentric radius, Android 12+). Everything else stays square, unless **Rounded corners** is on.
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

### Internal pages

Typing **`monobrowser://<page>`** in the address bar opens one of the app's own screens instead of loading a page. Case and a trailing slash do not matter, and typing `monobrowser:` lists the pages (Enter opens the first match):

| Address | Opens |
| --- | --- |
| `monobrowser://settings` | Settings |
| `monobrowser://history` | History |
| `monobrowser://bookmarks` | Bookmarks |
| `monobrowser://downloads` | Downloads |
| `monobrowser://notes` | Notes |
| `monobrowser://reading-list` | Reading list |
| `monobrowser://new-tab` | A new tab (start page) |

`settings`, `history`, `downloads` and `new-tab` are the same names the desktop app uses. An address nobody knows (`monobrowser://foo`) shows a short message; it is never searched.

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
- **After installing:** Android closes the app while it replaces it and cannot start it again by itself (an app may not open a screen from the background). When the update was started in the app, a notification "MonoBrowser updated to X" appears; tap it to open the app. On Android 13+ the app asks for the notification permission when you tap **Update**; without it there is no notification and you open the app yourself.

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
  adblock/               filter lists, Rust engine (JNI), cosmetic filtering, scriptlets, redirects, exceptions
  media/                 media sessions (notification, Now Bar, watch), page media script, cover art
  download/              DownloadManager, blob: downloads, progress notification / Live Update / Now Bar
  reader/                reader extraction, read aloud, reading list
  ai/                    on-device AI: OnDeviceModel interface, prompts, chunking, session; ai/mlkit = Gemini Nano via ML Kit GenAI; ai/agent = the browsing agent (parser, tools, runner)
  sync/                  sync file (SAF), three-way merge, bookmark mapping
  handoff/               devices on the LAN: Noise channel, pairing, mDNS (NsdManager), tab handoff, co-browsing session; HandoffService is the process-wide facade
  data/                  bookmarks, history, session, top sites, workspaces
  backup/                full backup file (export, validation, merge / replace)
  userscripts/           userscript parser, match patterns, injection
  highlights/            highlight store, URL key, Markdown mirror, page script
  cost/                  page cost model, per-site totals, throttling policy and the measuring script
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
- **Tab muting** uses the WebView's own mute where available (`WebViewCompat.setAudioMuted`); older WebViews mute the page's `<audio>` / `<video>` elements by script, which does not cover Web Audio.
- **Clear data on exit from Recents** depends on a background watcher that Android stops some time after the app leaves the screen.
- **Userscripts:** no `GM_*` API beyond `GM_addStyle` / `GM_info`; on old WebViews without document-start scripts they run after the page has loaded.
- **Scriptlets and redirects:** `##+js(...)`, `$redirect=` and `$redirect-rule=` work with a bundled set of resources, not with uBlock Origin's: its resource files are GPLv3 and this app is Apache-2.0, and Brave's `adblock-resources` repository holds only Brave-specific scripts (17 of its 34 files are GPLv3 consent scripts). The bundle is original MonoBrowser code for the common scriptlet names (`abort-on-property-read` / `aopr`, `abort-on-property-write`, `abort-current-script` / `acs`, `set-constant`, `no-setTimeout-if`, `no-setInterval-if`, `no-requestAnimationFrame-if`, `prevent-addEventListener` / `aeld`, `remove-attr`, `remove-class`, `json-prune`, `window-open-defuser` / `nowoif`, `no-fetch-if`, `nowebrtc`), redirect stand-ins (`noop.js`, `noop.css`, `noop.html`, `noop.txt`, `noop.json`, `1x1.gif`, `2x2.png`, `3x2.png`, `32x32.png`, `noop-0.1s.mp3`, `noop-1s.mp4`, Google Analytics, Tag Manager, Publisher Tag and AdSense) and four MPL-2.0 / MIT / BSD scripts from Brave (`brave-disable-pageview-api`, `brave-video-bg-play`, `brave-video-bg-play-update`, `touch-fix`). Any other scriptlet name (`trusted-*`, `abort-on-stack-trace`, `remove-node-text`, ...) is ignored, a `$redirect` to an unknown resource just blocks the request, and a rule without a domain (`##+js(...)`) is not injected. Scriptlets run at document start in every frame through the page world's `eval`; on pages whose Content-Security-Policy forbids `eval` only the main frame gets them, slightly later, so the first page scripts may already have run.
- **AI on this device** needs a phone that Google lists for Gemini Nano with Android AICore. For the Prompt API (questions, summaries in Polish and other languages) that is, per Google's device list in December 2026, for example Pixel 9 and newer, Galaxy S25 / S26 and Z Fold7 / Flip7 and newer, recent OnePlus, OPPO, vivo, Xiaomi, POCO, realme, Honor, Motorola and iQOO flagships; other phones, emulators, phones with an unlocked bootloader and phones without Google Play services report it as unavailable and the entries stay hidden. AICore fetches its configuration after a phone's first start, so a supported phone can say "unavailable" for a few hours, and a missing model needs a one-time download (large; AICore decides the size) and some free storage. The Summarization API only knows English, Japanese and Korean (and is still a beta library); Polish summaries therefore come from the general Prompt API, whose quality in Polish Google does not document: expect mistakes, and the sheet says to check important facts. AICore limits each app's requests (busy / battery quota errors are shown with a "try again") and refuses work while the app is not on screen. Google's ML Kit libraries bring their own data-transport / logging components and an init provider that starts with the app: MonoBrowser never gives them page text (inference happens inside AICore), but whether they send usage statistics of their own, and their effect on start-up time, have not been checked on a device. Nothing here has been tried on a real phone yet.
- **Site identities:** an identity costs one more engine profile (memory, disk); expect 2 – 10 MB each plus the site's own storage. Single sign-on across unrelated domains (a company login page on another domain, "Sign in with ..." flows) signs you out unless the sites are linked; pop-up logins keep working because the pop-up stays on the opener's profile. Back / forward segments across identities are kept in memory only and are lost with the process. Turning the setting on moves every open tab to the profile of its page, signed out: the data from before stays in the default profile and is not copied to the new ones. A POST to another site is sent from the current profile. The "plugins" list is not patched (empty in Android WebView). Fingerprint randomization cannot hide everything (fonts, timing, the user agent, the IP address) and, being a script, can be detected by a determined site; it can rarely break image editors, audio tools and canvas-based CAPTCHAs, which is what the per-site switch is for.
- **Devices (handoff, live sharing):** the phone receives only while the app process is alive (no foreground service). Both devices must be on the same network and the network must allow device-to-device traffic and multicast (guest Wi-Fi, \"client isolation\" and some VPNs block it; typing the code needs mDNS, the QR code carries the address). Not tried on two real devices yet; the pure parts (stores, records, QR round trip, menu rules, tab selection) have unit tests, the Wi-Fi and camera parts do not.
- **Private lock on Android 8–9** uses the system's own confirm screen; if the device offers none, private tabs stay locked and the lock pane points to the screen lock settings.

## License

Apache License 2.0 (see [LICENSE](LICENSE)). You may use, modify and redistribute the code, also commercially, as long as you keep the copyright notice and the [NOTICE](NOTICE) file and credit the original project in your documentation and in your app's credits / licences screen. Third-party components keep their own licences ([THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)).
