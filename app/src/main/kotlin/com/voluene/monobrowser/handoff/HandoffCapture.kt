package com.voluene.monobrowser.handoff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Turning what the page scripts return into a [HandoffTab], and deciding what may be sent. Pure, unit-tested. */
object HandoffCapture {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The text `WebView.evaluateJavascript` hands to its callback is a JSON value; the capture script returns a string
     * holding a JSON object, so the result is a JSON string literal whose content is parsed again. Null for `null`, a
     * failed script or anything else that is not that.
     */
    fun unwrap(raw: String?): JsonObject? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val outer = runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonPrimitive ?: return null
        if (!outer.isString) return null
        return runCatching { json.parseToJsonElement(outer.content) }.getOrNull() as? JsonObject
    }

    /**
     * The tab to send: [url] and [title] of the tab with what the script found (scroll, form values, media). The result
     * goes through the same strict validation a receiver applies, so a hostile page cannot make an invalid message.
     * Null when the URL may not be handed off. [withForms] false drops every form value whatever the page returned.
     */
    fun build(raw: String?, url: String, title: String, workspaceName: String?, withForms: Boolean): HandoffTab? {
        if (!Protocol.isOpenableUrl(url)) return null
        val page = unwrap(raw)
        val element: JsonElement = buildJsonObject {
            put("url", url)
            put("title", title.take(Limits.TITLE))
            if (!workspaceName.isNullOrBlank()) put("ws", workspaceName)
            page?.get("scroll")?.takeIf { it !is JsonNull }?.let { put("scroll", it) }
            if (withForms) page?.get("forms")?.takeIf { it !is JsonNull }?.let { put("forms", it) }
            page?.get("media")?.takeIf { it !is JsonNull }?.let { put("media", it) }
        }
        return Protocol.parseHandoffTab(element)
    }

    /** The same tab without form values. */
    fun withoutForms(tab: HandoffTab): HandoffTab = tab.copy(forms = emptyList())

    /** What the user is asked about, one label per form field and never a value: its name, else its id, else its type. */
    fun formLabels(forms: List<PageForm>): List<String> =
        forms.map { f -> (f.name?.takeIf { it.isNotBlank() } ?: f.id?.takeIf { it.isNotBlank() } ?: f.type).take(40) }.distinct()

    /** A tab an offer carries is opened only on this condition; the page decides nothing else about it. */
    fun isOpenable(tab: HandoffTab): Boolean = Protocol.isOpenableUrl(tab.url)
}

/** What the device menus offer: pure, so the rules (private tabs, a disabled feature, one device or several) are tested. */
enum class DevicesAction { SEND, CONTINUE, SHARE, PAIR, STOP, SETTINGS }

/** One menu / palette row; [deviceId] null on SEND, CONTINUE and SHARE = "pick a device" (several are reachable). */
data class DevicesEntry(val action: DevicesAction, val deviceId: String? = null, val deviceName: String? = null)

object HandoffMenu {
    /** Devices a command can be sent to: online ones, then those mDNS found (connected on demand); by name. */
    fun targets(peers: List<PeerView>): List<PeerView> =
        peers.filter { it.state == PeerState.ONLINE || it.state == PeerState.FOUND || it.state == PeerState.CONNECTING }
            .sortedWith(compareBy<PeerView> { if (it.state == PeerState.ONLINE) 0 else 1 }.thenBy { it.name.lowercase() })

    /**
     * Rows for the Devices menu and the palette. Disabled: one row that leads to Settings -> Devices. A private tab gets
     * no send / continue / share rows (nothing of it ever leaves the phone); stopping a shared workspace and pairing stay.
     * [tabShareable]: the active tab is an http(s) page (needed to send it).
     */
    fun entries(enabled: Boolean, privateTab: Boolean, tabShareable: Boolean, targets: List<PeerView>, sessionActive: Boolean): List<DevicesEntry> {
        if (!enabled) return listOf(DevicesEntry(DevicesAction.SETTINGS))
        val out = ArrayList<DevicesEntry>()
        fun per(action: DevicesAction) {
            when (targets.size) {
                0 -> Unit
                1 -> out += DevicesEntry(action, targets[0].id, targets[0].name)
                else -> out += DevicesEntry(action)
            }
        }
        if (!privateTab) {
            if (tabShareable) per(DevicesAction.SEND)
            per(DevicesAction.CONTINUE)
            if (!sessionActive) per(DevicesAction.SHARE)
        }
        if (sessionActive) out += DevicesEntry(DevicesAction.STOP)
        out += DevicesEntry(DevicesAction.PAIR)
        return out
    }

    /**
     * What the menu of one tab (switcher card, tab strip) offers: sending that tab, or the way to switch the feature on.
     * Nothing for a private tab and nothing for a page that is not http(s).
     */
    fun tabEntries(enabled: Boolean, privateTab: Boolean, tabShareable: Boolean, targets: List<PeerView>): List<DevicesEntry> =
        if (privateTab || !tabShareable) emptyList()
        else entries(enabled, false, true, targets, false).filter { it.action == DevicesAction.SEND || it.action == DevicesAction.SETTINGS }
}
