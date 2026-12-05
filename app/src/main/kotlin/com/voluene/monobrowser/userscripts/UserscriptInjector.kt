package com.voluene.monobrowser.userscripts

import kotlinx.serialization.json.JsonPrimitive

/**
 * Builds the JavaScript that runs one userscript in a page. Each script gets its own wrapper (and its own
 * document-start registration), so a syntax error in one never stops the others. The wrapper checks the frame's URL
 * against the script's patterns (the same regexes as [MatchPattern.applies]), waits for `@run-at`, and provides the
 * small GM shim (`GM_addStyle`, `GM_info`, `GM.addStyle`, `GM.info`, `unsafeWindow`). Other `GM_*` APIs are absent:
 * a script that needs them fails on its own, the browser shows them as unsupported. Pure.
 */
object UserscriptInjector {
    /** [deferToRunAt]: true at document start (the wrapper waits for DOMContentLoaded / load itself). */
    fun wrap(script: Userscript, source: String, deferToRunAt: Boolean = true): String {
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
        // The user's source sits alone between the wrapper lines; a trailing line comment in it cannot swallow the end.
        return """
(function(){
try{
var __u=String(location.href).split('#')[0];
if(!/^https?:/i.test(__u))return;
${if (meta.noFrames) "if(window.top!==window)return;" else ""}
var __in=${regexArray(include)},__ex=${regexArray(exclude)};
if(!__in.some(function(r){return r.test(__u);})||__ex.some(function(r){return r.test(__u);}))return;
var __key='__monoUS_'+${js(script.id)};
if(window[__key])return;
try{Object.defineProperty(window,__key,{value:true});}catch(e){window[__key]=true;}
var __run=function(){
var GM_info=$info;
var GM_addStyle=function(css){var s=document.createElement('style');s.textContent=String(css);(document.head||document.documentElement).appendChild(s);return s;};
var GM={info:GM_info,addStyle:function(css){return Promise.resolve(GM_addStyle(css));}};
var unsafeWindow=window;
try{
$source
}catch(e){console.error('[userscript '+${js(meta.name)}+']',e);}
};
var __at=$runAt;
if(__at===0)__run();
else if(__at===1){if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',__run,{once:true});else __run();}
else{var __idle=function(){setTimeout(__run,0);};if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',__idle,{once:true});else __idle();}
}catch(e){console.error('[userscript]',e);}
})();
""".trimStart()
    }

    private fun js(text: String): String = JsonPrimitive(text).toString()
}
