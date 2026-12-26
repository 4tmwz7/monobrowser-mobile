package com.voluene.monobrowser.download

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.voluene.monobrowser.util.DataUrl
import com.voluene.monobrowser.util.writeTextAtomically
import com.voluene.monobrowser.pdf.PdfActivity
import com.voluene.monobrowser.pdf.PdfLayout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

enum class DownloadStatus { PENDING, RUNNING, PAUSED, DONE, FAILED }

data class DownloadItem(
    val id: Long,
    val title: String,
    val status: DownloadStatus,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val mimeType: String?,
) {
    /** 0..100, or -1 when the size is unknown. */
    val percent: Int get() = if (totalBytes > 0) (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100) else -1
    /** Done by the app itself ([DownloadEngine]), so it can be paused; the system's DownloadManager cannot do that. */
    val isOwn: Boolean get() = id < 0
    val canPause: Boolean get() = isOwn && (status == DownloadStatus.PENDING || status == DownloadStatus.RUNNING)
    val canResume: Boolean get() = isOwn && (status == DownloadStatus.PAUSED || status == DownloadStatus.FAILED)
    val isActive: Boolean get() = status == DownloadStatus.PENDING || status == DownloadStatus.RUNNING || status == DownloadStatus.PAUSED
}

/**
 * The downloads this app started: those it does itself ([DownloadEngine], Android 10+; ids below zero) and those of the
 * system [DownloadManager] (older Android, and entries from before the engine).
 */
class DownloadRepository(context: Context) {
    private val context = context.applicationContext
    // Null when the Downloads system app is disabled (debloated ROMs): downloads then fail with a toast, not a crash.
    private val manager = this.context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
    private val engine: DownloadEngine? get() = (context as? com.voluene.monobrowser.MonoApp)?.downloadEngine
    private val idsFile = File(this.context.filesDir, "downloads.json")
    private val cacheKey = idsFile.absolutePath
    private val privateFile = File(this.context.filesDir, "downloads-private.json")
    private val names = DownloadNames()

