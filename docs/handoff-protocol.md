# MonoBrowser handoff protocol, version 1

Phone <-> desktop handoff and live co-browsing without an account and without a server.
This document is the single specification for both implementations (desktop: `src/main/handoff/*.ts`, Android:
`app/src/main/kotlin/com/voluene/monobrowser/handoff/*.kt`). The same file lives in both repositories.
Shared test vectors: `docs/handoff-test-vectors.json` (byte-identical in both repositories; Android keeps a second copy in
`app/src/test/resources/`). Both test suites verify against it; the Android suite also runs the real TypeScript channel
under `node` (`InteropTest`).

**Scope.** Local network only. There is no relay, rendezvous or cloud service: both devices must be on the same LAN
(or otherwise IP-reachable, e.g. a VPN) and the feature must be enabled on both. Nothing is ever sent to a third party.

## 1. Identity

* Every device has a long-term X25519 key pair (`s`, private 32 bytes / public 32 bytes), generated on first use.
* **Device id** = lowercase hex of the first 16 bytes of `SHA-256(public key)` (32 characters). The id is self-certifying:
  a claimed id is always checked against the key proven in the handshake.
* The device name is a free label (control characters stripped, max 48 characters) that the user may change; it is never
  trusted for authentication and is not advertised over mDNS.

## 2. Discovery (mDNS / DNS-SD)

* Service type `_monobrowser._tcp`, instance name `mb-<first 12 hex chars of the id>`.
* TXT records: `v=1`, `id=<32 hex>`, `pair=1` while a pairing window is open (else `pair=0`).
* A device publishes and browses only while handoff is enabled. Discovery results are hints: every connection is
  authenticated by the handshake. Addresses stored at pairing time are used as a fallback.
* Addresses that are loopback, link-local, multicast or unspecified are never advertised or used.

## 3. Transport and framing

TCP, any port (advertised in mDNS / the QR code; a device prefers its last port). A listening socket exists only while
the feature is enabled. All integers are big-endian.

* **Handshake frames**: `u16 length || body` (length 1..1024).
* **Transport frames** (after the handshake): `u32 length || ciphertext` (ciphertext = plaintext + 16-byte tag,
  max plaintext 1 MiB). Plaintext is one UTF-8 JSON object.
* First frame, initiator to responder: `body = version(1 byte, =1) || mode(1 byte) || Noise message 1`.
  `mode` 1 = session (paired devices), 2 = pairing.
* Limits: handshake must finish within 10 s; at most 8 unauthenticated sockets at once; a transport frame that fails
  authentication closes the connection; both sides send `ping` every 20 s and close after 60 s of silence.

## 4. Handshake and encryption

Noise framework (rev. 34) pattern **XX**, `Noise_XX_25519_AESGCM_SHA256` for sessions and `Noise_XXpsk3_25519_AESGCM_SHA256`
for pairing (the `psk` token is processed at the end of message 3). Details:

* DH X25519, cipher AES-256-GCM with nonce = 4 zero bytes || 64-bit big-endian counter, hash SHA-256, HKDF as in Noise
  (HMAC-SHA256). Prologue = ASCII `MonoBrowser-Handoff-v1` || mode byte. Payloads of the three handshake messages are empty.
* After `Split()` the initiator sends with the first key and receives with the second (responder the reverse). Each
  direction has its own counter; frames must be decrypted in order (a replayed, reordered or tampered frame fails).
* Transport frames are not limited to Noise's 65535 bytes (deliberate departure; one frame <= 1 MiB). No rekeying: a
  connection is expected to be short-lived relative to 2^64 messages.
* **Session mode (paired devices).** The initiator knows which device it wants and aborts right after message 2 if the
  responder's static key is not the stored key (before revealing its own key). The responder, after message 3, accepts
  only if the initiator's key is in its paired list. Unknown peers are disconnected without any application data.
* **Pairing mode.** `psk = HMAC-SHA256(key = "MonoBrowser-Handoff-v1 pairing psk", data = ASCII pairing code)` (the
  normalized 12-character code). The responder accepts a pairing handshake only while a pairing window is open
  (5 minutes, single use, closed after 3 failed handshakes). A wrong code makes message 3 fail to decrypt.
* **Short authentication string (SAS)**: `u32be(h[0..4]) mod 1000000` as `NNN NNN`, where `h` is the final Noise handshake
  hash. Both screens show it during pairing.

## 5. Pairing

1. Device A enables handoff and opens a pairing window: it generates a random 60-bit code (12 Crockford base32
   characters, e.g. `ABCD-EFGH-JKMN`, `I/L->1`, `O->0` on input) and shows
   * a QR code containing `monobrowser://pair?v=1&id=<id>&n=<name>&k=<base64url public key>&s=<code>&p=<port>&a=<addr,addr,...>`
     (query values percent-encoded; at most 4 addresses), and
   * the code as text (for typing on a device that cannot scan).
