package com.voluene.monobrowser.notes

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/** An import went over one of the limits of [ImportReader]; nothing of it should be imported. */
class ImportLimitException(message: String) : IOException(message)

/**
 * Reads the files picked for one import: `.md` / `.txt` files and ZIP archives of them. All limits are shared by every
 * file of the import, and they count what is actually decompressed - also of entries that are skipped - so a ZIP bomb
 * (or a huge number of entries) stops at [maxTotalBytes] / [maxEntries] with an [ImportLimitException].
 *
 * Files that cannot become a note (too large, not text) are counted in [skipped].
 */
class ImportReader(
    private val maxEntries: Int = MAX_ENTRIES,
    private val maxNotes: Int = MAX_NOTES,
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
    private val maxNoteBytes: Long = MAX_NOTE_BYTES,
) {
    private val result = ArrayList<ImportedNote>()
    val notes: List<ImportedNote> get() = result
    var skipped = 0
        private set

    private var entries = 0
    private var totalBytes = 0L
    private var noteBytes = 0L
    private val chunk = ByteArray(8192)

    /**
     * Notes of a ZIP: its `.md` / `.markdown` / `.txt` entries (directories, hidden and other files are ignored; only the
     * entry's base name is used). A damaged archive adds nothing and throws.
     */
    fun addZip(input: InputStream) {
        val notesBefore = result.size
        val skippedBefore = skipped
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    countEntry()
                    val file = entry.name.substringAfterLast('/').substringAfterLast('\\')
                    val ext = file.substringAfterLast('.', "").lowercase()
                    val wanted = !entry.isDirectory && !file.startsWith(".") && ext in NOTE_EXTENSIONS
                    // Every entry is read to its end here, through the counter: moving on to the next one would otherwise
                    // decompress the rest of it with no limit at all.
                    val bytes = readEntry(zip, if (wanted) MAX_FILE_BYTES else 0)
                    if (wanted) add(file.substringBeforeLast('.'), bytes)
                }
            }
        } catch (e: Exception) {
            while (result.size > notesBefore) result.removeAt(result.lastIndex)
            skipped = skippedBefore
            throw e
        }
    }

    /** One file as a note (a `.md` / `.txt` picked on its own). */
    fun addFile(name: String, input: InputStream) {
        countEntry()
        // Not an archive: there is nothing to drain, reading stops at the first byte over the limit.
        val out = ByteArrayOutputStream()
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            if (out.size() + n > MAX_FILE_BYTES) { skipped++; return }
            out.write(chunk, 0, n)
        }
        add(name.substringAfterLast('/').substringBeforeLast('.'), out.toByteArray())
    }

    private fun countEntry() {
        if (++entries > maxEntries) throw ImportLimitException("more than $maxEntries files")
    }

    /** Reads the whole current entry; returns its bytes, or null when there are more than [keep]. */
    private fun readEntry(input: InputStream, keep: Int): ByteArray? {
        var out: ByteArrayOutputStream? = ByteArrayOutputStream()
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            totalBytes += n
            if (totalBytes > maxTotalBytes) throw ImportLimitException("more than $maxTotalBytes bytes")
            val buffer = out ?: continue
            if (buffer.size() + n > keep) out = null else buffer.write(chunk, 0, n)
        }
        return out?.toByteArray()
    }

    private fun add(name: String, bytes: ByteArray?) {
        val note = bytes?.let { decode(name, it) }
        if (note == null) { skipped++; return }
        noteBytes += bytes.size
        if (noteBytes > maxNoteBytes || result.size >= maxNotes) throw ImportLimitException("too many notes")
        result.add(note)
    }

    /** Null when [bytes] are not text: the picker lets any file through, a picture picked by mistake is not a note. */
    private fun decode(name: String, bytes: ByteArray): ImportedNote? {
        fun startsWith(vararg bom: Int) = bytes.size >= bom.size && bom.indices.all { bytes[it] == bom[it].toByte() }
        val utf16 = when {
            startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE
            startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE
            else -> null
        }
        var lossy = false
        val text = if (utf16 != null) {
            String(bytes, 2, bytes.size - 2, utf16)
        } else {
            try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                lossy = true
                String(bytes, Charsets.UTF_8)
            }
        }
        if ('\u0000' in text) return null
        return ImportedNote(name, text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n'), lossy)
    }

    companion object {
        /** Files and ZIP entries looked at in one import. */
        const val MAX_ENTRIES = 10_000
        const val MAX_NOTES = 5_000
        /** A single note file; [NoteText.MAX_CHARS] characters fit comfortably. */
        const val MAX_FILE_BYTES = 1_000_000
        /** Everything decompressed, skipped entries included. */
        const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
        /** The note files kept (their texts are held in memory until the import is written). */
        const val MAX_NOTE_BYTES = 32L * 1024 * 1024
        private val NOTE_EXTENSIONS = setOf("md", "markdown", "txt")
    }
}