    /**
     * Starts an http(s) download; returns (id, file name). [private] (started in a private tab) keeps it out of the home
     * screen widget; it is still listed on the Downloads screen, where it can be followed, opened and cancelled.
     */
    fun enqueue(
        url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, cookie: String?, referer: String?,
        private: Boolean = false,
        /** The `download` attribute of the link that was tapped. */
        hint: String? = null,
        /** The tab's WebView profile, asked for its cookies again after a restart. */
        profile: String? = null,
        /** The tab's cookies for an address, for as long as the app runs (redirects, a later resume). */
        cookies: ((String) -> String?)? = null,
    ): Pair<Long, String> {
        val name = names.resolve(url, contentDisposition, hint, mimeType)
        val fileName = name.name
        engine?.let { engine ->
            val started = engine.start(url, name, mimeType, userAgent, referer, private, profile, cookies) { id ->
                // Listed before anything of it can happen.
                if (private) markPrivate(id)
                addId(id)
            } ?: throw IllegalStateException("no file")
            return started.id to started.name
        }
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            // Progress is our notification (DownloadProgressService: Live Update / Now Bar on Android 16+); the system
            // only reports the result. Without notification permission the system shows the progress itself.
            .setNotificationVisibility(
                if (DownloadProgressService.ownNotification(context)) DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_ONLY_COMPLETION
                else DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        DownloadNames.concrete(mimeType)?.let(request::setMimeType)
        if (!cookie.isNullOrBlank()) request.addRequestHeader("Cookie", cookie)
        if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
        HttpResume.referer(referer, url)?.let { request.addRequestHeader("Referer", it) }
        val id = (manager ?: throw IllegalStateException("DownloadManager unavailable")).enqueue(request)
        if (private) markPrivate(id) // before it is listed: the widget never sees it unmarked
        addId(id)
        return id to fileName
    }

    /** Saves a `data:` URL into the public Downloads folder. Returns the file name, or null on failure. */
    fun saveDataUrl(url: String, suggestedName: String? = null): String? {
        val data = DataUrl.parse(url) ?: return null
        // `data:;base64,` names no type (it reads as text/plain).
        val declared = data.mimeType.takeUnless { url.drop("data:".length).startsWith(";base64", ignoreCase = true) }
        val head = data.bytes.copyOf(minOf(data.bytes.size, FileMagic.HEAD))
        val name = names.forData(suggestedName, "download-${System.currentTimeMillis()}", declared, head)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, names.typeFor(name, declared))
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("insert failed")
                runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(data.bytes) } }
                    // No empty file is left behind in Downloads.
                    .onFailure { runCatching { context.contentResolver.delete(uri, null, null) } }.getOrThrow()
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).also { it.mkdirs() }
                // MediaStore renames duplicates itself; the plain file API would overwrite them.
                var file = File(dir, name)
                var n = 1
                while (file.exists()) file = File(dir, DownloadNames.numbered(name, n++))
                file.writeBytes(data.bytes)
                return@runCatching file.name
            }
            name
        }.getOrNull()
    }

    fun items(): List<DownloadItem> = queryIds(readIds())

    /** Downloads started in private tabs (kept across restarts, like the list itself). */
    fun privateIds(): Set<Long> = synchronized(cacheLock) {
        runCatching { Json.decodeFromString(ListSerializer(Long.serializer()), privateFile.readText()) }.getOrDefault(emptyList()).toSet()
    }

    /** The last private tab is gone: its downloads ask for no cookies any more. */
    fun endPrivateSession() { engine?.forgetPrivateCookies() }

    private fun addId(id: Long) = synchronized(cacheLock) { writeIds(listOf(id) + readIds()) }

    private fun markPrivate(id: Long) = synchronized(cacheLock) {
        val ids = (listOf(id) + privateIds()).distinct().take(MAX_IDS)
        runCatching { writeTextAtomically(privateFile, Json.encodeToString(ListSerializer(Long.serializer()), ids)) }
    }

    /** Looks up a single tracked download without querying unrelated history entries. */
    fun item(id: Long): DownloadItem? = if (id in readIds()) queryIds(listOf(id)).firstOrNull() else null

    /** Monotonic counter bumped whenever the tracked download id list changes in this process. */
    fun idsVersion(): Long = synchronized(cacheLock) { idsCaches[cacheKey]?.version ?: 0L }

    /** The downloads [ids] in their order: the app's own from the engine, the others from the system DownloadManager. */
    fun queryIds(ids: List<Long>): List<DownloadItem> {
        val own = ids.filter { it < 0 }
        if (own.isEmpty()) return querySystem(ids)
        val byId = (querySystem(ids - own.toSet()) + own.mapNotNull { engine?.item(it) }).associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    private fun querySystem(ids: List<Long>): List<DownloadItem> {
        if (ids.isEmpty()) return emptyList()
        val byId = HashMap<Long, DownloadItem>(ids.size)
        val manager = manager ?: return emptyList()
        manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { c ->
            val idCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val titleCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
            val statusCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val doneCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val mimeCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                byId[id] = DownloadItem(
                    id = id,
                    title = c.getString(titleCol).orEmpty(),
                    status = when (c.getInt(statusCol)) {
                        DownloadManager.STATUS_PENDING -> DownloadStatus.PENDING
                        DownloadManager.STATUS_RUNNING -> DownloadStatus.RUNNING
                        DownloadManager.STATUS_PAUSED -> DownloadStatus.PAUSED
                        DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.DONE
                        else -> DownloadStatus.FAILED
                    },
                    downloadedBytes = c.getLong(doneCol),
                    totalBytes = c.getLong(totalCol),
                    mimeType = c.getString(mimeCol),
                )
            }
        }
        return ids.mapNotNull { byId[it] }
    }

    /** Only a download the app does itself ([DownloadItem.canPause]). */
    fun pause(id: Long) { engine?.pause(id) }

    fun resume(id: Long) { engine?.resume(id) }

    /** Own downloads that were running when the app was last closed go on; true when there were any. */
    fun resumeInterrupted(): Boolean = engine?.resumeInterrupted() == true

    /** Cancels a running download (its partial file is deleted) and drops it from the list. */
    fun cancel(id: Long) {
        if (id < 0) engine?.cancel(id) else manager?.remove(id)
        forget(id)
    }

    /** Removes the entry from the list; a finished file stays on disk. */
    fun forget(id: Long) {
        if (id < 0) engine?.forget(id)
        writeIds(readIds() - id)
    }

    fun forgetFinished() {
        val active = items().filter { it.isActive }.map { it.id }.toSet()
        val (kept, gone) = readIds().partition { it in active }
        gone.forEach { if (it < 0) engine?.forget(it) }
        writeIds(kept)
    }

    /** Intent that opens a finished download, or null when the file is gone. */
    fun openIntent(id: Long): Intent? {
        val (uri, mime) = finishedFile(id) ?: return null
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** What a tap on a finished download opens: the app's own viewer for a PDF, else [openIntent]. */
    fun viewIntent(id: Long): Intent? {
        if (finishedFile(id) == null) return null
        val item = item(id)
        return if (item != null && PdfLayout.isPdf(item.title, item.mimeType)) PdfActivity.intent(context, id) else openIntent(id)
    }

    /** The address one of the app's own downloads came from. */
    fun sourceUrl(id: Long): String? = engine?.get(id)?.url

    /** A finished download's file and type; null while it is not there (any more). */
    fun finishedFile(id: Long): Pair<Uri, String>? {
        if (id < 0) {
            val own = engine?.get(id)?.takeIf { it.status == DownloadStatus.DONE } ?: return null
            return if (engine?.fileExists(id) == true) Uri.parse(own.uri) to own.mimeType else null
        }
        val manager = manager ?: return null
        val uri = manager.getUriForDownloadedFile(id) ?: return null
        return uri to (manager.getMimeTypeForDownloadedFile(id) ?: "*/*")
    }

    /**
     * Share sheet for a finished download (blocking query: call off the main thread), or null when the file is gone. The
     * file goes as the system download provider's content:// URI with a read grant and the stored MIME type, so the
     * receiving app reads it without any storage permission.
     */
    fun shareIntent(id: Long, chooserTitle: String): Intent? {
        if (id < 0) return finishedFile(id)?.let { (uri, mime) -> sendIntent(uri, mime, chooserTitle) }
        val manager = manager ?: return null
        // Android 10+: the file's MediaStore.Downloads entry (ours, readable by us), which other apps can read through
        // the grant; the download provider's own URI may refuse readers other than the app that downloaded it.
        val uri = mediaStoreUri(manager, id) ?: manager.getUriForDownloadedFile(id) ?: return null
        val mime = manager.getMimeTypeForDownloadedFile(id)?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        return sendIntent(uri, mime, chooserTitle)
    }

    private fun sendIntent(uri: Uri, mime: String, chooserTitle: String): Intent {
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // ClipData carries the grant through the chooser to the app that is picked.
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        return Intent.createChooser(send, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** The MediaStore URI DownloadManager recorded for [id] (API 29+), when this app can open it; else null. */
    private fun mediaStoreUri(manager: DownloadManager, id: Long): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val raw = runCatching {
            manager.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                val col = c.getColumnIndex(DownloadManager.COLUMN_MEDIAPROVIDER_URI)
                if (col >= 0 && c.moveToFirst()) c.getString(col) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull()?.takeIf { it.scheme == "content" && it.authority == MediaStore.AUTHORITY } ?: return null
        // Only a URI this app can read can be granted on.
        val readable = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { true } == true }.getOrDefault(false)
        return uri.takeIf { readable }
    }

    private fun readIds(): List<Long> = synchronized(cacheLock) {
        val exists = idsFile.exists()
        val mtime = if (exists) idsFile.lastModified() else -1L
        val length = if (exists) idsFile.length() else -1L
        val cached = idsCaches[cacheKey]
        if (cached != null && cached.mtime == mtime && cached.length == length) return cached.ids
        val decoded = if (!exists) emptyList() else runCatching {
            Json.decodeFromString(ListSerializer(Long.serializer()), idsFile.readText())
        }.getOrDefault(emptyList())
        idsCaches[cacheKey] = IdsCache(mtime, length, decoded, nextVersion++)
        decoded
    }

    private fun writeIds(ids: List<Long>) = synchronized(cacheLock) {
        val trimmed = ids.distinct().take(MAX_IDS)
        val ok = runCatching { writeTextAtomically(idsFile, Json.encodeToString(ListSerializer(Long.serializer()), trimmed)) }.isSuccess
        com.voluene.monobrowser.widget.WidgetUpdates.refresh(context, com.voluene.monobrowser.widget.WidgetKind.DOWNLOADS)
        if (ok) {
            idsCaches[cacheKey] = IdsCache(idsFile.lastModified(), idsFile.length(), trimmed, nextVersion++)
        } else {
            idsCaches.remove(cacheKey)
        }
    }

    private companion object {
        const val MAX_IDS = 200
        class IdsCache(val mtime: Long, val length: Long, val ids: List<Long>, val version: Long)
        val cacheLock = Any()
        val idsCaches = HashMap<String, IdsCache>()
        var nextVersion = 1L
    }
}
