package com.voluene.monobrowser.notes

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Collator

/** How the note list is ordered (pinned notes always come first). */
enum class NoteSort {
    /** Most recently edited first (the default; what the list always did). */
    MODIFIED,
    /** Newest note first (by the creation time in the note's id; older ids fall back to the edit time). */
    CREATED,
    /** Alphabetical by title. */
    NAME,
}

/**
 * List preferences kept beside the note files (not in them, so the `.md` files stay what the desktop reads): the pinned
 * note ids and the sort order.
 */
@Serializable
data class NotesPrefs(
    val pinned: List<String> = emptyList(),
    @SerialName("sort") val sortName: String = NoteSort.MODIFIED.name,
) {
    val sort: NoteSort get() = NoteSort.entries.firstOrNull { it.name == sortName } ?: NoteSort.MODIFIED

    fun isPinned(id: String) = id in pinned
    fun withPinned(id: String, pinned: Boolean) =
        copy(pinned = if (pinned) (this.pinned.filterNot { it == id } + id) else this.pinned.filterNot { it == id })
    fun withSort(sort: NoteSort) = copy(sortName = sort.name)

    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Never throws: a damaged file means default preferences. */
        fun decode(text: String?): NotesPrefs =
            if (text.isNullOrBlank()) NotesPrefs() else runCatching { JSON.decodeFromString(serializer(), text) }.getOrDefault(NotesPrefs())
    }
}

/** Ordering of the note list. */
object NoteOrder {
    /** When the note was created: the time in an id made by [NotesStore.newId] (`n-<millis in base 36>-…`), else [NoteMeta.modified]. */
    fun createdAt(meta: NoteMeta): Long {
        val parts = meta.id.split('-')
        if (parts.size >= 2 && parts[0] == "n") {
            val millis = parts[1].toLongOrNull(36)
            // Plausible epoch milliseconds only (ids of the older format are not times).
            if (millis != null && millis in 1_000_000_000_000L..4_000_000_000_000L) return millis
        }
        return meta.modified
    }

    /** [notes] ordered by [sort], pinned ones first (each group in the sort order). */
    fun sorted(notes: List<NoteMeta>, sort: NoteSort, pinned: Collection<String>): List<NoteMeta> {
        val pins = pinned.toHashSet()
        val base = when (sort) {
            NoteSort.MODIFIED -> notes.sortedByDescending { it.modified }
            NoteSort.CREATED -> notes.sortedByDescending { createdAt(it) }
            NoteSort.NAME -> {
                // The locale's alphabet (ą after a, not after z), ignoring case.
                val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
                notes.sortedWith(compareBy<NoteMeta> { it.title.isBlank() }.then { a, b -> collator.compare(a.title, b.title) })
            }
        }
        val (first, rest) = base.partition { it.id in pins }
        return first + rest
    }
}
