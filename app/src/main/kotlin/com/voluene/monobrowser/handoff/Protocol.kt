package com.voluene.monobrowser.handoff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Application messages of the handoff protocol (docs/handoff-protocol.md) with strict validation. Twin of protocol.ts. */
data class Stamp(val ts: Long, val by: String)

data class PageScroll(val fraction: Double, val anchorId: String?, val anchorOffset: Double)
data class PageForm(val i: Int, val id: String?, val name: String?, val type: String, val value: String?, val checked: Boolean?)
data class PageMedia(val i: Int, val tag: String, val src: String, val t: Double, val d: Double?, val paused: Boolean)
data class HandoffTab(
    val url: String,
    val title: String,
    val ws: String? = null,
    val scroll: PageScroll? = null,
    val forms: List<PageForm> = emptyList(),
    val media: List<PageMedia> = emptyList(),
)
data class TabSummary(val tid: String, val url: String, val title: String, val ws: String, val active: Boolean)

/** One shared tab in a co-browsing session: last-writer-wins registers (see CobrowseState). */
data class TabRecord(
    val gid: String,
    val url: String,
    val title: String,
    val nav: Stamp,
    val pos: Double,
    val posStamp: Stamp,
    val del: Boolean,
    val delStamp: Stamp,
)

sealed class Message(val type: String) {
    data class Hello(val v: Int, val name: String, val platform: String, val app: String, val caps: List<String>) : Message("hello")
    data class Ping(val n: Long) : Message("ping")
    data class Pong(val n: Long) : Message("pong")
    data class TabsGet(val rid: String) : Message("tabs.get")
    data class Tabs(val rid: String, val tabs: List<TabSummary>) : Message("tabs")
    data class HandoffOffer(val rid: String, val tab: HandoffTab) : Message("handoff.offer")
    data class HandoffResult(val rid: String, val status: String) : Message("handoff.result")
    data class HandoffPull(val rid: String, val tid: String) : Message("handoff.pull")
    data class HandoffTabMsg(val rid: String, val tab: HandoffTab?) : Message("handoff.tab")
    data class PairConfirm(val ok: Boolean) : Message("pair.confirm")
    data class CobrowseInvite(val sid: String, val ws: String) : Message("cobrowse.invite")
    data class CobrowseAccept(val sid: String) : Message("cobrowse.accept")
    data class CobrowseDecline(val sid: String) : Message("cobrowse.decline")
    data class CobrowseStop(val sid: String) : Message("cobrowse.stop")
    data class CobrowseSync(val sid: String, val tabs: List<TabRecord>) : Message("cobrowse.sync")
    data class CobrowseFollow(val sid: String, val on: Boolean) : Message("cobrowse.follow")
    data class CobrowseView(val sid: String, val gid: String, val fraction: Double) : Message("cobrowse.view")
}

object Limits {
    const val URL = 8192
    const val TITLE = 512
    const val NAME = 64
    const val WS_NAME = 64
    const val APP = 32
    const val CAPS = 16
    const val CAP_LENGTH = 32
    const val TABS_LISTED = 200
    const val FORMS = 100
    const val FORM_VALUE = 4096
    const val FORM_NAME = 128
    const val MEDIA = 16
    const val RECORDS = 500
    const val ANCHOR_ID = 256
}

object Protocol {
    private val json = Json { ignoreUnknownKeys = true }

    private val OPENABLE = Regex("^https?://[^/?#\\s]+", RegexOption.IGNORE_CASE)

    /** Only http(s) pages with a non-empty authority may be opened on behalf of a peer. */
    fun isOpenableUrl(value: String?): Boolean {
        if (value.isNullOrEmpty() || value.length > Limits.URL) return false
        return value.none { it.code < 32 || it.code == 127 } && OPENABLE.containsMatchIn(value)
    }

