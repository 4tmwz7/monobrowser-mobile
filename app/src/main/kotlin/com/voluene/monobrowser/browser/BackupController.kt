package com.voluene.monobrowser.browser

import android.net.Uri
import android.webkit.WebView
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.RustAdBlocker
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.data.BookmarkOps
import com.voluene.monobrowser.data.HistoryDb
import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.notes.NotesRepository
import com.voluene.monobrowser.notes.NotesStore
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SiteTheme
import com.voluene.monobrowser.settings.SiteThemes
import com.voluene.monobrowser.util.StateFile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Settings -> Sync and backup -> Backup": exports everything the user owns (settings, workspaces and tabs, bookmarks,
 * notes, site exceptions / themes / zoom, userscripts, adblock rules, optionally history) to one JSON file and imports
 * such a file again (merge or replace). The file format and the merge rules are [com.voluene.monobrowser.backup.BackupCodec];
 * this class only gathers the snapshots (main thread) and writes the stores (IO). Private tabs and private-only state are
 * never part of it. Tabs and workspaces are the facade's business: [snapshot] and [restoreSessionFromBackup].
 */
internal class BackupController(
    private val core: TabCore,
    private val monoApp: com.voluene.monobrowser.MonoApp,
    private val bookmarkFile: StateFile<BookmarkData>,
    private val zoomControl: ZoomController,
    private val siteThemes: SiteThemes,
    private val adBlocker: RustAdBlocker,
    private val userscripts: com.voluene.monobrowser.userscripts.UserscriptStore,
    private val notes: NotesRepository,
    private val highlightFile: StateFile<com.voluene.monobrowser.highlights.HighlightData>,
    private val updateSettings: ((AppSettings) -> AppSettings) -> Unit,
    private val snapshot: () -> SessionData,
    private val restoreSessionFromBackup: (SessionData, Boolean) -> Unit,
) {
    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()

    /**
     * Writes a full backup to [uri] (picked with the system "create document" dialog): settings, workspaces and tabs
     * (no WebView state), bookmarks, notes, site exceptions / themes / zoom, userscripts, adblock rules and lists, and
     * the history when [includeHistory]. Private tabs and private-only state are never included. Snapshots are taken
     * on the main thread, the reading and writing happens on IO.
     */
    fun exportBackup(uri: Uri, includeHistory: Boolean) {
        if (_backupBusy.value) return
        _backupBusy.value = true
        val app = core.app
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
        val settings = core.settings
        val session = snapshot()
        val bookmarks = bookmarkFile.value
        val zoom = zoomControl.stored
        val themes = siteThemes.state.value.mapValues { it.value.key }
        val exceptions = adBlocker.exceptions.list()
        val scripts = userscripts.export().map { (s, source) -> com.voluene.monobrowser.backup.BackupUserscript(source, s.enabled) }
        val notesRepo = notes
        val highlights = highlightFile.value
        val blocker = adBlocker
        // Process-lived: leaving the screen (or the Activity going away) does not cut the file off half-written.
        monoApp.backupScope.launch {
            var tooLarge = false
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val visits = if (includeHistory) {
                        // Its own connection: the manager's closes with it.
                        com.voluene.monobrowser.data.HistoryDb(app).use { db ->
                            db.search("", com.voluene.monobrowser.backup.BackupCodec.MAX_HISTORY)
                                .map { com.voluene.monobrowser.backup.BackupVisit(it.url, it.title, it.visitedAt) }
                        }
                    } else null
                    val file = com.voluene.monobrowser.backup.BackupFile(
                        createdAt = System.currentTimeMillis(), appVersion = version,
                        settings = com.voluene.monobrowser.backup.BackupCodec.exportSettings(settings),
                        session = com.voluene.monobrowser.backup.BackupCodec.exportSession(session),
                        bookmarks = com.voluene.monobrowser.backup.BackupCodec.exportBookmarks(bookmarks),
                        history = visits,
                        notes = notesRepo.snapshot(), // flushes pending edits first (here, on IO)
                        adblockExceptions = exceptions,
                        siteThemes = themes,
                        siteZoom = com.voluene.monobrowser.backup.BackupCodec.exportSiteZoom(zoom),
                        userscripts = scripts,
                        adblockUserRules = blocker.readUserRules(),
                        highlights = com.voluene.monobrowser.backup.BackupCodec.exportHighlights(highlights),
                    )
                    // Never a file the import would refuse: too large = nothing written, the empty document removed.
                    val bytes = com.voluene.monobrowser.backup.BackupCodec.encodeLimited(file)
                    if (bytes == null) {
                        tooLarge = true
                        runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
                        error("backup too large")
                    }
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("no stream")
                }.onFailure { android.util.Log.e(BROWSER_LOG_TAG, "backup export failed", it) }.isSuccess
            }
            _backupBusy.value = false
            when {
                ok -> core.toast(R.string.backup_exported)
                tooLarge -> core.toast(R.string.backup_too_large, (com.voluene.monobrowser.backup.BackupCodec.MAX_FILE_BYTES / (1024 * 1024)).toInt())
                else -> core.toast(R.string.backup_export_failed)
            }
        }
    }

    /**
     * Restores a backup from [uri]. [replace]: each section in the file replaces what is here; otherwise it is merged
     * (see [com.voluene.monobrowser.backup.BackupCodec]). Sections missing from the file are left alone. Nothing goes
     * into private state: private tabs stay as they are, private overlays are untouched. Runs on a process-lived scope;
     * the file is parsed and the stores are written on IO (one write per store).
     */
    fun importBackup(uri: Uri, replace: Boolean) {
        if (_backupBusy.value) return
        _backupBusy.value = true
        val app = core.app
        monoApp.backupScope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { com.voluene.monobrowser.backup.BackupCodec.read(it) }
                }.getOrNull()
            }
            val content = (read as? com.voluene.monobrowser.backup.BackupRead.Ok)?.content
            if (content == null) {
                _backupBusy.value = false
                return@launch core.toast(if (read is com.voluene.monobrowser.backup.BackupRead.TooNew) R.string.backup_too_new else R.string.backup_invalid)
            }
            val ok = runCatching { applyBackup(content, replace) }
                .onFailure { android.util.Log.e(BROWSER_LOG_TAG, "backup import failed", it) }.isSuccess
            _backupBusy.value = false
            core.toast(if (ok) R.string.backup_imported else R.string.backup_import_failed)
        }
    }

    /** [close] ran: the tabs of this manager are gone (a backup finishing later skips them). */
    @Volatile private var cleared = false

    fun close() {
        cleared = true
    }

    private suspend fun applyBackup(c: com.voluene.monobrowser.backup.BackupContent, replace: Boolean) {
        val codec = com.voluene.monobrowser.backup.BackupCodec
        val app = core.app
        // Small state files: changed on main, written by their own background lanes.
        c.settings?.let { incoming -> updateSettings { codec.importedSettings(it, incoming) } }
        c.bookmarks?.let { incoming ->
            bookmarkFile.update { ours ->
                if (replace) incoming else com.voluene.monobrowser.data.BookmarkOps.importInto(ours, com.voluene.monobrowser.data.BookmarkOps.toPortable(incoming), System.currentTimeMillis()).data
            }
        }
        if (!cleared) c.session?.let { restoreSessionFromBackup(it, replace) }
        c.siteZoom?.let { incoming -> zoomControl.importSiteZoom(incoming, replace) }
        c.highlights?.let { incoming -> highlightFile.update { ours -> com.voluene.monobrowser.highlights.HighlightOps.merge(ours, incoming, replace) } }
        val notesRepo = notes
        val themesStore = siteThemes
        val blocker = adBlocker
        val scriptStore = userscripts
        withContext(Dispatchers.IO) {
            c.siteThemes?.let { incoming ->
                themesStore.importAll(incoming.mapNotNull { (host, key) -> com.voluene.monobrowser.settings.SiteTheme.fromKey(key)?.let { host to it } }.toMap(), replace)
            }
            c.adblockExceptions?.let { incoming -> blocker.exceptions.importAll(incoming, replace) }
            c.userscripts?.let { incoming -> scriptStore.import(incoming.map { it.enabled to it.source }, replace) }
            c.history?.let { incoming ->
                com.voluene.monobrowser.data.HistoryDb(app).use { db ->
                    if (replace) db.clear()
                    val existing = if (replace) emptySet() else db.search("", codec.MAX_HISTORY).map { it.url to it.visitedAt }.toSet()
                    db.insertVisits(codec.newVisits(existing, incoming).map { Triple(it.url, it.title, it.visitedAt) })
                }
            }
            c.notes?.let { incoming ->
                val ours = notesRepo.snapshot()
                val next = if (replace) incoming else ours + codec.mergeNotes(ours, incoming) { com.voluene.monobrowser.notes.NotesStore(File(app.filesDir, "notes")).newId() }
                notesRepo.applySynced(next.filterValues { it.isNotBlank() })
            }
            c.adblockUserRules?.let { theirs ->
                blocker.writeUserRules(if (replace) theirs else codec.mergeRules(blocker.readUserRules(), theirs))
            }
        }
    }
}
