package com.voluene.monobrowser.browser

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.data.WorkspaceOps
import com.voluene.monobrowser.settings.AppSettings
import com.voluene.monobrowser.util.LocaleHelper
import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Tag of the browser layer's log lines. */
internal const val BROWSER_LOG_TAG = "MonoBrowser"

/**
 * The state every part of the browser layer shares: the tab list, the active tab, the Glance, the workspaces, the live
 * WebViews and the few helpers (settings, strings, toasts, the in-app message bar) the collaborators of [TabManager]
 * need. It holds data only; behaviour lives in the collaborators ([WebViewPool], [SplitController], [DownloadController]
 * ...), which are given the core and, for the few calls back into the facade, [TabCommands]. Main thread only, except
 * where a member says otherwise.
 */
internal class TabCore(
    val app: Application,
    /** The ViewModel's scope (cancelled with it). */
    val scope: CoroutineScope,
    private val settingsFile: StateFile<AppSettings>,
) {
    val tabs = MutableStateFlow<List<Tab>>(emptyList())
    val activeTabId = MutableStateFlow(0L)

    /** The quick link preview: a [Tab] outside [tabs]; its WebView is in [webViews] under the same id. */
    val glance = MutableStateFlow<Tab?>(null)
    val workspaces = MutableStateFlow(listOf(WorkspaceOps.main()))

    /** Always the workspace of the active tab. */
    val currentWorkspaceId = MutableStateFlow(WorkspaceOps.MAIN_ID)

    /** The live WebViews (tabs and Glance), by tab id. A sleeping tab has none. */
    val webViews = HashMap<Long, WebView>()

    /** Tabs currently showing an error or warning page -> the URL that failed. */
    val errorUrls = HashMap<Long, String>()

    /** The Activity currently on screen (file chooser, runtime permissions); null while there is none. */
    var host: ActivityHost? = null

    val mainHandler = Handler(Looper.getMainLooper())

    /** The WebView can run scripts before a page's own (document-start scripts). */
    val documentStartScripts: Boolean get() = WebViewSupport.has(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** The current preferences. */
    val settings: AppSettings get() = settingsFile.value

    /** Observable preferences stream for internal collaborators. */
    val settingsState: kotlinx.coroutines.flow.StateFlow<AppSettings> get() = settingsFile.state

    /** Writes any queued settings change to disk on the caller's thread (used by sync before updating its base). */
    fun flushSettings() = settingsFile.flush()

    /** A tab of the list or the glance (which has the same event plumbing but is not in the list). */
    fun tab(id: Long): Tab? = tabs.value.firstOrNull { it.id == id } ?: glance.value?.takeIf { it.id == id }

    fun update(id: Long, transform: (Tab) -> Tab) {
        tabs.update { list -> list.map { if (it.id == id) transform(it) else it } }
        glance.update { glance -> if (glance?.id == id) transform(glance) else glance }
    }

    /** True for a tab (or the Glance) that is private; false for a normal or unknown one. */
    fun isPrivate(id: Long): Boolean = tab(id)?.isPrivate == true

    /**
     * The application context with the app's current language (pre-13 the Application keeps the language it started with,
     * so strings for toasts, messages and generated pages come from here, never from the bare Application).
     */
    val localizedContext: Context get() = LocaleHelper.localized(app)

    fun str(@StringRes res: Int, vararg args: Any): String = localizedContext.getString(res, *args)

    fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    fun toast(@StringRes res: Int, vararg args: Any) =
        Toast.makeText(app, str(res, *args), Toast.LENGTH_SHORT).show()

    // --- In-app messages (a bar above the toolbar with an optional action; replaces toasts where an action helps) ---

    private var nextMessageId = 1L
    val message = MutableStateFlow<TabManager.UiMessage?>(null)

    fun showMessage(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) {
        message.value = TabManager.UiMessage(nextMessageId++, text, actionLabel, action)
    }

    fun dismissMessage(id: Long) {
        message.update { if (it?.id == id) null else it }
    }
}

/**
 * What the collaborators of [TabManager] call back on the facade: operations that touch the tab list as a whole (open,
 * close, switch, load) and cannot live in one collaborator. Implemented by an object inside [TabManager].
 */
internal interface TabCommands {
    /** Address bar input (URL or search) in a tab. */
    fun navigate(id: Long, input: String)

    /** Loads [url] as the tab's main frame the app asked for (HTTPS-Only, page theme, request memo); false without a WebView. */
    fun loadMain(id: Long, url: String): Boolean

    /** [loadMain] into a given WebView (the pool's freshly made or woken one); [headers] go with the request (a Referer carried over a profile swap). */
    fun loadMain(id: Long, webView: WebView, url: String, headers: Map<String, String> = emptyMap())
    fun reload(id: Long)
    fun goBack(id: Long)
    fun closeTab(id: Long)
    fun switchTo(id: Long)

    /** The tab back returns to when [tab] has no history of its own (its opener, if still open), else null. */
    fun backTarget(tab: Tab): Long?

    /** "Go back" on a warning page: previous page, the opener, or a fresh start page. */
    fun leaveWarningPage(id: Long)
}