    fun clean(value: String?, max: Int): String = value?.map { if (it.code < 32 || it.code == 127) ' ' else it }?.joinToString("")?.take(max) ?: ""

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.str(max: Int): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.length <= max }
    private fun JsonElement?.dbl(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
    private fun JsonElement?.lng(): Long? = dbl()?.takeIf { it == Math.floor(it) && Math.abs(it) < 9.007199254740991E15 }?.toLong()
    private fun JsonElement?.int(): Int? = lng()?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    private fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonElement?.id16(): String? = str(16)?.takeIf { it.length == 16 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    private fun JsonElement?.requestId(): String? = str(32)?.takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() && c.code < 128 || c == '_' || c == '-' } }

    private fun parseStamp(value: JsonElement?): Stamp? {
        val o = value.obj() ?: return null
        val ts = o["ts"].lng() ?: return null
        val by = o["by"].str(32)
        if (ts < 0 || !Pairing.isDeviceId(by)) return null
        return Stamp(ts, by!!)
    }

    fun parseTabRecord(value: JsonElement?): TabRecord? {
        val o = value.obj() ?: return null
        val gid = o["gid"].id16() ?: return null
        val nav = parseStamp(o["nav"]) ?: return null
        val posStamp = parseStamp(o["posStamp"]) ?: return null
        val delStamp = parseStamp(o["delStamp"]) ?: return null
        val pos = o["pos"].dbl() ?: return null
        val del = o["del"].bool() ?: return null
        val url = o["url"].str(Limits.URL)
        if (!isOpenableUrl(url)) return null
        return TabRecord(gid, url!!, clean(o["title"].str(100000)?.take(Limits.TITLE), Limits.TITLE), nav, pos, posStamp, del, delStamp)
    }

    fun parseHandoffTab(value: JsonElement?): HandoffTab? {
        val o = value.obj() ?: return null
        val url = o["url"].str(Limits.URL)
        if (!isOpenableUrl(url)) return null
        val ws = o["ws"].str(100000)?.let { clean(it, Limits.WS_NAME) }
        var scroll: PageScroll? = null
        o["scroll"].obj()?.let { s ->
            val fraction = s["fraction"].dbl()
            if (fraction != null) {
                var anchorId: String? = null
                var anchorOffset = 0.0
                s["anchor"].obj()?.let { a ->
                    val id = a["id"].str(Limits.ANCHOR_ID)
                    val offset = a["offset"].dbl()
                    if (!id.isNullOrEmpty() && offset != null) { anchorId = id; anchorOffset = offset.coerceIn(-100000.0, 100000.0) }
                }
                scroll = PageScroll(fraction.coerceIn(0.0, 1.0), anchorId, anchorOffset)
            }
        }
        val forms = mutableListOf<PageForm>()
        (o["forms"] as? JsonArray)?.take(Limits.FORMS)?.forEach { raw ->
            val f = raw.obj() ?: return@forEach
            val i = f["i"].int()
            val type = f["type"].str(32)
            if (i == null || i < 0 || type.isNullOrEmpty() || type == "password" || type == "hidden" || type == "file") return@forEach
            forms += PageForm(i, f["id"].str(Limits.FORM_NAME), f["name"].str(Limits.FORM_NAME), type, f["value"].str(Limits.FORM_VALUE), f["checked"].bool())
        }
        val media = mutableListOf<PageMedia>()
        (o["media"] as? JsonArray)?.take(Limits.MEDIA)?.forEach { raw ->
            val m = raw.obj() ?: return@forEach
            val i = m["i"].int()
            val t = m["t"].dbl()
            val tag = m["tag"].str(8)
            if (i == null || i < 0 || t == null || t < 0 || (tag != "video" && tag != "audio")) return@forEach
            media += PageMedia(i, tag, clean(m["src"].str(100000), Limits.URL), t, m["d"].dbl(), m["paused"].bool() != false)
        }
        return HandoffTab(url!!, clean(o["title"].str(100000), Limits.TITLE), ws, scroll, forms, media)
    }

    fun parse(text: String): Message? {
        val root = try { json.parseToJsonElement(text) } catch (e: Exception) { return null }
        return parse(root)
    }

    fun parse(raw: JsonElement): Message? {
        val o = raw.obj() ?: return null
        val t = o["t"].str(64) ?: return null
        return when (t) {
            "hello" -> {
                val v = o["v"].int() ?: return null
                val platform = o["platform"].str(16)
                if (platform != "desktop" && platform != "android") return null
                val caps = (o["caps"] as? JsonArray)?.mapNotNull { it.str(Limits.CAP_LENGTH) }?.take(Limits.CAPS) ?: emptyList()
                Message.Hello(v, clean(o["name"].str(100000), Limits.NAME).trim().ifEmpty { "Device" }, platform, clean(o["app"].str(100000), Limits.APP), caps)
            }
            "ping" -> Message.Ping(o["n"].lng() ?: return null)
            "pong" -> Message.Pong(o["n"].lng() ?: return null)
            "tabs.get" -> Message.TabsGet(o["rid"].requestId() ?: return null)
            "tabs" -> {
                val rid = o["rid"].requestId() ?: return null
                val arr = o["tabs"] as? JsonArray ?: return null
                val tabs = arr.take(Limits.TABS_LISTED).mapNotNull { item ->
                    val i = item.obj() ?: return@mapNotNull null
                    val url = i["url"].str(Limits.URL)
                    val tid = i["tid"].str(32)
                    if (!isOpenableUrl(url) || tid == null) return@mapNotNull null
                    TabSummary(tid, url!!, clean(i["title"].str(100000), Limits.TITLE), clean(i["ws"].str(100000), Limits.WS_NAME), i["active"].bool() == true)
                }
                Message.Tabs(rid, tabs)
            }
            "handoff.offer" -> Message.HandoffOffer(o["rid"].requestId() ?: return null, parseHandoffTab(o["tab"]) ?: return null)
            "handoff.result" -> {
                val status = o["status"].str(16)
                if (status != "opened" && status != "dismissed" && status != "error") return null
                Message.HandoffResult(o["rid"].requestId() ?: return null, status)
            }
            "handoff.pull" -> Message.HandoffPull(o["rid"].requestId() ?: return null, o["tid"].str(32) ?: return null)
            "handoff.tab" -> {
                val rid = o["rid"].requestId() ?: return null
                if (o["tab"] is JsonNull) Message.HandoffTabMsg(rid, null) else Message.HandoffTabMsg(rid, parseHandoffTab(o["tab"]) ?: return null)
            }
            "pair.confirm" -> Message.PairConfirm(o["ok"].bool() ?: return null)
            "cobrowse.invite" -> Message.CobrowseInvite(o["sid"].id16() ?: return null, clean(o["ws"].str(100000), Limits.WS_NAME))
            "cobrowse.accept" -> Message.CobrowseAccept(o["sid"].id16() ?: return null)
            "cobrowse.decline" -> Message.CobrowseDecline(o["sid"].id16() ?: return null)
            "cobrowse.stop" -> Message.CobrowseStop(o["sid"].id16() ?: return null)
            "cobrowse.sync" -> {
                val sid = o["sid"].id16() ?: return null
                val arr = o["tabs"] as? JsonArray ?: return null
                Message.CobrowseSync(sid, arr.take(Limits.RECORDS).mapNotNull { parseTabRecord(it) })
            }
            "cobrowse.follow" -> Message.CobrowseFollow(o["sid"].id16() ?: return null, o["on"].bool() ?: return null)
            "cobrowse.view" -> {
                val fraction = o["fraction"].dbl() ?: return null
                Message.CobrowseView(o["sid"].id16() ?: return null, o["gid"].id16() ?: return null, fraction.coerceIn(0.0, 1.0))
            }
            else -> null
        }
    }

    // ---- encoding ----

    private fun stampJson(stamp: Stamp) = buildJsonObject { put("ts", stamp.ts); put("by", stamp.by) }

    fun recordJson(r: TabRecord): JsonObject = buildJsonObject {
        put("gid", r.gid); put("url", r.url); put("title", r.title)
        put("nav", stampJson(r.nav)); put("pos", r.pos); put("posStamp", stampJson(r.posStamp))
        put("del", r.del); put("delStamp", stampJson(r.delStamp))
    }

    fun tabJson(tab: HandoffTab): JsonObject = buildJsonObject {
        put("url", tab.url); put("title", tab.title)
        tab.ws?.let { put("ws", it) }
        tab.scroll?.let { s ->
            put("scroll", buildJsonObject {
                put("fraction", s.fraction)
                if (s.anchorId != null) put("anchor", buildJsonObject { put("id", s.anchorId); put("offset", s.anchorOffset) }) else put("anchor", JsonNull)
            })
        }
        if (tab.forms.isNotEmpty()) putJsonArray("forms") {
            tab.forms.forEach { f ->
                add(buildJsonObject {
                    put("i", f.i)
                    if (f.id != null) put("id", f.id) else put("id", JsonNull)
                    if (f.name != null) put("name", f.name) else put("name", JsonNull)
                    put("type", f.type)
                    f.value?.let { put("value", it) }
                    f.checked?.let { put("checked", it) }
                })
            }
        }
        if (tab.media.isNotEmpty()) putJsonArray("media") {
            tab.media.forEach { m ->
                add(buildJsonObject {
                    put("i", m.i); put("tag", m.tag); put("src", m.src); put("t", m.t)
                    if (m.d != null) put("d", m.d) else put("d", JsonNull)
                    put("paused", m.paused)
                })
            }
        }
    }

    fun encode(message: Message): String = buildJsonObject {
        put("t", message.type)
        when (message) {
            is Message.Hello -> { put("v", message.v); put("name", message.name); put("platform", message.platform); put("app", message.app); putJsonArray("caps") { message.caps.forEach { add(JsonPrimitive(it)) } } }
            is Message.Ping -> put("n", message.n)
            is Message.Pong -> put("n", message.n)
            is Message.TabsGet -> put("rid", message.rid)
            is Message.Tabs -> {
                put("rid", message.rid)
                putJsonArray("tabs") {
                    message.tabs.forEach { t -> add(buildJsonObject { put("tid", t.tid); put("url", t.url); put("title", t.title); put("ws", t.ws); put("active", t.active) }) }
                }
            }
            is Message.HandoffOffer -> { put("rid", message.rid); put("tab", tabJson(message.tab)) }
            is Message.HandoffResult -> { put("rid", message.rid); put("status", message.status) }
            is Message.HandoffPull -> { put("rid", message.rid); put("tid", message.tid) }
            is Message.HandoffTabMsg -> { put("rid", message.rid); if (message.tab != null) put("tab", tabJson(message.tab)) else put("tab", JsonNull) }
            is Message.PairConfirm -> put("ok", message.ok)
            is Message.CobrowseInvite -> { put("sid", message.sid); put("ws", message.ws) }
            is Message.CobrowseAccept -> put("sid", message.sid)
            is Message.CobrowseDecline -> put("sid", message.sid)
            is Message.CobrowseStop -> put("sid", message.sid)
            is Message.CobrowseSync -> { put("sid", message.sid); put("tabs", buildJsonArray { message.tabs.forEach { add(recordJson(it)) } }) }
            is Message.CobrowseFollow -> { put("sid", message.sid); put("on", message.on) }
            is Message.CobrowseView -> { put("sid", message.sid); put("gid", message.gid); put("fraction", message.fraction) }
        }
    }.toString()
}
