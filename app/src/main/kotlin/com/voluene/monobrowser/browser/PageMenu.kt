package com.voluene.monobrowser.browser

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Document-start script of the right-click menu. A `contextmenu` listener on `window` in the CAPTURE phase is the first
 * to see the event, so a page that stops its propagation cannot hide it; it waits one task (`setTimeout 0`: by then every
 * handler has run) and reports to the app what is under the pointer: the selected text, whether it is an editable field,
 * the link and the picture, and whether the page called `preventDefault()` (a web app with its own menu: Docs, Figma,
 * maps). The app decides what to show. Only the top frame reports (a frame's own links keep the native hit test) and only
 * for the user's own clicks; the report goes through a WebMessageListener (only this app's code can receive it), and the
 * app accepts it from the top frame at the tab's origin only.
 */
object PageMenuScript {
    const val BRIDGE = "__monoPageMenu"

    val SCRIPT: String = """
(function(){try{
if(window.top!==window)return;
var b=window.$BRIDGE;if(!b||!b.postMessage||window.__monoCtxMenu)return;
Object.defineProperty(window,'__monoCtxMenu',{value:1});
function abs(u){try{return new URL(u,document.baseURI).href}catch(e){return ''}}
window.addEventListener('contextmenu',function(e){
if(!e.isTrusted)return;
var t=(e.composedPath&&e.composedPath()[0])||e.target;
setTimeout(function(){try{
var prevented=e.defaultPrevented;
var el=t&&t.nodeType===1?t:(t&&t.parentElement),ed=false,link='',img='';
if(el){
var n=(el.tagName||'').toLowerCase();
ed=!!el.isContentEditable||n==='textarea'||n==='select'||(n==='input'&&!/^(button|submit|reset|checkbox|radio|image|range|color|file)${'$'}/i.test(el.type||''));
var a=el.closest?el.closest('a[href]'):null;
if(a){var h=a.getAttribute('href');if(h!=null)link=abs(h)}
if(n==='img')img=el.currentSrc||el.src||'';
}
var sel='';try{sel=String(window.getSelection())}catch(x){}
b.postMessage(JSON.stringify({p:prevented,e:ed,l:link.slice(0,4096),i:img.slice(0,4096),s:sel.slice(0,${PageMenuLogic.MAX_SELECTION})}))
}catch(x){}},0)
},true)
}catch(e){}})()
""".trimIndent().replace("\n", "")
}

/** What the page reported for one right click ([PageMenuScript]). */
data class PageMenuHit(
    val prevented: Boolean,
    val editable: Boolean,
    val link: String,
    val image: String,
    val selection: String,
)

/** The entries a page menu can have, in display order per kind. */
enum class PageMenuAction {
    BACK, FORWARD, RELOAD, PRINT, TRANSLATE, READ_ALOUD, ADD_TO_NOTE, COPY_PAGE_LINK, PAGE_INFO, SELECT_ALL,
    COPY_SELECTION, SEARCH_SELECTION, OPEN_SELECTION_LINK, READ_SELECTION, HIGHLIGHT_SELECTION, ADD_SELECTION_TO_NOTE,
    /** On-device AI (only offered where the phone supports it): summary of the page, questions about it. */
    AI_SUMMARIZE, AI_ASK,
}

/** What a right click leads to. */
sealed interface PageMenuDecision {
    /** Nothing of ours: the page handled it, it is a field (the WebView's own behaviour) or it came from touch. */
    data object Ignore : PageMenuDecision
    /** A link and / or a picture: the link / image menu. */
    data class LinkOrImage(val link: String, val image: String?) : PageMenuDecision
    /** Selected text. */
    data class Selection(val text: String) : PageMenuDecision
    /** Empty page area. */
    data object Page : PageMenuDecision
}

/** The page menu on screen: [tabId]'s page, at ([x], [y]) in window pixels; [selection] is empty for the page menu. */
data class PageMenuState(val tabId: Long, val x: Int, val y: Int, val selection: String, val isPrivate: Boolean)

/** Pure decisions of the right-click menu (unit-tested); the screen and [TabManager] only carry them out. */
object PageMenuLogic {
    const val MAX_SELECTION = 2000
    private const val MAX_MESSAGE = 16_000

    /** A right click belongs to a report that arrives within this time of the press (a touch long press has no press). */
    const val PRESS_WINDOW_MS = 1500L

    /** When the page's report has not arrived this long after the press, the bridge is taken for dead (native hit test takes over). */
    const val NATIVE_FALLBACK_MS = 400L

