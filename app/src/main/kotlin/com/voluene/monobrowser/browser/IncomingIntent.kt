package com.voluene.monobrowser.browser

import com.voluene.monobrowser.util.UrlUtils

/** What an Intent sent to the app asks for. Pure (strings in, decision out), unit-tested. */
sealed interface IncomingRequest {
    /** Open [input] (a URL, or text to search for) in a new tab. */
    data class Open(val input: String) : IncomingRequest
    /** Show a file another app handed over as a `content://` URI (see [LocalDocument]); [mimeType] as the sender gave it. */
    data class OpenContent(val uri: String, val mimeType: String?) : IncomingRequest
    /** [focusAddress]: straight to typing (the home screen search widget). */
    data class NewTab(val isPrivate: Boolean, val focusAddress: Boolean = false) : IncomingRequest
    /** Home screen widgets: reopen the most recently closed tab (a new tab when there is none). */
    data object ReopenClosed : IncomingRequest
    /** Home screen widgets: a new, empty note in the editor. */
    data object NewNote : IncomingRequest
    data class OpenNote(val id: String) : IncomingRequest
    /** A saved (offline) article in the reader. */
    data class OpenArticle(val id: String) : IncomingRequest
    /** One of the app's own lists (see [WidgetScreens]). */
    data class OpenScreen(val page: InternalPage) : IncomingRequest
    data object None : IncomingRequest
}

/** Screens a widget may open ([IncomingRequest.OpenScreen]). */
object WidgetScreens {
    val ALLOWED = setOf(InternalPage.NOTES, InternalPage.READING_LIST, InternalPage.DOWNLOADS)
    fun bySlug(slug: String?): InternalPage? = ALLOWED.firstOrNull { it.slug == slug }
}

object IncomingIntent {
    const val ACTION_NEW_TAB = "com.voluene.monobrowser.action.NEW_TAB"
    const val ACTION_NEW_PRIVATE_TAB = "com.voluene.monobrowser.action.NEW_PRIVATE_TAB"
    /** Home screen widget: a new tab with the keyboard up. */
    const val ACTION_SEARCH = "com.voluene.monobrowser.action.SEARCH"
    const val ACTION_SEARCH_PRIVATE = "com.voluene.monobrowser.action.SEARCH_PRIVATE"

    /** Home screen widgets (explicit intents to MainActivity; [EXTRA_ID] carries the note / article id or the screen slug). */
    const val ACTION_REOPEN_CLOSED = "com.voluene.monobrowser.action.REOPEN_CLOSED"
    const val ACTION_NEW_NOTE = "com.voluene.monobrowser.action.NEW_NOTE"
    const val ACTION_OPEN_NOTE = "com.voluene.monobrowser.action.OPEN_NOTE"
    const val ACTION_OPEN_ARTICLE = "com.voluene.monobrowser.action.OPEN_ARTICLE"
    const val ACTION_OPEN_SCREEN = "com.voluene.monobrowser.action.OPEN_SCREEN"
    const val EXTRA_ID = "id"

    private val NOTE_ID = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$")
    private val ARTICLE_ID = Regex("^[0-9a-f]{24}$")

    private const val VIEW = "android.intent.action.VIEW"
    private const val SEND = "android.intent.action.SEND"
    private const val PROCESS_TEXT = "android.intent.action.PROCESS_TEXT"
    private const val WEB_SEARCH = "android.intent.action.WEB_SEARCH"
    private const val MAX_TEXT = 2000

    /**
     * @param data the Intent's data URI (VIEW).
     * @param text EXTRA_TEXT (SEND), EXTRA_PROCESS_TEXT (PROCESS_TEXT) or SearchManager.QUERY (WEB_SEARCH).
     * @param id [EXTRA_ID] of the widget actions.
     * @param type the Intent's MIME type (VIEW); a web address opens the same with or without it.
     */
    fun parse(action: String?, data: String?, text: CharSequence?, id: String? = null, type: String? = null): IncomingRequest = when (action) {
        VIEW -> view(data, type)
        SEND, PROCESS_TEXT, WEB_SEARCH -> fromText(text)
        ACTION_NEW_TAB -> IncomingRequest.NewTab(isPrivate = false)
        ACTION_NEW_PRIVATE_TAB -> IncomingRequest.NewTab(isPrivate = true)
        ACTION_SEARCH -> IncomingRequest.NewTab(isPrivate = false, focusAddress = true)
        ACTION_SEARCH_PRIVATE -> IncomingRequest.NewTab(isPrivate = true, focusAddress = true)
        ACTION_REOPEN_CLOSED -> IncomingRequest.ReopenClosed
        ACTION_NEW_NOTE -> IncomingRequest.NewNote
        ACTION_OPEN_NOTE -> id?.takeIf { NOTE_ID.matches(it) }?.let { IncomingRequest.OpenNote(it) } ?: IncomingRequest.OpenScreen(InternalPage.NOTES)
        ACTION_OPEN_ARTICLE -> id?.takeIf { ARTICLE_ID.matches(it) }?.let { IncomingRequest.OpenArticle(it) } ?: IncomingRequest.OpenScreen(InternalPage.READING_LIST)
        ACTION_OPEN_SCREEN -> WidgetScreens.bySlug(id)?.let { IncomingRequest.OpenScreen(it) } ?: IncomingRequest.None
        else -> IncomingRequest.None
    }

    /**
     * http(s) opens. A content:// file goes to the reader whatever its type says: the manifest also matches wildcard
     * types, and what turns out not to be a page or text gets a message there instead of silence.
     */
    private fun view(data: String?, type: String?): IncomingRequest = when {
        data == null -> IncomingRequest.None
        UrlUtils.isHttpUrl(data) -> IncomingRequest.Open(data)
        data.startsWith("content://", ignoreCase = true) -> IncomingRequest.OpenContent(data, type)
        else -> IncomingRequest.None
    }

    /** Shared text: a link inside it ("Look at this: https://...") wins; otherwise the text is searched. */
    private fun fromText(text: CharSequence?): IncomingRequest {
        val value = text?.toString()?.trim()?.take(MAX_TEXT).orEmpty()
        if (value.isEmpty()) return IncomingRequest.None
        val link = Regex("""https?://\S+""", RegexOption.IGNORE_CASE).find(value)?.value?.trimEnd('.', ',', ')', ']', '"', '\'', '>')
        return IncomingRequest.Open(link ?: value.replace(Regex("\\s+"), " "))
    }
}