2. Device B scans the QR code (or types the code). With a QR code B dials A's addresses and requires A's key to equal `k`.
   With a typed code B browses mDNS for services with `pair=1` and tries each with the code (the pairing handshake itself
   authenticates A through the psk; the SAS adds a human check).
3. Both run the pairing handshake, then exchange `hello`. A shows "B wants to pair, verification code NNN NNN" and the user
   must confirm; A sends `pair.confirm {ok}` and closes. If `ok`, both store the other's public key and name (A learns B's
   key from the handshake, B learns A's). The pairing window is consumed whatever the outcome.
4. Later connections use session mode. Phone <-> phone pairing is identical (either device may show the QR code).

Paired devices can be renamed locally and forgotten at any time; forgetting closes the connection and the peer is refused
from then on (the peer's own list is unchanged until its user forgets us as well).

## 6. Connections between paired devices

* Either side may dial. The device with the **smaller id** dials automatically when it discovers the other (with
  exponential back-off 2 s .. 60 s); the other one may dial on demand (when the user acts). If two connections exist,
  the one initiated by the smaller id is kept.
* Immediately after the handshake both send `hello`; no other message is processed before the peer's `hello`
  (5 s timeout). A `hello` whose `v` differs from 1 closes the connection.

## 7. Messages

Each message is a JSON object with a string field `t`. Unknown `t` and unknown fields are ignored; malformed or
over-limit messages are dropped. Strings are sanitized (control characters replaced by spaces) and truncated; all URLs
that will be opened must be `http:` or `https:` with a non-empty host (max 8192 chars). Request ids (`rid`) match
`[0-9A-Za-z_-]{1,32}`; session ids (`sid`) and tab ids (`gid`) are 16 lowercase hex characters.

| `t` | fields | meaning |
|---|---|---|
| `hello` | `v` (int, =1), `name`, `platform` (`desktop`\|`android`), `app` (version), `caps` (strings: `tabs`,`handoff`,`cobrowse`) | first message from each side |
| `ping` / `pong` | `n` | keep-alive (handled by the channel) |
| `pair.confirm` | `ok` (bool) | pairing channel only: QR-side decision |
| `tabs.get` | `rid` | "Continue from": ask for the peer's open tabs |
| `tabs` | `rid`, `tabs`: `[{tid, url, title, ws, active}]` (max 200) | answer; only non-private http(s) tabs of all workspaces; `ws` = workspace name |
| `handoff.offer` | `rid`, `tab` | "Send tab": the receiver asks its user before opening |
| `handoff.result` | `rid`, `status` (`opened`\|`dismissed`\|`error`) | answer to an offer |
| `handoff.pull` | `rid`, `tid` | ask the peer to send tab `tid` (user chose it in "Continue from") |
| `handoff.tab` | `rid`, `tab` or `null` | answer to a pull (never contains form values); opened without a prompt on the requester |
| `cobrowse.invite` | `sid`, `ws` | offer to share a workspace live |
| `cobrowse.accept` / `cobrowse.decline` | `sid` | answer |
| `cobrowse.stop` | `sid` | either side ends the session |
| `cobrowse.sync` | `sid`, `tabs`: `[TabRecord]` (max 500) | shared tab state (full state or changed records) |
| `cobrowse.follow` | `sid`, `on` | sender asks the peer to report its view (sender "follows" the peer) |
| `cobrowse.view` | `sid`, `gid`, `fraction` (0..1) | leader's active shared tab and scroll position |

### 7.1 Handoff tab object

```
{ url, title, ws?,
  scroll?: { fraction: 0..1, anchor: { id, offset } | null },
  forms?:  [{ i, id|null, name|null, type, value?, checked? }]   // max 100, value <= 4096 chars
  media?:  [{ i, tag: "video"|"audio", src, t, d|null, paused }] // max 16 }
```

* Capture is done with page scripts (identical text on both platforms, see `page-scripts.ts` / `HandoffScripts.kt`).
  `scroll.anchor` is the id of the element crossing the top of the viewport and the pixel offset below its top.
* **Forms**: only enabled, writable, visible controls that are not `password`/`hidden`/`file`/button types, whose
  `autocomplete` is not `cc-*`/`current-password`/`new-password`/`one-time-code`, and whose name/id does not look
  sensitive (password, card number, cvv, otp, token, iban, ...). Empty values and unchecked boxes are skipped. The
  sender's user must confirm sending form values every time; receivers drop any `password`/`hidden`/`file` entry.
* **Media**: `currentTime` of `<video>/<audio>` elements that played for more than one second. Playback is never started.
* Restore runs after the page loaded, repeated at +0, +0.9 s and +2.8 s because pages build their DOM late; scroll is
  re-applied only if the user has not scrolled since; form fields that already have a value are not overwritten.
* **Private tabs are never offered, listed, pulled or shared**; the receiver always opens a normal (non-private) tab.

### 7.2 Co-browsing

The state is a CRDT of last-writer-wins registers, so concurrent edits converge without a coordinator.

`TabRecord = { gid, url, title, nav: Stamp, pos: number, posStamp: Stamp, del: bool, delStamp: Stamp }`,
`Stamp = { ts: integer >= 0, by: device id }`.

* Registers: `nav` (url + title together), `pos` (order key; tabs are shown sorted by `pos`, then `gid`), `del`
  (tombstone, only `false -> true`). Merge = per register keep the larger stamp, comparing `ts`, then `by` as a string.
  A tab navigated after being closed stays closed. Merging is commutative, associative and idempotent.
* Stamps come from a hybrid clock: `ts = max(wall clock ms, last ts seen/issued + 1)`.
* New tab: `pos` = last position + 1. Move: midpoint of the new neighbours (`before - 1`/`after + 1` at the ends); if the gap
  is below 4e-9 the whole list is renumbered 1..n with fresh stamps.
* Session: the inviter shares the workspace of its active tab; `cobrowse.invite` -> user accepts on the other device,
  which **creates a new workspace** "<name> . <device>" for the mirror (its own tabs are untouched) -> `cobrowse.accept`
  -> both send `cobrowse.sync` with their full state. Afterwards each side sends changed records only.
* Only shareable tabs take part (not private, not internal pages, http(s) only). A local tab that leaves the shared
  workspace, navigates to a non-shareable page or is closed becomes a tombstone. Applying a remote navigation is not
  echoed back while the page is still loading; once loading finished a different final URL (redirect) is reported.
* Either side can stop (`cobrowse.stop`); a lost connection also ends the session. Both screens show an indicator with a
  Stop button for the whole session. One session per device at a time.
* **Follow**: the follower sends `cobrowse.follow {on:true}`; the leader then polls its active shared tab and scroll
  fraction (about every 600 ms) and sends `cobrowse.view` when the tab changed or the fraction moved by more than 0.4 %.
  The follower activates that tab and scrolls to the same fraction.

## 8. Security model

* Mutual authentication with static keys, forward secrecy from the ephemeral keys, AEAD with ordered counters.
* Never accept unauthenticated peers: the responder tears down the socket unless the peer's key is paired (session) or
  the peer proved knowledge of the live one-time code (pairing). Nothing from the application layer is parsed before that.
* Pairing needs physical proximity to the screen (QR) or the typed code, is single-use, time-limited, rate-limited to
  3 failures, requires explicit confirmation with a SAS on the QR side, and refuses a QR whose key does not match the
  responder before revealing the scanner's key.
* A paired peer is trusted to open http(s) tabs only after the local user accepts each handoff, and to mirror tabs only
  inside a co-browsing session the user accepted (and can stop at any time). A paired peer can learn the URLs/titles of
  your non-private tabs (`tabs`) - pair only devices you control or trust.
* Private tabs and form values are excluded as described above. The private key never leaves the device (stored
  encrypted with the OS keystore where available).
* Not protected: traffic analysis on the LAN (peers, timing, sizes), denial of service by a LAN host (sockets are capped,
  handshake timeouts apply). The protocol is not independently audited; Noise XX/XXpsk3 are implemented from the
  specification and checked only against our own vectors (not against third-party Noise test vectors).

## 9. Versioning

* The wire version is the first byte of the first frame and `hello.v` (currently 1). A responder that does not know the
  version closes the connection. New optional fields and new message types may be added within version 1 (receivers ignore
  what they do not know; `caps` advertises features). Anything that changes framing, handshake or the meaning of an
  existing field requires version 2 and a new prologue string.
* Pairing URI `v=1` follows the same rule.

## 10. Test vectors (`handoff-test-vectors.json`)

`x25519`, `deviceIds`, `sha256`, `frames`, `pairing` (code normalization, psk, formatted code, QR URI), `noise`
(complete handshake for XX and XXpsk3 with fixed keys: three messages, handshake hash, SAS, two transport frames per
direction), `cobrowseMerge` (merge cases with expected change list and result) and `cobrowseLocal` (sequence of local
operations with the exact resulting records). Regenerate with `node scripts/gen-handoff-vectors.mjs` in the desktop
repository (needs `npm run build:main`) and copy the file to the Android repository.
