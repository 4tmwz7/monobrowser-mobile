package com.voluene.monobrowser.browser

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * JavaScript of the per-site page zoom: CSS `zoom` on the root element (the layout is re-flowed at the new zoom, like
 * desktop Chrome's page zoom). Set with `!important` so the page's own styles cannot override it, and re-asserted if a
 * script rewrites the root's `style` (also when the script started before the root element existed). 100 % never
 * reaches a page: no script for it, and a change back to 100 % only undoes what this script set (the page's own inline
 * `zoom`, if it had one, is put back).
 */
object PageZoomScript {
    /** The state of the zoom on a document (a non-enumerable property, so pages do not see it when iterating). */
    private const val KEY = "'__monoPageZoom'"

    /** The statements that set (or, for 100, remove) the zoom of the current document to the percentage in [expr]. */
    private fun body(expr: String): String = """
var p=$expr,d=document,s=d[$KEY];
function put(){var e=d.documentElement;if(!e||!s)return false;
var v=e.style.getPropertyValue('zoom'),r=e.style.getPropertyPriority('zoom');
var mine=r==='important'&&s.l!==null&&parseFloat(v)===parseFloat(s.l);
if(s.z===1){if(s.b){if(mine){if(s.b[0])e.style.setProperty('zoom',s.b[0],s.b[1]);else e.style.removeProperty('zoom')}s.b=null}s.l=null;return true}
if(!mine||parseFloat(v)!==s.z){if(!mine)s.b=[v,r];s.l=String(s.z);e.style.setProperty('zoom',s.l,'important')}
return true}
function watch(){if(!s.o&&s.z!==1&&d.documentElement){s.o=new MutationObserver(put);s.o.observe(d.documentElement,{attributes:true,attributeFilter:['style']})}}
if(!s){if(p===100)return;s={z:1,o:null,w:null,b:null,l:null};Object.defineProperty(d,$KEY,{value:s,configurable:true})}
s.z=p/100;
if(!put()&&!s.w){s.w=new MutationObserver(function(){if(put()){s.w.disconnect();s.w=null;watch()}});s.w.observe(d,{childList:true})}
if(s.z===1){if(s.o){s.o.disconnect();s.o=null}return}
watch();
"""

    /** Sets (or, for 100, removes) the zoom of the document that is showing now. */
    fun apply(percent: Int): String = "(function(){try{${body(percent.toString())}}catch(e){}})()"

    /**
     * Document-start script for the sites in [zooms] (host without "www." to percent): the main frame applies the zoom
     * of its own host, any other page or frame is left alone. Null when no site has a zoom. The map lives in the
     * script's closure, so a page cannot read other sites' zoom.
     */
    fun documentStart(zooms: Map<String, Int>): String? {
        if (zooms.isEmpty()) return null
        val map = JsonObject(zooms.mapValues { JsonPrimitive(it.value) })
        return "(function(){try{if(window.top!==window)return;var m=$map,h=location.hostname.toLowerCase();" +
            "if(h.indexOf('www.')===0)h=h.slice(4);if(!m[h]||m[h]===100)return;" +
            "(function(){${body("m[h]")}})()}catch(e){}})()"
    }
}
