package com.voluene.monobrowser.handoff

import android.app.Application
import android.os.Build
import android.util.Log
import com.voluene.monobrowser.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** What the browser tabs give the service (implemented by the tab layer; every call on the main thread). */
interface HandoffHost {
    /** Non-private http(s) tabs of every workspace (`ws` = the workspace's name), the active one marked. */
    fun listTabs(): List<TabSummary>

    /** The tab [tid] as a handoff tab WITHOUT form values; null for a private, internal or unknown tab. */
    suspend fun captureForPeer(tid: String): HandoffTab?

    /** Opens [tab] as a new normal tab of the current workspace and restores its page state once loaded. False when it cannot be opened. */
    fun openHandedOff(tab: HandoffTab): Boolean

    /** The workspace of the active tab (id, name), null when there is nothing shareable to name. */
    fun activeWorkspace(): Pair<String, String>?

    /** Tabs of an existing workspace for a session this device invited (null when it is gone). */
    fun cobrowseHost(workspaceId: String): CobrowseHost?

    /** A new workspace named [name] (switched to) and its tabs, for a session this device accepted; null when no workspace can be made. */
    fun createMirror(name: String): Pair<String, CobrowseHost>?

    fun workspaceExists(workspaceId: String): Boolean

    /** Calls [listener] (main thread) whenever tabs, their URLs/titles/order or the workspaces change; null stops. */
    fun observeChanges(listener: (() -> Unit)?)
}

/** An offer another device made ("<device> sends a tab"). */
data class IncomingOffer(val rid: String, val peerId: String, val deviceName: String, val tab: HandoffTab)

/** An invitation to a shared workspace. */
data class IncomingInvite(val sid: String, val peerId: String, val deviceName: String, val workspaceName: String)

/** The pairing window this device is showing (QR code and typed code). */
data class PairingUi(val uri: String, val code: String, val expiresAt: Long)

/** Scanner / typed-code side of a pairing in progress: the verification code to compare with the other screen. */
data class PairingProgress(val sas: String?, val deviceName: String?)

/** How a pairing ended (shown in the Devices page until dismissed). */
data class PairingOutcome(val ok: Boolean, val deviceName: String?, val message: String?)

/** The running co-browsing session. */
data class CobrowseUi(
    val sid: String,
    val peerId: String,
    val peerName: String,
    val workspaceId: String,
    /** This device mirrors the peer's view (it sent `cobrowse.follow`). */
    val following: Boolean,
    /** The peer follows this device. */
    val followedByPeer: Boolean,
)

data class HandoffUiState(
    val loaded: Boolean = false,
    val enabled: Boolean = false,
    val deviceName: String = "",
    /** Private key stored encrypted by the Android Keystore (false: in the app's private files). */
    val keystore: Boolean = false,
    val peers: List<PeerView> = emptyList(),
    val pairing: PairingUi? = null,
    /** A device wants to pair with the code this one shows: [PairRequest.sas] to compare, then accept or reject. */
    val pairRequest: PairRequest? = null,
    val pairingProgress: PairingProgress? = null,
    val pairingOutcome: PairingOutcome? = null,
    val session: CobrowseUi? = null,
    /** An invitation this device sent and waits for the answer to (the device's name). */
    val inviteSentTo: String? = null,
    val offers: List<IncomingOffer> = emptyList(),
    val invites: List<IncomingInvite> = emptyList(),
)

enum class OfferOutcome { OPENED, DISMISSED, ERROR, OFFLINE, TIMEOUT }

/** One-off notices for the UI (toasts). */
sealed interface HandoffEvent {
    data class OfferAnswered(val deviceName: String, val outcome: OfferOutcome) : HandoffEvent
    data class CobrowseStarted(val deviceName: String) : HandoffEvent
    data class CobrowseEnded(val deviceName: String, val byPeer: Boolean, val connectionLost: Boolean) : HandoffEvent
    data class InviteDeclined(val deviceName: String) : HandoffEvent
    data class InviteFailed(val deviceName: String) : HandoffEvent
}

/**
 * The feature as the app sees it, one per process (created lazily by MonoApp, outlives the ViewModel): the settings, the
 * [HandoffManager] (listener, pairing, connections - only while the feature is on), the observable [state] and the
 * requests the UI makes. The manager blocks and is multi-threaded: its calls run on Dispatchers.IO, its callbacks are queued
 * and handled on the main thread in order. The tabs are reached through [host] while a browser UI exists.
 */