    @Serializable
    private class Raw(val p: Boolean = false, val e: Boolean = false, val l: String = "", val i: String = "", val s: String = "")

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** The report, or null when it is not one (a page can post anything to the bridge). */
    fun parse(message: String?): PageMenuHit? {
        if (message == null || message.length > MAX_MESSAGE) return null
        val raw = runCatching { json.decodeFromString(Raw.serializer(), message) }.getOrNull() ?: return null
        return PageMenuHit(raw.p, raw.e, raw.l.trim().take(4096), raw.i.trim().take(4096), raw.s.take(MAX_SELECTION))
    }

    /**
     * The report comes from the page the tab shows: [sourceOrigin] (what the WebView says about the frame that posted) is the
     * origin of [pageUrl]. Only http(s) pages have menus; a data / error page or a stale report from the page left does not match.
     */
    fun fromPageOrigin(sourceOrigin: String?, pageUrl: String?): Boolean {
        val source = originOf(sourceOrigin) ?: return false
        return source == originOf(pageUrl)
    }

    private fun originOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        val port = uri.port.takeIf { it != -1 && it != (if (scheme == "https") 443 else 80) }
        return "$scheme://$host" + (port?.let { ":$it" } ?: "")
    }

    fun isRecentPress(pressedAt: Long, now: Long): Boolean = pressedAt > 0L && now - pressedAt in 0..PRESS_WINDOW_MS

    /** [LinkActions.usableImage] needs the picture's source to be something the menu can use. */
    fun decide(hit: PageMenuHit): PageMenuDecision {
        if (hit.prevented || hit.editable) return PageMenuDecision.Ignore
        val image = LinkActions.usableImage(hit.image)
        if (hit.link.isNotBlank() || image != null) {
            // A link with nothing a menu could do for it (an empty href) and no picture is just page.
            return PageMenuDecision.LinkOrImage(hit.link, image)
        }
        val text = hit.selection.trim()
        return if (text.isNotEmpty()) PageMenuDecision.Selection(text) else PageMenuDecision.Page
    }

    /** The menu of an empty page area. [isWeb]: an http(s) page (a data / error page has no use for the rest). */
    fun pageActions(isWeb: Boolean, isPrivate: Boolean, ai: Boolean = false): List<PageMenuAction> = buildList {
        add(PageMenuAction.BACK)
        add(PageMenuAction.FORWARD)
        add(PageMenuAction.RELOAD)
        if (isWeb) {
            add(PageMenuAction.PRINT)
            add(PageMenuAction.TRANSLATE)
            add(PageMenuAction.READ_ALOUD)
            if (ai) {
                add(PageMenuAction.AI_SUMMARIZE)
                add(PageMenuAction.AI_ASK)
            }
            // Notes are on disk: never from a private tab.
            if (!isPrivate) add(PageMenuAction.ADD_TO_NOTE)
            add(PageMenuAction.COPY_PAGE_LINK)
            add(PageMenuAction.PAGE_INFO)
        }
        add(PageMenuAction.SELECT_ALL)
    }

    /** The menu of selected text; "open as link" only when the text looks like an address. */
    fun selectionActions(selection: String, isWeb: Boolean, isPrivate: Boolean): List<PageMenuAction> = buildList {
        add(PageMenuAction.COPY_SELECTION)
        add(PageMenuAction.SEARCH_SELECTION)
        if (DropIntake.linkIn(selection) != null) add(PageMenuAction.OPEN_SELECTION_LINK)
        add(PageMenuAction.READ_SELECTION)
        // Highlights of private tabs live in memory only, so they are offered there too.
        if (isWeb) add(PageMenuAction.HIGHLIGHT_SELECTION)
        if (isWeb && !isPrivate) add(PageMenuAction.ADD_SELECTION_TO_NOTE)
    }

    /** The selection as shown in "Search for ...": one line, cut with an ellipsis. */
    fun shortSelection(selection: String, max: Int = 28): String {
        val one = selection.trim().replace(Regex("\\s+"), " ")
        return if (one.length <= max) one else one.take(max - 1).trimEnd() + "…"
    }

    /** What is searched: the selection as one line, not longer than a query should be. */
    fun searchQuery(selection: String): String = selection.trim().replace(Regex("\\s+"), " ").take(500)

    /** Paragraphs of a selection for reading aloud. */
    fun paragraphs(selection: String): List<String> =
        selection.split(Regex("\\n\\s*\\n|\\n")).map { it.trim() }.filter { it.isNotEmpty() }
}
