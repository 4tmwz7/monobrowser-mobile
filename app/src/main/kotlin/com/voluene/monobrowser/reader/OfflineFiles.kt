package com.voluene.monobrowser.reader

/**
 * Names and cleanup of saved page copies: `filesDir/offline/<id>.mht`, id = [ReadingListCodec.idFor] of the reading
 * list entry's URL. A copy being written is `<id>.<nonce>.part.mht` until it is complete. Pure, unit-tested.
 */
object OfflineFiles {
    const val DIR = "offline"

    // Chromium picks the file type of a file:// address by its extension: it must stay .mht to render as an archive.
    private const val EXTENSION = ".mht"
    private const val PART_SUFFIX = ".part$EXTENSION"
    private val ID = Regex("^[0-9a-f]{24}$")

    fun isValidId(id: String): Boolean = ID.matches(id)

    /** The file of the finished copy of entry [id]; null for anything that is not an entry id (no path tricks). */
    fun name(id: String): String? = if (isValidId(id)) "$id$EXTENSION" else null

    /** A name for a copy of entry [id] that is still being written ([nonce] keeps two saves of one page apart). */
    fun partName(id: String, nonce: Long): String? = if (isValidId(id)) "$id.$nonce$PART_SUFFIX" else null

    /**
     * What the viewer of the copy at [archive] may load: the archive itself and what is embedded (its own `cid:` parts,
     * `data:`). Every other address, another file of the app's above all, is refused.
     */
    fun viewerMayLoad(url: String, archive: String): Boolean =
        url.substringBefore('#') == archive || url.startsWith("cid:", ignoreCase = true) || url.startsWith("data:", ignoreCase = true)

    /**
     * The files of the copies directory that belong to no saved entry ([entryIds]) and can be deleted. Unfinished parts
     * are only listed with [dropParts] (at start; the caller keeps those a save of this run is writing).
     */
    fun orphans(names: List<String>, entryIds: Set<String>, dropParts: Boolean): List<String> = names.filter { file ->
        if (file.endsWith(PART_SUFFIX)) dropParts
        else !(file.endsWith(EXTENSION) && file.removeSuffix(EXTENSION).let { isValidId(it) && it in entryIds })
    }
}
