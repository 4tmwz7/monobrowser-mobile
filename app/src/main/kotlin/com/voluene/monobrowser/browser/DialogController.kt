package com.voluene.monobrowser.browser

import android.Manifest
import com.voluene.monobrowser.util.StateFile
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The dialogs a page asks for: JS alert / confirm / prompt, the "Open in app" question and the camera / microphone /
 * location prompts, queued as Compose state ([dialogs]); plus the per-origin permission decisions behind the prompts
 * (normal tabs: persisted in `site_permissions.json`, private tabs: memory only).
 */
internal class DialogController(private val core: TabCore) {
    private val _dialogs = MutableStateFlow<List<PageDialog>>(emptyList())
    val dialogs: StateFlow<List<PageDialog>> = _dialogs.asStateFlow()
    private var nextDialogId = 1L

    /** Normal-tab permission decisions survive restarts (`site_permissions.json`); private ones never touch disk. */
    private val sitePermissionFile = StateFile(
        File(core.app.filesDir, "site_permissions.json"), emptyMap<String, Boolean>(),
        { text -> runCatching { kotlinx.serialization.json.Json.decodeFromString<Map<String, Boolean>>(text) }.getOrNull() },
        { map -> kotlinx.serialization.json.Json.encodeToString(map) },
        core.scope,
        writeScope = (core.app as com.voluene.monobrowser.MonoApp).sessionScope,
        loadInBackground = true,
    )
    private val sitePermissions = SitePermissionStore(emptyMap()) { map -> sitePermissionFile.update { map } }
    private val privateSitePermissions = SitePermissionStore()

    init {
        core.scope.launch {
            val loaded = sitePermissionFile.state.drop(1).first()
            sitePermissions.seed(loaded)
        }
    }

    fun add(factory: (Long) -> PageDialog) {
        val dialog = factory(nextDialogId++)
        _dialogs.update { it + dialog }
    }

    fun remove(id: Long) {
        _dialogs.update { list -> list.filterNot { it.id == id } }
        // A queued prompt for something the user has just decided is answered by that decision.
        _dialogs.value.filterIsInstance<PageDialog.Permission>()
            .filter { storeFor(it.tabId).undecided(it.origin, it.wants).isEmpty() }
            .forEach { it.resolve(false) }
    }

    fun cancelFor(tabId: Long) {
        _dialogs.value.filter { it.tabId == tabId }.forEach { it.cancel() }
    }

    /** One "Open in app" question per tab at a time: the old one just disappears. */
    fun dropOpenInApp(tabId: Long) {
        _dialogs.update { list -> list.filterNot { it is PageDialog.OpenInApp && it.tabId == tabId } }
    }

    fun storeFor(tabId: Long) = if (core.isPrivate(tabId)) privateSitePermissions else sitePermissions

    /** The private session ended: its permission decisions go. */
    fun clearPrivate() = privateSitePermissions.clear()

    val permissionList: List<SitePermissionStore.Decision> get() = sitePermissions.decisionsList()

    fun forget(origin: String, permission: SitePermission) = sitePermissions.forget(origin, permission)

    fun resetAll() {
        sitePermissions.clear()
        privateSitePermissions.clear()
    }

    fun showAlert(tabId: Long, origin: String, message: String, onClose: () -> Unit) =
        add { id -> PageDialog.Alert(id, tabId, origin, message) { remove(id); onClose() } }

    fun showConfirm(tabId: Long, origin: String, message: String, onResult: (Boolean) -> Unit) =
        add { id -> PageDialog.Confirm(id, tabId, origin, message) { remove(id); onResult(it) } }

    fun showPrompt(tabId: Long, origin: String, message: String, default: String, onResult: (String?) -> Unit) =
        add { id -> PageDialog.Prompt(id, tabId, origin, message, default) { remove(id); onResult(it) } }

    fun requestSitePermissions(
        tabId: Long,
        origin: String,
        wanted: List<SitePermission>,
        onResult: (Set<SitePermission>) -> Unit,
    ) {
        val store = storeFor(tabId)
        val proceed = {
            val allowed = wanted.filter { store[origin, it] == true }
            if (allowed.isEmpty()) onResult(emptySet()) else requestRuntimePermissions(allowed, onResult)
        }
        val undecided = store.undecided(origin, wanted)
        if (undecided.isEmpty()) {
            proceed()
            return
        }
        add { id ->
            PageDialog.Permission(id, tabId, origin, undecided) { allow ->
                // Only still-undecided permissions are written, so a duplicate prompt cannot overwrite a decision.
                store.set(origin, store.undecided(origin, undecided), allow)
                remove(id)
                proceed()
            }
        }
    }

    private fun androidPermissions(permission: SitePermission): List<String> = when (permission) {
        SitePermission.CAMERA -> listOf(Manifest.permission.CAMERA)
        SitePermission.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
        SitePermission.LOCATION -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /** The user allowed the site; now the app itself needs the Android runtime permission. */
    private fun requestRuntimePermissions(allowed: List<SitePermission>, onResult: (Set<SitePermission>) -> Unit) {
        fun finish() = onResult(allowed.filter { p -> androidPermissions(p).any(core::isGranted) }.toSet())
        val missing = allowed.flatMap(::androidPermissions).distinct().filterNot(core::isGranted)
        val activityHost = core.host
        if (missing.isEmpty() || activityHost == null) finish() else activityHost.requestPermissions(missing) { finish() }
    }
}
