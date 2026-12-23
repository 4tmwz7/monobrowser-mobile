package com.voluene.monobrowser.userscripts

import kotlinx.serialization.json.JsonPrimitive

/**
 * Builds the JavaScript that runs one userscript in a page. Each script gets its own wrapper (and its own
 * document-start registration), so a syntax error in one never stops the others. The wrapper checks the frame's URL
 * against the script's patterns (the same regexes as [MatchPattern.applies]), waits for `@run-at`, and provides the GM
 * functions the script was granted ([GmShim]). Others are absent: a script that needs them fails on its own, the browser
 * shows them as unsupported. Pure.
 *
 * The wrapper itself is strict code and the script's functions are not inside it, so a page function the script calls
 * can reach neither the wrapper's text (the token) nor the GM functions through `caller` / `arguments`: the script takes
 * those from [HANDOVER], which exists only at document start, before the page's own code.
 */
object UserscriptInjector {
    /**
     * [deferToRunAt]: true at document start (the wrapper waits for DOMContentLoaded / load itself). [token]: the script's
     * secret for the app side of the GM functions; null when the page's code may already have run (no document-start
     * scripts): stored values and requests are then left out.
     */
    fun wrap(script: Userscript, source: String, deferToRunAt: Boolean = true, token: String? = null): String {
        val meta = script.meta
        val include = (meta.matches.mapNotNull(MatchPattern::matchRegex) + meta.includes.mapNotNull(MatchPattern::globRegex))
        val exclude = (meta.excludeMatches.mapNotNull(MatchPattern::matchRegex) + meta.excludes.mapNotNull(MatchPattern::globRegex))
        fun regexArray(list: List<String>) = list.joinToString(",", "[", "]") { "new RegExp(${js(it)},'i')" }
        val runAt = when {
            !deferToRunAt -> 0
            meta.runAt == RunAt.DOCUMENT_START -> 0
            meta.runAt == RunAt.DOCUMENT_END -> 1
            else -> 2
        }
        val info = "{script:{name:${js(meta.name)},namespace:${js(meta.namespace)},version:${js(meta.version)},description:${js(meta.description)}},scriptHandler:'MonoBrowser',version:'1'}"
        val shim = GmShim.script(info, token?.takeIf { t -> t.all { it.isLetterOrDigit() || it == '-' } }, GmApi.usesValues(meta), GmApi.usesRequests(meta))
        // The user's source sits alone between the wrapper lines; a trailing line comment in it cannot swallow the end.
        return """
(function(__make){
'use strict';
try{
var __u=String(location.href).split('#')[0];
if(!/^https?:/i.test(__u))return;
${if (meta.noFrames) "if(window.top!==window)return;" else ""}
var __in=${regexArray(include)},__ex=${regexArray(exclude)};
if(!__in.some(function(r){return r.test(__u);})||__ex.some(function(r){return r.test(__u);}))return;
var __key='__monoUS_'+${js(script.id)};
if(window[__key])return;
try{Object.defineProperty(window,__key,{value:true});}catch(e){window[__key]=true;}
$shim
Object.defineProperty(window,'$HANDOVER',{value:__api,configurable:true});
var __user=__make();
var __run=function(){try{__apply(__user,window,[]);}catch(e){__err('[userscript '+${js(meta.name)}+']',e);}};
var __at=$runAt;
if(__at===0)__run();
else if(__at===1){if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',__run,{once:true});else __run();}
else{var __idle=function(){setTimeout(__run,0);};if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',__idle,{once:true});else __idle();}
}catch(e){console.error('[userscript]',e);}
})(function(){
var __g=window.$HANDOVER;delete window.$HANDOVER;
var ${FUNCTIONS.joinToString(",") { "$it=__g.$it" }},unsafeWindow=window;
return function(){
$source
};
});
""".trimStart()
    }

    /** The wrapper hands the GM functions over to the script under this name, for a moment, at document start. */
    private const val HANDOVER = "__monoUSapi"

    /** Every name a script may use; one it was not granted is `undefined`. */
    private val FUNCTIONS = listOf(
        "GM", "GM_info", "GM_addStyle", "GM_log", "GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues", "GM_xmlhttpRequest",
    )

    /**
     * WebView `addDocumentStartJavaScript` origin rules narrowing injection to the hosts a script can match, so
     * site-specific scripts are not parsed or run on unrelated pages. Falls back to `setOf("*")` whenever a pattern
     * cannot be narrowed safely (e.g. `@include` globs/regexes, `<all_urls>`, wildcard host `*`, or non-standard host).
     */
    fun originRules(meta: UserscriptMeta): Set<String> {
        if (meta.includes.isNotEmpty()) return ALL_ORIGINS
        if (meta.matches.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>()
        for (raw in meta.matches) {
            val p = raw.trim()
            if (p == "<all_urls>") return ALL_ORIGINS
            if (MatchPattern.matchRegex(p) == null) continue
            val schemeEnd = p.indexOf("://")
            if (schemeEnd <= 0) return ALL_ORIGINS
            val scheme = p.substring(0, schemeEnd)
            val schemes = when (scheme) {
                "*" -> HTTP_AND_HTTPS
                "http", "https" -> listOf(scheme)
                // `wrap` only runs on http/https documents; file/ftp patterns never execute.
                "file", "ftp" -> continue
                else -> return ALL_ORIGINS
            }
            val rest = p.substring(schemeEnd + 3)
            val slash = rest.indexOf('/')
            if (slash < 0) return ALL_ORIGINS
            val host = rest.substring(0, slash)
            when {
                host == "*" -> return ALL_ORIGINS
                host.startsWith("*.") -> {
                    val base = host.substring(2).lowercase()
                    if (!isOriginHost(base)) return ALL_ORIGINS
                    for (s in schemes) {
                        // Chromium OriginMatcher's `*.base` matches subdomains only; include the apex too.
                        out.add("$s://$base")
                        out.add("$s://*.$base")
                    }
                }
                host.contains(':') -> {
                    val name = host.substringBefore(':').lowercase()
                    val port = host.substringAfter(':').toIntOrNull()
                    if (!isOriginHost(name) || port == null || port !in 1..65535) return ALL_ORIGINS
                    for (s in schemes) out.add("$s://$name:$port")
                }
                else -> {
                    val name = host.lowercase()
                    if (!isOriginHost(name)) return ALL_ORIGINS
                    for (s in schemes) out.add("$s://$name")
                }
            }
        }
        return out
    }

    private val ALL_ORIGINS = setOf("*")
    private val HTTP_AND_HTTPS = listOf("http", "https")

    private fun isOriginHost(host: String): Boolean {
        if (host.isEmpty() || host.startsWith('.') || host.endsWith('.') || host.contains("..")) return false
        return host.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '.' }
    }

    private fun js(text: String): String = JsonPrimitive(text).toString()
}
