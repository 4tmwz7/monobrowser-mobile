package com.voluene.monobrowser.browser

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.voluene.monobrowser.R
import com.voluene.monobrowser.userscripts.GmApi
import com.voluene.monobrowser.userscripts.GmConnect
import com.voluene.monobrowser.userscripts.GmConsent
import com.voluene.monobrowser.userscripts.GmCookies
import com.voluene.monobrowser.userscripts.GmHttp
import com.voluene.monobrowser.userscripts.GmMessages
import com.voluene.monobrowser.userscripts.GmReply
import com.voluene.monobrowser.userscripts.GmRequest
import com.voluene.monobrowser.userscripts.Userscript
import com.voluene.monobrowser.userscripts.UserscriptStore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The app side of the GM functions: stored values (a synchronous object) and cross-site requests (a message object). One
 * pair per WebView, added when it is made; both are useless without a script's token, which only that script's wrapper
 * has ([token]). A call counts only for an enabled script that asked for the function with `@grant`.
 */
internal class UserscriptBridge(private val core: TabCore, private val store: UserscriptStore) {
    private val tokens = ConcurrentHashMap<String, String>()
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(6)

    /** Running requests: WebView -> token + request id -> request. Main thread only. */
    private val running = java.util.IdentityHashMap<WebView, HashMap<String, GmHttp>>()

    /** Hosts the user was asked about; those allowed from private tabs last for the private session. Main thread only. */
    private val consent = GmConsent()

    /** The secret of a script, new in every process. */
    fun token(id: String): String = tokens.getOrPut(id) { UUID.randomUUID().toString() }

    private fun scriptOf(token: String): Userscript? {
        val id = tokens.entries.firstOrNull { it.value == token }?.key ?: return null
        return store.scripts.value.firstOrNull { it.id == id && it.enabled }
    }

    fun wire(isPrivate: Boolean, webView: WebView) {
        webView.addJavascriptInterface(Values(isPrivate), GmApi.VALUES)
        if (!WebViewSupport.has(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        runCatching {
            WebViewCompat.addWebMessageListener(webView, GmApi.NET, setOf("*")) { _, message, sourceOrigin, _, reply ->
                val (token, request) = GmMessages.parse(message.data) ?: return@addWebMessageListener
                val script = scriptOf(token)?.takeIf { GmApi.usesRequests(it.meta) } ?: return@addWebMessageListener
                onRequest(webView, isPrivate, script, token, request, sourceOrigin) { send(reply, it) }
            }
        }
    }

    /** The private session ended. */
    fun clearPrivate() = consent.clearPrivate()

    private fun send(to: JavaScriptReplyProxy, reply: GmReply) {
        try {
            to.postMessage(GmMessages.encode(reply))
        } catch (_: OutOfMemoryError) {
            // The script still hears of its request.
            runCatching { to.postMessage(GmMessages.encode(GmReply(reply.id, "error", error = "out of memory"))) }
        } catch (_: Exception) { // the frame is gone
        }
    }

    fun forgetWebView(webView: WebView) {
        running.remove(webView)?.values?.forEach { it.abortOffMain() }
    }

    /** Closing a socket is network work. */
    private fun GmHttp.abortOffMain() {
        core.scope.launch(Dispatchers.IO) { abort() }
    }

    private fun onRequest(webView: WebView, isPrivate: Boolean, script: Userscript, token: String, request: GmRequest, origin: Uri, reply: (GmReply) -> Unit) {
        val key = "$token|${request.id}"
        if (request.op == "abort") {
            running[webView]?.remove(key)?.abortOffMain()
            return
        }
        if (request.op != "send") return
        val requests = running.getOrPut(webView) { HashMap() }
        if (key in requests) return
        if (requests.size >= MAX_RUNNING) return reply(GmReply(request.id, "error", error = "too many requests at once"))
        val allowed = script.allowedHosts + if (isPrivate) consent.privateHosts(script.id) else emptyList()
        val session = consent.session
        // Asked here, on the main thread; the cookie store itself may be used from any.
        val jar = if (WebViewSupport.has(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(webView).cookieManager else CookieManager.getInstance()
        val cookies = object : GmCookies {
            override fun get(url: String): String? = jar.getCookie(url)
            override fun set(url: String, value: String) = jar.setCookie(url, value)
        }
        val http = GmHttp(
            request, webView.settings.userAgentString, cookies,
            access = { GmConnect.access(it, origin.host, script.meta.connects, allowed) },
            onProgress = { progress -> core.mainHandler.post { if (running[webView]?.containsKey(key) == true) reply(progress) } },
            onRefused = { host -> core.mainHandler.post { offer(isPrivate, script, host, session) } },
        )
        requests[key] = http
        core.scope.launch {
            val answer = kotlinx.coroutines.withContext(io) { http.run() }
            // Aborted, or the WebView is gone: nobody waits for it.
            if (running[webView]?.remove(key) != null) reply(answer)
        }
    }

    /** The script wants a host its `@connect` lines do not name: the user can let it, once asked per host. */
    private fun offer(isPrivate: Boolean, script: Userscript, host: String, session: Int) {
        val name = GmConnect.normalize(host) ?: return
        if (!consent.ask(script.id, name, isPrivate, session)) return
        core.showMessage(core.str(R.string.userscript_connect, script.meta.name, name), core.str(R.string.userscript_connect_allow)) {
            if (isPrivate) consent.allowPrivate(script.id, name, session) else store.allowHost(script.id, name)
        }
    }

    /** `GM_getValue` and its siblings. Called on the WebView's bridge thread. */
    inner class Values(private val isPrivate: Boolean) {
        /** `get`: "v" + JSON or "" when there is none; `list`: a JSON array; `set`: "" or what went wrong. */
        @JavascriptInterface
        fun values(token: String?, op: String?, key: String?, value: String?): String {
            val script = scriptOf(token ?: return "")?.takeIf { GmApi.usesValues(it.meta) } ?: return if (op == "list") "[]" else ""
            val name = key.orEmpty()
            val values = store.values
            return when (op) {
                "get" -> values.get(script.id, name, isPrivate)?.let { "v$it" }.orEmpty()
                "set" -> if (values.set(script.id, name, value ?: "null", isPrivate)) "" else "no room left"
                "delete" -> { values.delete(script.id, name, isPrivate); "" }
                "list" -> kotlinx.serialization.json.JsonArray(values.keys(script.id, isPrivate).map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()
                else -> ""
            }
        }
    }

    private companion object {
        /** Per WebView. */
        const val MAX_RUNNING = 64
    }
}