class HandoffService(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val loadLock = Mutex()
    private var store: HandoffStore? = null
    private var core: HandoffManager? = null
    private var identityId: String = ""

    private val _state = MutableStateFlow(HandoffUiState(deviceName = defaultName()))
    val state: StateFlow<HandoffUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<HandoffEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<HandoffEvent> = _events.asSharedFlow()

    /** The browser's tabs; set by the tab layer while it exists. */
    @Volatile var host: HandoffHost? = null
        set(value) {
            field = value
            if (value == null) scope.launch { endSession(notifyPeer = true, byPeer = false, lost = false) }
        }

    /** The tab layer is going away: ends a session that works through [h] (a newer host may already have taken over). */
    fun detach(h: HandoffHost) {
        if (host === h) host = null
    }

    private val inbox = Channel<Pair<String, Message>>(Channel.UNLIMITED)
    private val senderLazy = lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "handoff-send").apply { isDaemon = true } } }
    private val sender get() = senderLazy.value
    private val pending = ConcurrentHashMap<String, Pair<String, CompletableDeferred<Message?>>>()
    @Volatile private var pairDecision: ((Boolean) -> Unit)? = null
    private var started = false
    private var appVisible = true
    private var suspended = false
    private var suspendJob: Job? = null

    // ---- start-up ----

    /**
     * Reads `handoff/settings.json` directly without touching AndroidKeyStore or spawning threads while the feature
     * is off (the default). Only constructs [KeystoreSecretBox] and [HandoffManager] when Handoff is enabled.
     */
    fun start() {
        if (started) return
        started = true
        scope.launch { consumeInbox() }
        scope.launch(Dispatchers.IO) {
            try {
                val settingsFile = File(File(app.filesDir, "handoff"), "settings.json")
                val text = runCatching { settingsFile.takeIf { it.isFile }?.readText() }.getOrNull()
                val settings = HandoffStore.SettingsCodec.decode(text, defaultName())
                _state.update { it.copy(loaded = true, enabled = false, deviceName = settings.deviceName) }
                if (settings.enabled) enableInternal(settings)
            } catch (e: Throwable) {
                Log.w(TAG, "start failed", e)
                _state.update { it.copy(loaded = true) }
            }
        }
    }

    /**
     * Suspends mDNS (`MulticastLock`), listening socket and 20 s peer keepalives shortly after the browser moves to
     * the background (unless a live co-browse session or pairing window is active), resuming when the user returns.
     */
    fun onAppVisible(visible: Boolean) {
        appVisible = visible
        suspendJob?.cancel()
        suspendJob = null
        if (visible) {
            if (suspended && _state.value.enabled) {
                suspended = false
                scope.launch(Dispatchers.IO) {
                    runCatching { core?.enable() }
                    refreshPeers()
                }
            }
        } else {
            scheduleBackgroundSuspend()
        }
    }

    private fun scheduleBackgroundSuspend() {
        if (appVisible || !_state.value.enabled || suspended) return
        suspendJob?.cancel()
        suspendJob = scope.launch {
            delay(BACKGROUND_SUSPEND_MS)
            if (appVisible || !_state.value.enabled || active != null || core?.pairingOpen == true || pairDecision != null) return@launch
            suspended = true
            withContext(Dispatchers.IO) { runCatching { core?.disable() } }
        }
    }

    private suspend fun loadStore(): HandoffStore = loadLock.withLock {
        store ?: run {
            val keystore = KeystoreSecretBox.create()
            val created = HandoffStore(File(app.filesDir, "handoff"), keystore ?: PlainSecretBox(), defaultName())
            _state.update { it.copy(keystore = keystore != null) }
            created.also { store = it }
        }
    }

    private suspend fun manager(): HandoffManager = loadLock.withLock {
        core ?: run {
            val s = store ?: error("store")
            val loaded = s.loadIdentity()
            if (loaded.regenerated) s.saveDevices(emptyList())
            val settings = s.loadSettings()
            identityId = loaded.identity.id
            HandoffManager(
                loaded.identity, "android", BuildConfig.VERSION_NAME, { _state.value.deviceName }, s.loadDevices(),
                { devices -> runCatching { s.saveDevices(devices) } },
                NsdDiscovery(app), ::localAddresses, settings.port ?: 0,
                onPortChosen = { port -> runCatching { s.saveSettings(s.loadSettings().copy(port = port)) } },
            ).also {
                it.addListener(listener)
                core = it
            }
        }
    }

    private suspend fun enableInternal(settings: HandoffSettings) {
        suspended = false
        suspendJob?.cancel()
        suspendJob = null
        loadStore()
        val m = manager()
        m.enable()
        _state.update { it.copy(loaded = true, enabled = true, deviceName = settings.deviceName) }
        refreshPeers()
    }

    // ---- settings ----

    suspend fun enable() = withContext(Dispatchers.IO) {
        val s = loadStore()
        val settings = s.loadSettings().copy(enabled = true, deviceName = _state.value.deviceName)
        s.saveSettings(settings)
        enableInternal(settings)
    }

    suspend fun disable() {
        suspended = false
        suspendJob?.cancel()
        suspendJob = null
        endSession(notifyPeer = true, byPeer = false, lost = false)
        withContext(Dispatchers.IO) {
            val s = loadStore()
            s.saveSettings(s.loadSettings().copy(enabled = false))
            core?.disable()
        }
        pairDecision?.invoke(false)
        pairDecision = null
        _state.update {
            it.copy(enabled = false, peers = emptyList(), pairing = null, pairRequest = null, pairingProgress = null, offers = emptyList(), invites = emptyList(), inviteSentTo = null)
        }
        pending.values.forEach { it.second.complete(null) }
        pending.clear()
    }

    suspend fun setDeviceName(name: String) {
        val clean = Pairing.sanitizeName(name, defaultName())
        _state.update { it.copy(deviceName = clean) }
        withContext(Dispatchers.IO) {
            val s = loadStore()
            s.saveSettings(s.loadSettings().copy(deviceName = clean))
        }
    }

    // ---- pairing ----

    /** Opens a pairing window and returns what to show. The window ends by itself after five minutes. */
    suspend fun startPairing(): PairingUi? = withContext(Dispatchers.IO) {
        val m = core?.takeIf { it.enabled } ?: return@withContext null
        val made = m.startPairing()
        val ui = PairingUi(made.toUri(), Pairing.formatCode(made.code), System.currentTimeMillis() + PAIRING_WINDOW_MS)
        _state.update { it.copy(pairing = ui, pairingOutcome = null) }
        ui
    }

    fun cancelPairing() {
        core?.cancelPairing()
        _state.update { it.copy(pairing = null) }
        if (!appVisible) scheduleBackgroundSuspend()
    }

    /** The user's answer to "<device> wants to pair" on the side that shows the code. */
    fun decidePairing(accept: Boolean) {
        val decide = pairDecision ?: return
        pairDecision = null
        _state.update { it.copy(pairRequest = null) }
        decide(accept)
    }

    fun dismissPairingOutcome() = _state.update { it.copy(pairingOutcome = null) }

    // The screens call these (fire and forget): the work belongs to the process, not to the page that asked, so leaving
    // the page cannot cancel a half-made switch or pairing. The result arrives in [state].

    fun setEnabled(on: Boolean) {
        scope.launch { if (on) enable() else disable() }
    }

    fun rename(name: String) {
        scope.launch { setDeviceName(name) }
    }

    fun openPairing() {
        scope.launch { startPairing() }
    }

    fun pairUri(text: String) {
        scope.launch { pairWithUri(text) }
    }

    fun pairCode(text: String) {
        scope.launch { pairWithCode(text) }
    }

    fun invite(peerId: String) {
        scope.launch {
            if (!inviteCobrowse(peerId)) _events.tryEmit(HandoffEvent.InviteFailed(nameOf(peerId)))
        }
    }

    /** Pairs with the device that showed [text] (the QR code's contents). Blocking work off the main thread. */
    suspend fun pairWithUri(text: String): PairingOutcome {
        val parsed = PairingOffer.parse(text) ?: return finishPairing(PairingOutcome(false, null, "bad-code"))
        return runPairing(parsed.name) { m, onSas -> m.pairWithOffer(parsed, onSas) }
    }

    /** Pairs with the device that currently shows [text] (a typed code); found through mDNS. */
    suspend fun pairWithCode(text: String): PairingOutcome {
        if (Pairing.normalizeCode(text) == null) return finishPairing(PairingOutcome(false, null, "bad-code"))
        return runPairing(null) { m, onSas -> m.pairWithCode(text, 8000, onSas) }
    }

    private suspend fun runPairing(name: String?, run: (HandoffManager, (String) -> Unit) -> PairedDevice): PairingOutcome {
        val m = core?.takeIf { it.enabled } ?: return finishPairing(PairingOutcome(false, null, "disabled"))
        _state.update { it.copy(pairingProgress = PairingProgress(null, name), pairingOutcome = null) }
        val outcome = withContext(Dispatchers.IO) {
            try {
                val device = run(m) { sas -> _state.update { s -> s.copy(pairingProgress = PairingProgress(sas, name)) } }
                PairingOutcome(true, device.name, null)
            } catch (e: Throwable) {
                PairingOutcome(false, name, e.message ?: e.javaClass.simpleName)
            }
        }
        return finishPairing(outcome)
    }

    private fun finishPairing(outcome: PairingOutcome): PairingOutcome {
        _state.update { it.copy(pairingProgress = null, pairingOutcome = outcome) }
        return outcome
    }

    fun renameDevice(id: String, name: String) {
        core?.renameDevice(id, name)
    }

    fun forgetDevice(id: String) {
        if (_state.value.session?.peerId == id) scope.launch { endSession(notifyPeer = true, byPeer = false, lost = false) }
        _state.update { s -> s.copy(offers = s.offers.filter { it.peerId != id }, invites = s.invites.filter { it.peerId != id }) }
        core?.forgetDevice(id)
        refreshPeers()
    }

    private fun refreshPeers() {
        val m = core ?: return
        _state.update { it.copy(peers = m.peers()) }
    }

    private fun nameOf(peerId: String): String = core?.pairedDevices()?.firstOrNull { it.id == peerId }?.name ?: "Device"

    // ---- manager callbacks (background threads) ----

    private val listener = object : HandoffListener {
        override fun onPeersChanged() = refreshPeers()

        override fun onStateChanged() {
            val m = core ?: return
            if (!m.pairingOpen) {
                _state.update { if (it.pairing != null) it.copy(pairing = null) else it }
                scope.launch { scheduleBackgroundSuspend() }
            }
        }

        override fun onMessage(peerId: String, message: Message) {
            inbox.trySend(peerId to message)
        }

        override fun onPeerDisconnected(peerId: String) {
            pending.entries.removeAll { (_, entry) -> (entry.first == peerId).also { if (it) entry.second.complete(null) } }
            scope.launch {
                if (_state.value.session?.peerId == peerId) endSession(notifyPeer = false, byPeer = false, lost = true)
                _state.update { s -> s.copy(offers = s.offers.filter { it.peerId != peerId }, invites = s.invites.filter { it.peerId != peerId }) }
                if (_state.value.inviteSentTo != null && invitePending?.peerId == peerId) clearInvite()
            }
        }

        override fun onPairRequest(request: PairRequest, decide: (Boolean) -> Unit) {
            if (pairDecision != null) { decide(false); return }
            pairDecision = decide
            _state.update { it.copy(pairRequest = request) }
        }

        override fun onPairDone(ok: Boolean, name: String) {
            pairDecision = null
            _state.update { it.copy(pairRequest = null, pairing = null, pairingOutcome = PairingOutcome(ok, name, null)) }
            scope.launch { scheduleBackgroundSuspend() }
        }
    }

    // ---- handling messages (main thread, in order) ----

    private suspend fun consumeInbox() {
        for ((peerId, message) in inbox) {
            try { handle(peerId, message) } catch (e: Throwable) { Log.w(TAG, "message failed", e) }
        }
    }

    private suspend fun handle(peerId: String, message: Message) {
        when (message) {
            is Message.TabsGet -> post(peerId, Message.Tabs(message.rid, host?.listTabs().orEmpty().take(Limits.TABS_LISTED)))
            is Message.HandoffPull -> {
                val tab = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { host?.captureForPeer(message.tid) }
                post(peerId, Message.HandoffTabMsg(message.rid, tab))
            }
            is Message.HandoffOffer -> onOffer(peerId, message)
            is Message.Tabs -> complete(peerId, message.rid, message)
            is Message.HandoffTabMsg -> complete(peerId, message.rid, message)
            is Message.HandoffResult -> complete(peerId, message.rid, message)
            is Message.CobrowseInvite -> onInvite(peerId, message)
            is Message.CobrowseAccept -> onAccept(peerId, message)
            is Message.CobrowseDecline -> {
                val invite = invitePending
                if (invite != null && invite.sid == message.sid && invite.peerId == peerId) {
                    clearInvite()
                    _events.tryEmit(HandoffEvent.InviteDeclined(nameOf(peerId)))
                }
            }
            is Message.CobrowseStop -> {
                val active = active
                if (active != null && active.sid == message.sid && active.peerId == peerId) endSession(notifyPeer = false, byPeer = true, lost = false)
                // An invitation that was withdrawn.
                _state.update { s -> s.copy(invites = s.invites.filterNot { it.sid == message.sid && it.peerId == peerId }) }
            }
            is Message.CobrowseSync -> routeSession(peerId, message.sid, message)
            is Message.CobrowseFollow -> { routeSession(peerId, message.sid, message); publishSession() }
            is Message.CobrowseView -> routeSession(peerId, message.sid, message)
            else -> Unit
        }
    }

    private fun routeSession(peerId: String, sid: String, message: Message) {
        val entry = active ?: return
        if (entry.sid == sid && entry.peerId == peerId) entry.session.onMessage(message)
    }

    private fun post(peerId: String, message: Message) {
        sender.execute { runCatching { core?.send(peerId, message) } }
    }

    private fun complete(peerId: String, rid: String, message: Message) {
        val entry = pending[rid] ?: return
        if (entry.first == peerId) entry.second.complete(message)
    }

    /** Sends the request [make] builds and waits for its answer (null: no connection, a closed one, or no answer in [timeoutMs]). */
    private suspend fun request(peerId: String, timeoutMs: Long, make: (String) -> Message): Message? {
        val m = core?.takeIf { it.enabled } ?: return null
        val connected = withContext(Dispatchers.IO) { runCatching { m.connect(peerId) }.isSuccess }
        if (!connected) return null
        val rid = HandoffCrypto.randomBytes(8).toHex()
        val answer = CompletableDeferred<Message?>()
        pending[rid] = peerId to answer
        try {
            val sent = withContext(Dispatchers.IO) { m.send(peerId, make(rid)) }
            if (!sent) return null
            return withTimeoutOrNull(timeoutMs) { answer.await() }
        } finally {
            pending.remove(rid)
        }
    }

    // ---- send a tab / continue from another device ----

    suspend fun sendTab(peerId: String, tab: HandoffTab): OfferOutcome {
        if (!HandoffCapture.isOpenable(tab)) return OfferOutcome.ERROR
        val m = core?.takeIf { it.enabled } ?: return OfferOutcome.OFFLINE
        val connected = withContext(Dispatchers.IO) { runCatching { m.connect(peerId) }.isSuccess }
        if (!connected) return OfferOutcome.OFFLINE
        val answer = request(peerId, OFFER_TIMEOUT_MS) { rid -> Message.HandoffOffer(rid, tab) } as? Message.HandoffResult
            ?: return OfferOutcome.TIMEOUT
        return when (answer.status) {
            "opened" -> OfferOutcome.OPENED
            "dismissed" -> OfferOutcome.DISMISSED
            else -> OfferOutcome.ERROR
        }
    }

    /** The tabs the peer has open (non-private, all workspaces); null when it cannot be reached. */
    suspend fun remoteTabs(peerId: String): List<TabSummary>? =
        (request(peerId, REQUEST_TIMEOUT_MS) { rid -> Message.TabsGet(rid) } as? Message.Tabs)?.tabs

    /** One of the peer's tabs (from [remoteTabs]) with its page state; null when it cannot be reached or the tab is gone. */
    suspend fun pull(peerId: String, tid: String): HandoffTab? =
        (request(peerId, REQUEST_TIMEOUT_MS) { rid -> Message.HandoffPull(rid, tid) } as? Message.HandoffTabMsg)?.tab

    private suspend fun onOffer(peerId: String, message: Message.HandoffOffer) {
        if (host == null || !HandoffCapture.isOpenable(message.tab)) {
            post(peerId, Message.HandoffResult(message.rid, "error"))
            return
        }
        val incoming = IncomingOffer(message.rid, peerId, nameOf(peerId), message.tab)
        _state.update { s -> s.copy(offers = (s.offers.filterNot { it.rid == message.rid } + incoming).takeLast(MAX_OFFERS)) }
        scope.launch {
            delay(OFFER_TTL_MS)
            if (_state.value.offers.any { it.rid == message.rid && it.peerId == peerId }) resolveOffer(message.rid, accept = false)
        }
    }

    /** The user's answer to a received tab: open it (a normal tab of the current workspace) or dismiss it. */
    fun resolveOffer(rid: String, accept: Boolean) {
        val offer = _state.value.offers.firstOrNull { it.rid == rid } ?: return
        _state.update { s -> s.copy(offers = s.offers.filterNot { it.rid == rid }) }
        val opened = accept && host?.openHandedOff(offer.tab) == true
        post(offer.peerId, Message.HandoffResult(rid, if (opened) "opened" else if (accept) "error" else "dismissed"))
    }

    // ---- live co-browsing ----

    private class ActiveSession(
        val sid: String,
        val peerId: String,
        val peerName: String,
        val workspaceId: String,
        val session: CobrowseSession,
    ) {
        var poll: Job? = null
        var debounce: Job? = null
    }

    private class PendingInvite(val sid: String, val peerId: String, val peerName: String, val workspaceId: String, val workspaceName: String)

    private var active: ActiveSession? = null
    private var invitePending: PendingInvite? = null

    /** Invites [peerId] to share the workspace of the active tab. False when there is nothing to share or a session / invitation exists. */
    suspend fun inviteCobrowse(peerId: String): Boolean {
        if (active != null || invitePending != null) return false
        val (workspaceId, workspaceName) = host?.activeWorkspace() ?: return false
        val m = core?.takeIf { it.enabled } ?: return false
        val connected = withContext(Dispatchers.IO) { runCatching { m.connect(peerId) }.isSuccess }
        if (!connected) return false
        val sid = HandoffCrypto.randomBytes(8).toHex()
        val invite = PendingInvite(sid, peerId, nameOf(peerId), workspaceId, workspaceName)
        invitePending = invite
        _state.update { it.copy(inviteSentTo = invite.peerName) }
        post(peerId, Message.CobrowseInvite(sid, Protocol.clean(workspaceName, Limits.WS_NAME)))
        scope.launch {
            delay(INVITE_TTL_MS)
            if (invitePending?.sid == sid) clearInvite()
        }
        return true
    }

    private fun clearInvite() {
        invitePending = null
        _state.update { it.copy(inviteSentTo = null) }
    }

    private suspend fun onInvite(peerId: String, message: Message.CobrowseInvite) {
        if (active != null || invitePending != null || host == null) {
            post(peerId, Message.CobrowseDecline(message.sid))
            return
        }
        val incoming = IncomingInvite(message.sid, peerId, nameOf(peerId), message.ws)
        _state.update { s -> s.copy(invites = (s.invites.filterNot { it.sid == message.sid } + incoming).takeLast(MAX_OFFERS)) }
        scope.launch {
            delay(INVITE_TTL_MS)
            if (_state.value.invites.any { it.sid == message.sid }) resolveInvite(message.sid, accept = false)
        }
    }

    /** The user's answer to "share a workspace live?": accepting creates a new workspace here that mirrors the peer's. */
    fun resolveInvite(sid: String, accept: Boolean) {
        val invite = _state.value.invites.firstOrNull { it.sid == sid } ?: return
        _state.update { s -> s.copy(invites = s.invites.filterNot { it.sid == sid }) }
        val h = host
        if (!accept || active != null || h == null) { post(invite.peerId, Message.CobrowseDecline(sid)); return }
        val mirrorName = HandoffNames.mirrorName(invite.workspaceName, invite.deviceName)
        val (workspaceId, cobrowseHost) = h.createMirror(mirrorName) ?: run { post(invite.peerId, Message.CobrowseDecline(sid)); return }
        startSession(sid, invite.peerId, invite.deviceName, workspaceId, cobrowseHost, inviter = false)
        post(invite.peerId, Message.CobrowseAccept(sid))
        active?.session?.startAsAcceptor()
    }

    private fun onAccept(peerId: String, message: Message.CobrowseAccept) {
        val invite = invitePending ?: return
        if (invite.sid != message.sid || invite.peerId != peerId || active != null) return
        clearInvite()
        val cobrowseHost = host?.cobrowseHost(invite.workspaceId)
        if (cobrowseHost == null) { post(peerId, Message.CobrowseStop(invite.sid)); return }
        startSession(invite.sid, peerId, invite.peerName, invite.workspaceId, cobrowseHost, inviter = true)
        active?.session?.startAsInviter()
    }

    private fun startSession(sid: String, peerId: String, peerName: String, workspaceId: String, cobrowseHost: CobrowseHost, inviter: Boolean) {
        val session = CobrowseSession(sid, identityId, cobrowseHost, { message -> post(peerId, message) })
        val entry = ActiveSession(sid, peerId, peerName, workspaceId, session)
        active = entry
        // Local changes (tabs opened, navigated, closed, reordered) are reported after a short pause; a follower is fed by a timer.
        host?.observeChanges {
            entry.debounce?.cancel()
            entry.debounce = scope.launch {
                delay(CHANGE_DEBOUNCE_MS)
                if (active !== entry) return@launch
                if (host?.workspaceExists(workspaceId) != true) { endSession(notifyPeer = true, byPeer = false, lost = false); return@launch }
                session.onLocalChange()
            }
        }
        entry.poll = scope.launch {
            while (isActive) {
                delay(POLL_MS)
                if (session.followedByPeer) session.pollView()
            }
        }
        publishSession()
        _events.tryEmit(HandoffEvent.CobrowseStarted(peerName))
    }

    private fun publishSession() {
        val entry = active
        _state.update {
            it.copy(
                session = entry?.let { a ->
                    CobrowseUi(a.sid, a.peerId, a.peerName, a.workspaceId, a.session.following, a.session.followedByPeer)
                },
            )
        }
    }

    /** "Follow <device>": mirror the peer's active tab and scroll position. */
    fun setFollowing(on: Boolean) {
        val entry = active ?: return
        entry.session.setFollowing(on)
        publishSession()
    }

    /** Stops the shared workspace on both sides (the tabs stay). */
    fun stopCobrowse() {
        scope.launch { endSession(notifyPeer = true, byPeer = false, lost = false) }
    }

    private suspend fun endSession(notifyPeer: Boolean, byPeer: Boolean, lost: Boolean) {
        // An invitation still waiting for its answer goes the same way (withdrawn when the user or the tabs ended it).
        invitePending?.let { invite ->
            if (notifyPeer) post(invite.peerId, Message.CobrowseStop(invite.sid))
            clearInvite()
        }
        val entry = active
        if (entry == null) return
        active = null
        entry.session.stop()
        entry.poll?.cancel()
        entry.debounce?.cancel()
        host?.observeChanges(null)
        if (notifyPeer) post(entry.peerId, Message.CobrowseStop(entry.sid))
        publishSession()
        _events.tryEmit(HandoffEvent.CobrowseEnded(entry.peerName, byPeer, lost))
        if (!appVisible) scheduleBackgroundSuspend()
    }

    // ---- addresses ----

    /** This phone's addresses on its networks, for the QR code (loopback / link-local / mobile data interfaces left out). */
    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && MOBILE_INTERFACE.none { prefix -> it.name.startsWith(prefix) } }
            .flatMap { it.inetAddresses.toList() }
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .filter(Pairing::isUsableAddress)
            .distinct()
            .sortedBy { if (it.contains(':')) 1 else 0 }
    }.getOrDefault(emptyList())

    private fun defaultName(): String = Pairing.sanitizeName(Build.MODEL, "Android")

    private companion object {
        const val TAG = "MonoHandoff"
        const val PAIRING_WINDOW_MS = 5 * 60_000L
        const val REQUEST_TIMEOUT_MS = 8_000L
        const val OFFER_TIMEOUT_MS = 90_000L
        const val OFFER_TTL_MS = 120_000L
        const val INVITE_TTL_MS = 60_000L
        const val CAPTURE_TIMEOUT_MS = 3_000L
        const val CHANGE_DEBOUNCE_MS = 250L
        const val POLL_MS = 600L
        const val BACKGROUND_SUSPEND_MS = 45_000L
        const val MAX_OFFERS = 8
        val MOBILE_INTERFACE = listOf("rmnet", "ccmni", "pdp", "tun", "dummy")
    }
}

/** Names the feature builds. */
object HandoffNames {
    /** "<workspace> · <device>" for the workspace that mirrors a peer's, within the workspace name limit. */
    fun mirrorName(workspaceName: String, deviceName: String): String {
        val limit = 40
        val suffix = " · " + deviceName.trim()
        val base = workspaceName.trim().ifEmpty { "Space" }
        val room = limit - suffix.length
        return if (room >= 4) base.take(room).trim() + suffix else (base + suffix).take(limit).trim()
    }
}
