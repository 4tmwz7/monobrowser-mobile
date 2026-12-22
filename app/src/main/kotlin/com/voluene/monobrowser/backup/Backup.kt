package com.voluene.monobrowser.backup

import com.voluene.monobrowser.data.BookmarkCodec
import com.voluene.monobrowser.data.BookmarkData
import com.voluene.monobrowser.data.PersistedTab
import com.voluene.monobrowser.data.SessionCodec
import com.voluene.monobrowser.data.SessionData
import com.voluene.monobrowser.data.Workspace
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.highlights.HighlightCodec
import com.voluene.monobrowser.highlights.HighlightData
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.settings.SettingsCodec
import com.voluene.monobrowser.settings.SiteZoom
import com.voluene.monobrowser.settings.SiteZoomData
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

@Serializable
data class BackupVisit(val url: String, val title: String = "", val visitedAt: Long)

@Serializable
data class BackupUserscript(val source: String, val enabled: Boolean = true)

/**
 * A full backup (Settings → Sync and backup → Export): one JSON file. Every section is optional (an older or partial
 * file restores what it has). Sections are stored in their own on-disk formats (settings, session, bookmarks, site
 * zoom), so the existing codecs validate them on import. Never contains private tabs or private-only state.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val createdAt: Long = 0,
    val appVersion: String = "",
    val settings: JsonElement? = null,
    /** Workspaces, tabs (URL, title, pinned, workspace) and archived tabs; never WebView state. */
    val session: JsonElement? = null,
    val bookmarks: JsonElement? = null,
    /** Null = the user left history out. */
    val history: List<BackupVisit>? = null,
    /** Note id -> Markdown text. */
    val notes: Map<String, String>? = null,
    val adblockExceptions: List<String>? = null,
    /** Host -> "light" / "dark". */
    val siteThemes: Map<String, String>? = null,
    val siteZoom: JsonElement? = null,
    val userscripts: List<BackupUserscript>? = null,
    /** The user's own adblock rules (custom list URLs are part of [settings]). */
    val adblockUserRules: String? = null,
    /** Highlights of pages, in the format of `highlights.json` (the Markdown notes mirroring them are part of [notes]). */
    val highlights: JsonElement? = null,
) {
    companion object {
        const val FORMAT = "monobrowser-mobile-backup"
        const val VERSION = 1
    }
}

/** What an import found, already validated by each section's codec. Null fields = not in the file. */
data class BackupContent(
    val createdAt: Long,
    val settings: AppSettings?,
    val session: SessionData?,
    val bookmarks: BookmarkData?,
    val history: List<BackupVisit>?,
    val notes: Map<String, String>?,
    val adblockExceptions: List<String>?,
    val siteThemes: Map<String, String>?,
    val siteZoom: SiteZoomData?,
    val userscripts: List<BackupUserscript>?,
    val adblockUserRules: String?,
    val highlights: HighlightData? = null,
)

sealed interface BackupRead {
    data class Ok(val content: BackupContent) : BackupRead
    /** Not a backup of this app (or not JSON at all). */
    data object NotABackup : BackupRead
    /** Made by a newer version of the app (unknown schema version). */
    data class TooNew(val version: Int) : BackupRead
}

