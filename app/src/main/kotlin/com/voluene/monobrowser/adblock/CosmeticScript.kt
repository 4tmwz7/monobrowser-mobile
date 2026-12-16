package com.voluene.monobrowser.adblock

/**
 * JavaScript used for cosmetic filtering. Pure string builders (unit-tested for escaping).
 *
 * Styles are applied through constructable stylesheets (`adoptedStyleSheets`) when available, because
 * they are not subject to the page's CSP `style-src`; a `<style>` element is the fallback.
 */
object CosmeticScript {
    const val BRIDGE_NAME = "MonoAdblock"
    const val GENERIC_BRIDGE = "__monoAdblockMsg"

    /** JS string literal (double-quoted) safe to embed in a script, including inside HTML. */
    fun jsString(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                ' ' -> sb.append("\\u2028")
                ' ' -> sb.append("\\u2029")
                '<' -> sb.append("\\u003c")
                else -> if (c < ' ') sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** One-shot snippet for per-navigation injection (fallback when document-start scripts are unsupported). */
    fun inject(css: String): String =
        "(function(){try{var css=${jsString(css)};var s=window.__monoAdblockSheet;" +
            "if(!s&&window.CSSStyleSheet&&document.adoptedStyleSheets!==undefined){try{s=new CSSStyleSheet();" +
            "document.adoptedStyleSheets=document.adoptedStyleSheets.concat([s]);window.__monoAdblockSheet=s;}catch(e){s=null;}}" +
            "if(s&&s.replaceSync){s.replaceSync(css);return;}" +
            "var st=document.getElementById('__mono_adblock_css');if(!st){st=document.createElement('style');st.id='__mono_adblock_css';" +
            "(document.head||document.documentElement).appendChild(st);}st.textContent=css;}catch(e){}})();"

    /** Runs [js] (scriptlets from the engine) as one function: its helpers stay out of the page, a failure stays silent. */
    fun wrapScriptlets(js: String): String = "(function(){try{\n" + js + "\n}catch(e){}})();"

    /**
     * Static document-start script (runs in every frame before page scripts). Asks the native bridge
     * (`window.MonoAdblock`, see [RustAdBlocker]) for hostname CSS, then keeps asking for generic
     * class/id selectors as the DOM grows. The bridge returns "" when blocking is off for the site.
     *
     * Scriptlets (`##+js`) run first, in the page's own world and before any page script, through an indirect `eval`:
     * a document-start script is not subject to the page's CSP, but `eval` is, so a strict `script-src` without
     * `unsafe-eval` makes it throw. Then the main frame asks the bridge to run them with `evaluateJavascript` (not
     * subject to CSP, a moment later); frames of such pages get no scriptlets.
     */
    val DOCUMENT_START: String = """
(function(){
  try {
    var b = window.$BRIDGE_NAME;
    if (!b || window.__monoAdblock) return;
    var href = location.href;
    if (!/^https?:/i.test(href)) return;
    window.__monoAdblock = true;
    var js = '', initialCss = '', genericHide = false;
    if (b.cosmeticStart) {
      var pack = b.cosmeticStart(href);
      if (!pack) return;
      var i1 = pack.indexOf(':');
      var i2 = i1 > 0 ? pack.indexOf(':', i1 + 1) : -1;
      if (i2 < 0) return;
      genericHide = pack.charCodeAt(0) === 49;
      var sLen = parseInt(pack.slice(i1 + 1, i2), 10) || 0;
      var sStart = i2 + 1;
      js = sLen > 0 ? pack.slice(sStart, sStart + sLen) : '';
      initialCss = pack.slice(sStart + sLen);
    } else {
      js = b.injectedScript ? b.injectedScript(href) : '';
      initialCss = b.cosmeticCss ? b.cosmeticCss(href) : '';
    }
    if (js) {
      try { (0, eval)('(function(){try{\n' + js + '\n}catch(e){}})();'); }
      catch (e) { if (window === window.top && b.scriptletsRefused) b.scriptletsRefused(href); }
    }
    var hasAdopted = !!(window.CSSStyleSheet && document.adoptedStyleSheets !== undefined);
    var sheet = null, genSheet = null, fallback = null;
    function applyInitial(css) {
      if (!css) return;
      if (hasAdopted) {
        try {
          sheet = new CSSStyleSheet();
          sheet.replaceSync(css);
          document.adoptedStyleSheets = document.adoptedStyleSheets.concat([sheet]);
          return;
        } catch (e) { sheet = null; hasAdopted = false; }
      }
      if (!fallback) {
        fallback = document.createElement('style');
        (document.head || document.documentElement).appendChild(fallback);
      }
      fallback.appendChild(document.createTextNode(css));
    }
    function applyGeneric(css) {
      if (!css) return;
      if (hasAdopted) {
        try {
          if (!genSheet) {
            genSheet = new CSSStyleSheet();
            document.adoptedStyleSheets = document.adoptedStyleSheets.concat([genSheet]);
          }
          var lines = css.split('\n');
          for (var i = 0; i < lines.length; i++) {
            var r = lines[i];
            if (r) { try { genSheet.insertRule(r, genSheet.cssRules.length); } catch (e) {} }
          }
          return;
        } catch (e) { genSheet = null; hasAdopted = false; }
      }
      if (!fallback) {
        fallback = document.createElement('style');
        (document.head || document.documentElement).appendChild(fallback);
      }
      fallback.appendChild(document.createTextNode(css));
    }
    applyInitial(initialCss);
    if (genericHide) return;
    var seenC = Object.create(null), seenI = Object.create(null);
    var hasSet = typeof Set === 'function';
    var pendingSub = hasSet ? new Set() : [], pendingAttr = hasSet ? new Set() : [], pendingChunks = [];
    var timer = 0, idle = 0, firstFlush = true;
    var gm = window.$GENERIC_BRIDGE;
    var hasGm = !!(gm && typeof gm.postMessage === 'function');
    if (hasGm) {
      try { gm.onmessage = function (e) { if (e && e.data) applyGeneric(e.data); }; } catch (e) { hasGm = false; }
    }
    function runIdle() {
      timer = 0;
      if (!firstFlush && window.requestIdleCallback) {
        idle = window.requestIdleCallback(flush, { timeout: 300 });
      } else {
        flush();
      }
    }
    function schedule(fast) {
      if (timer || idle) return;
      if (fast) {
        if (window.requestIdleCallback) idle = window.requestIdleCallback(flush, { timeout: 150 });
        else timer = setTimeout(flush, 50);
      } else {
        timer = setTimeout(runIdle, firstFlush ? 250 : 350);
      }
    }
    function queueSub(n) {
      if (!n || n.nodeType !== 1) return;
      if (hasSet) pendingSub.add(n); else pendingSub.push(n);
      schedule(false);
    }
    function queueAttr(n) {
      if (!n || n.nodeType !== 1) return;
      if (hasSet) pendingAttr.add(n); else pendingAttr.push(n);
      schedule(false);
    }
    var MAX_NODES = 2000;
    function flush() {
      timer = 0;
      idle = 0;
      firstFlush = false;
      var cs = [], is = [], visited = 0, more = false;
      function visit(el) {
        visited++;
        var id = el.id;
        if (id && !seenI[id]) { seenI[id] = 1; is.push(id); }
        var cl = el.classList;
        if (cl && cl.length) for (var i = 0; i < cl.length; i++) { var c = cl[i]; if (!seenC[c]) { seenC[c] = 1; cs.push(c); } }
      }
      if (pendingChunks.length) {
        var nextChunks = [];
        for (var c = 0; c < pendingChunks.length; c++) {
          var pair = pendingChunks[c], list = pair[0], idx = pair[1];
          if (visited >= MAX_NODES) { nextChunks.push(pair); more = true; continue; }
          for (; idx < list.length; idx++) {
            if (visited >= MAX_NODES) { nextChunks.push([list, idx]); more = true; break; }
            if (list[idx].isConnected) visit(list[idx]);
          }
        }
        pendingChunks = nextChunks;
      }
      if (visited < MAX_NODES) {
        var subs = pendingSub, attrs = pendingAttr;
        pendingSub = hasSet ? new Set() : [];
        pendingAttr = hasSet ? new Set() : [];
        if (hasSet) {
          attrs.forEach(function (el) {
            if (visited >= MAX_NODES) { pendingAttr.add(el); more = true; return; }
            if (el.isConnected && !subs.has(el)) visit(el);
          });
          subs.forEach(function (n) {
            if (visited >= MAX_NODES) { pendingSub.add(n); more = true; return; }
            if (!n.isConnected) return;
            for (var p = n.parentNode; p; p = p.parentNode) { if (subs.has(p)) return; }
            visit(n);
            if (n.firstElementChild && n.querySelectorAll) {
              var all = n.querySelectorAll('[class],[id]');
              for (var j = 0; j < all.length; j++) {
                if (visited >= MAX_NODES) { pendingChunks.push([all, j]); more = true; break; }
                visit(all[j]);
              }
            }
          });
        } else {
          for (var a = 0; a < attrs.length; a++) {
            var el = attrs[a];
            if (el.isConnected) visit(el);
          }
          for (var k = 0; k < subs.length; k++) {
            var n = subs[k];
            if (!n.isConnected) continue;
            visit(n);
            if (n.firstElementChild && n.querySelectorAll) {
              var all = n.querySelectorAll('[class],[id]');
              for (var j = 0; j < all.length; j++) visit(all[j]);
            }
          }
        }
      } else if ((hasSet ? pendingSub.size + pendingAttr.size : pendingSub.length + pendingAttr.length) > 0) {
        more = true;
      }
      if (more) schedule(true);
      if (cs.length || is.length) {
        if (hasGm) gm.postMessage(href + '\u0000' + cs.join('\n') + '\u0000' + is.join('\n'));
        else applyGeneric(b.genericCss(href, cs.join('\n'), is.join('\n')));
      }
    }
    function start() {
      var root = document.documentElement;
      if (!root) return false;
      queueSub(root);
      new MutationObserver(function (ms) {
        for (var i = 0; i < ms.length; i++) {
          var m = ms[i];
          if (m.type === 'attributes') queueAttr(m.target);
          else for (var j = 0; j < m.addedNodes.length; j++) queueSub(m.addedNodes[j]);
        }
      }).observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'id'] });
      return true;
    }
    if (!start()) document.addEventListener('DOMContentLoaded', start, { once: true });
  } catch (e) {}
})();
""".trimIndent()
}