/** Encoding, validation and the merge rules of backups. Pure, unit-tested. */
object BackupCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    const val MAX_HISTORY = 20_000
    const val MAX_NOTES = 5_000
    const val MAX_USERSCRIPTS = 200
    const val MAX_ADBLOCK_EXCEPTIONS = 5_000
    const val MAX_SITE_THEMES = 5_000
    const val MAX_BOOKMARKS = 50_000
    const val MAX_BOOKMARK_FOLDERS = 5_000

    /** Largest backup file read (bytes); real backups are a few MB, notes and history included. */
    const val MAX_FILE_BYTES = 24L * 1024 * 1024

    fun encode(file: BackupFile): String = json.encodeToString(BackupFile.serializer(), file)

    /**
     * The backup as the UTF-8 bytes of the file, or null when it would be larger than [maxBytes]: [read] refuses such a
     * file, so export must never write one (the same limit, counted the same way). Streams into one byte buffer of at
     * most [maxBytes] (no whole-file String first).
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun encodeLimited(file: BackupFile, maxBytes: Long = MAX_FILE_BYTES): ByteArray? {
        val out = LimitedOutputStream(maxBytes)
        return try {
            json.encodeToStream(BackupFile.serializer(), file, out)
            out.flush()
            out.toByteArray()
        } catch (e: Exception) {
            if (out.overflowed) null else throw e
        }
    }

    /** Settings as they go into a backup: the sync file (a permission of this device) and the start image are left out. */
    fun exportSettings(s: AppSettings): JsonElement =
        json.parseToJsonElement(SettingsCodec.encode(s.copy(syncUri = "", startBackground = 0)))

    /** Split views are a layout of this device's tab ids; an import gives tabs new ids, so they are not part of a backup. */
    fun exportSession(s: SessionData): JsonElement =
        json.parseToJsonElement(SessionCodec.encode(s.copy(tabs = s.tabs.filterNot { it.isPrivate }, recentlyClosed = emptyList(), splitByWorkspace = emptyMap())))

    fun exportBookmarks(b: BookmarkData): JsonElement = json.parseToJsonElement(BookmarkCodec.encode(b))

    fun exportSiteZoom(z: SiteZoomData): JsonElement = json.parseToJsonElement(SiteZoom.encode(z))

    /** Highlights of normal tabs only (private ones never leave memory, so they are not in the store). */
    fun exportHighlights(h: HighlightData): JsonElement = json.parseToJsonElement(HighlightCodec.encode(h))

    fun read(text: String): BackupRead =
        read(runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull())

    /**
     * Reads a backup straight from [input] (no copy of the whole file as bytes and text first); more than
     * [MAX_FILE_BYTES] is not a backup.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun read(input: java.io.InputStream, maxBytes: Long = MAX_FILE_BYTES): BackupRead {
        val root = runCatching {
            json.decodeFromStream(JsonElement.serializer(), LimitedInputStream(input, maxBytes)).jsonObject
        }.getOrNull()
        return read(root)
    }

    private fun read(root: JsonObject?): BackupRead {
        root ?: return BackupRead.NotABackup
        if (runCatching { root["format"]?.jsonPrimitive?.content }.getOrNull() != BackupFile.FORMAT) return BackupRead.NotABackup
        val version = runCatching { root["version"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: return BackupRead.NotABackup
        if (version <= 0) return BackupRead.NotABackup
        if (version > BackupFile.VERSION) return BackupRead.TooNew(version)
        val file = runCatching { json.decodeFromJsonElement(BackupFile.serializer(), root) }.getOrNull() ?: return BackupRead.NotABackup
        fun section(e: JsonElement?) = (e as? JsonObject)?.toString()
        return BackupRead.Ok(
            BackupContent(
                createdAt = file.createdAt,
                settings = section(file.settings)?.let(SettingsCodec::decode),
                session = section(file.session)?.let(SessionCodec::decode)?.let { s -> s.copy(tabs = s.tabs.filterNot { it.isPrivate }) },
                bookmarks = section(file.bookmarks)?.let(BookmarkCodec::decode)?.let { b ->
                    BookmarkCodec.sanitize(
                        b.copy(
                            folders = b.folders.take(MAX_BOOKMARK_FOLDERS),
                            bookmarks = b.bookmarks.filter { isHttp(it.url) && it.url.length <= 4096 }.take(MAX_BOOKMARKS),
                        ),
                    )
                },
                history = file.history?.filter { isHttp(it.url) && it.url.length <= 4096 && it.visitedAt > 0 }
                    ?.map { it.copy(title = it.title.take(300)) }?.take(MAX_HISTORY),
                notes = file.notes?.filter { (id, text) -> NOTE_ID.matches(id) && text.length <= MAX_IMPORT_NOTE_CHARS }?.entries?.take(MAX_NOTES)
                    ?.associate { it.key to it.value },
                adblockExceptions = file.adblockExceptions?.asSequence()?.mapNotNull { com.voluene.monobrowser.adblock.HostUtils.normalizeHost(it) }
                    ?.distinct()?.take(MAX_ADBLOCK_EXCEPTIONS)?.toList(),
                siteThemes = file.siteThemes?.entries?.asSequence()?.filter { (host, theme) ->
                    com.voluene.monobrowser.adblock.HostUtils.normalizeHost(host) == host && theme in setOf("light", "dark")
                }?.take(MAX_SITE_THEMES)?.associate { it.key to it.value },
                siteZoom = section(file.siteZoom)?.let(SiteZoom::decode),
                userscripts = file.userscripts?.filter { it.source.length <= com.voluene.monobrowser.userscripts.UserscriptParser.MAX_SOURCE_CHARS }
                    ?.take(MAX_USERSCRIPTS),
                adblockUserRules = file.adblockUserRules?.take(com.voluene.monobrowser.adblock.FilterListManager.MAX_USER_RULES_CHARS),
                highlights = section(file.highlights)?.let(HighlightCodec::decode),
            ),
        )
    }

    /**
     * Settings to use after an import: the backup's, except what belongs to this device (the sync file and its
     * permission, the start page image file, onboarding already done).
     */
    fun importedSettings(current: AppSettings, incoming: AppSettings): AppSettings =
        SettingsCodec.sanitize(incoming.copy(syncUri = current.syncUri, startBackground = current.startBackground, onboardingDone = true))

    /**
     * Workspaces and tabs after an import. [replace]: the backup's workspaces and tabs instead of ours. Merge: our
     * workspaces stay, the backup's other workspaces (by id) are added up to the limit, and its tabs are added unless
     * the same URL is already open in that workspace. Added tabs get new ids starting at [nextId] (they arrive asleep).
     * Returns the workspaces and the tabs to add (in order).
     */
    fun mergeSession(ours: List<Workspace>, ourTabs: List<PersistedTab>, theirs: SessionData, nextId: Long, replace: Boolean): Pair<List<Workspace>, List<PersistedTab>> {
        val workspaces = if (replace) theirs.workspaces else WorkspaceOps.normalize(ours + theirs.workspaces.filter { w -> ours.none { it.id == w.id } }.take(maxOf(0, WorkspaceOps.MAX_WORKSPACES - ours.size)))
        val known = workspaces.map { it.id }.toSet()
        var id = nextId
        val open = if (replace) emptySet() else ourTabs.map { it.workspaceId to it.url }.toSet()
        val added = theirs.tabs
            .filter { !it.isPrivate && it.url.isNotEmpty() && (it.workspaceId to it.url) !in open }
            .map { it.copy(id = id++, isPrivate = false, workspaceId = if (it.workspaceId in known) it.workspaceId else WorkspaceOps.MAIN_ID) }
            .take((SessionCodec.MAX_TABS - if (replace) 0 else ourTabs.size).coerceAtLeast(0))
        return workspaces to added
    }

    /** Visits of the backup that are not in [existing] (same URL and time). */
    fun newVisits(existing: Set<Pair<String, Long>>, incoming: List<BackupVisit>): List<BackupVisit> =
        incoming.filter { (it.url to it.visitedAt) !in existing }.distinctBy { it.url to it.visitedAt }

    /**
     * Notes to write on a merge: a note that is not here is written under its id; the same id with other text is kept
     * as a copy under a new id ([newId]); identical notes are skipped.
     */
    fun mergeNotes(existing: Map<String, String>, incoming: Map<String, String>, newId: () -> String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        incoming.forEach { (id, text) ->
            if (text.isBlank()) return@forEach
            when (existing[id]) {
                null -> out[id] = text
                text -> Unit
                else -> if (existing.values.none { it == text }) out[newId()] = text
            }
        }
        return out
    }

    /** User rules on a merge: ours, then each line of theirs that we do not have yet. */
    fun mergeRules(ours: String, theirs: String): String {
        val have = ours.lines().map { it.trim() }.toSet()
        val extra = theirs.lines().filter { it.isNotBlank() && it.trim() !in have }.distinct()
        return if (extra.isEmpty()) ours else (ours.trimEnd() + "\n" + extra.joinToString("\n")).trim() + "\n"
    }

    /** Collects at most [limit] bytes; past that it fails (and says so in [overflowed]). */
    private class LimitedOutputStream(private val limit: Long) : java.io.ByteArrayOutputStream() {
        var overflowed = false
            private set
        private fun check(extra: Int) {
            if (size().toLong() + extra > limit) {
                overflowed = true
                throw java.io.IOException("backup too large")
            }
        }
        override fun write(b: Int) { check(1); super.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { check(len); super.write(b, off, len) }
    }

    /** Stops reading past [limit] bytes (the parse then fails: not a backup). */
    private class LimitedInputStream(input: java.io.InputStream, private val limit: Long) : java.io.FilterInputStream(input) {
        private var count = 0L
        override fun read(): Int {
            val b = super.read()
            if (b >= 0 && ++count > limit) throw java.io.IOException("backup too large")
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                count += n
                if (count > limit) throw java.io.IOException("backup too large")
            }
            return n
        }
        override fun skip(n: Long): Long = super.skip(n).also { count += it }
    }

    private fun isHttp(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)

    private const val MAX_IMPORT_NOTE_CHARS = 2_000_000
    private val NOTE_ID = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
}
