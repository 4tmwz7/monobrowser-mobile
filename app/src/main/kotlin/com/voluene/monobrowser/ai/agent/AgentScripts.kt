package com.voluene.monobrowser.ai.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Scripts the agent runs in a page (`WebView.evaluateJavascript`) and the reading of what they return. The scripts only
 * read the page, except [fill], which sets the value of the text fields it was told to (through the native setter and
 * `input` / `change` events) and nothing else: it never focuses, clicks, presses a key or submits. They return a JSON
 * string. The parsers are pure and unit-tested; the scripts are heuristics and need trying on real pages.
 */
object AgentScripts {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Rows of the page's biggest table (`prices` = false) or, for `prices` (and when there is no table), of its products:
     * schema.org `Product` data when the page has it, else elements that look like prices with the title of their card.
     */
    fun table(prices: Boolean): String = """
        (function (prices) {
          var MAXR = 30, MAXC = 8;
          function T(e) { return (e.innerText || e.textContent || '').replace(/\s+/g, ' ').trim(); }
          function V(e) {
            var r = e.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0) return false;
            var s = getComputedStyle(e);
            return s.visibility !== 'hidden' && s.display !== 'none';
          }
          function cut(s, n) { s = String(s == null ? '' : s).replace(/\s+/g, ' ').trim(); return s.length > n ? s.slice(0, n - 1) + '…' : s; }
          var out = { kind: '', columns: [], rows: [] };
          if (!prices) {
            var best = null, bestN = 0;
            [].slice.call(document.querySelectorAll('table')).filter(V).forEach(function (t) {
              var n = t.rows.length * (t.rows[0] ? t.rows[0].cells.length : 0);
              if (n > bestN) { best = t; bestN = n; }
            });
            if (best && best.rows.length >= 2 && bestN >= 4) {
              var rows = [].slice.call(best.rows).slice(0, MAXR + 1).map(function (r) {
                return [].slice.call(r.cells).slice(0, MAXC).map(function (c) { return cut(T(c), 120); });
              });
              out.kind = 'table';
              if (best.rows[0].querySelector('th')) { out.columns = rows[0]; rows = rows.slice(1); }
              out.rows = rows.slice(0, MAXR);
              return JSON.stringify(out);
            }
          }
          var items = [];
          function walk(n) {
            if (!n) return;
            if (Array.isArray(n)) { n.forEach(walk); return; }
            if (typeof n !== 'object') return;
            var t = n['@type'], ts = Array.isArray(t) ? t : [t];
            if (ts.indexOf('Product') >= 0) {
              var o = n.offers; if (Array.isArray(o)) o = o[0];
              var p = o && (o.price != null ? o.price : (o.lowPrice != null ? o.lowPrice : (o.priceSpecification && o.priceSpecification.price)));
              if (p != null) items.push([cut(n.name || '', 120), cut(String(p) + ' ' + ((o && o.priceCurrency) || ''), 30)]);
            }
            if (n['@graph']) walk(n['@graph']);
            if (n.itemListElement) walk(n.itemListElement);
            if (n.item) walk(n.item);
            if (n.mainEntity) walk(n.mainEntity);
          }
          [].slice.call(document.querySelectorAll('script[type="application/ld+json"]')).slice(0, 20).forEach(function (s) {
            try { walk(JSON.parse(s.textContent)); } catch (e) {}
          });
          if (items.length) { out.kind = 'products'; out.columns = ['name', 'price']; out.rows = items.slice(0, MAXR); return JSON.stringify(out); }
          var RE = /(\d[\d\s.,\u00a0]*\d|\d)\s?(zł|zl|PLN|€|EUR|USD|£|GBP)|[€£]\s?\d[\d\s.,\u00a0]*\d/i;
          var cands = [].slice.call(document.body.querySelectorAll('span,div,p,strong,b,ins,li,a,td,em,[itemprop=price],[class*=price],[class*=cena]')).slice(0, 4000);
          var rows2 = [], keys = {};
          for (var i = 0; i < cands.length && rows2.length < MAXR; i++) {
            var e = cands[i];
            if (e.children.length > 3) continue;
            // Pre-filter with layout-free textContent before forcing reflow via V(e) / innerText.
            var raw = (e.textContent || '').replace(/\s+/g, ' ').trim();
            if (raw.length < 2 || raw.length > 60 || !RE.test(raw) || !V(e)) continue;
            var tx = T(e);
            if (tx.length < 2 || tx.length > 40 || !RE.test(tx)) continue;
            if (e.closest('del,s,strike,[class*=old-price],[class*=price-old],[class*=strike],[class*=was-price]')) continue;
            var card = null, p = e;
            for (var up = 0; up < 6 && p.parentElement && p.parentElement !== document.body; up++) {
              p = p.parentElement;
              var l = (p.textContent || '').replace(/\s+/g, ' ').trim().length;
              if (l > 300) break;
              if (l > tx.length + 8) card = p;
            }
            var title = '';
            if (card) {
              var h = card.querySelector('h1,h2,h3,h4,[class*=title],[class*=name],a[title],a');
              if (h) title = T(h);
              if (!title || RE.test(title)) title = T(card).replace(tx, '');
            }
            if (!title) title = document.title;
            title = cut(title, 100);
            var k = title + '|' + tx;
            if (keys[k]) continue;
            keys[k] = 1;
            rows2.push([title, cut(tx, 30)]);
          }
          if (rows2.length) { out.kind = 'prices'; out.columns = ['name', 'price']; out.rows = rows2; }
          return JSON.stringify(out);
        })($prices)
    """.trimIndent()

    /** The enumeration shared by [FIELDS] and [fill]: visible, enabled, writable text-like fields in page order, keys `f1`, `f2` ... */
    private const val ENUM = """
        function enumFields() {
          var res = [], n = 0, els = document.querySelectorAll('input,textarea');
          for (var i = 0; i < els.length && i < 400 && res.length < 40; i++) {
            var el = els[i], tag = el.tagName.toLowerCase(), type = (el.getAttribute('type') || 'text').toLowerCase();
            if (tag === 'input' && ['text', 'email', 'tel', 'url', 'search', 'number'].indexOf(type) < 0) continue;
            if (el.disabled || el.readOnly) continue;
            var r = el.getBoundingClientRect();
            if (r.width <= 0 || r.height <= 0) continue;
            var cs = getComputedStyle(el);
            if (cs.visibility === 'hidden' || cs.display === 'none') continue;
            var label = '';
            if (el.labels && el.labels.length) label = el.labels[0].innerText || '';
            if (!label) label = el.getAttribute('aria-label') || el.placeholder || el.name || el.id || '';
            label = label.replace(/\s+/g, ' ').trim().slice(0, 60);
            n++;
            res.push({ el: el, k: 'f' + n, l: label, t: tag === 'textarea' ? 'textarea' : type, f: !!el.value,
                       s: (el.name || el.id || '') + '|' + type, a: el.getAttribute('autocomplete') || '' });
          }
          return res;
        }
    """

    /** The fillable fields as JSON `[{k,l,t,f,s,a}]`; never a value. */
    val FIELDS: String = "(function(){" + ENUM + """
          return JSON.stringify(enumFields().map(function (x) { return { k: x.k, l: x.l, t: x.t, f: x.f, s: x.s, a: x.a }; }));
        })()"""

    /** Sets the fields named in [values] (key and signature must still match the page); evaluates to how many were set. */
    fun fill(values: List<FormValue>): String {
        val list = JsonArray(values.map { JsonObject(mapOf("k" to JsonPrimitive(it.key), "s" to JsonPrimitive(it.signature), "v" to JsonPrimitive(it.value))) })
        val literal = list.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
        return "(function(vals){" + ENUM + """
          var fs = enumFields(), done = 0;
          vals.forEach(function (v) {
            var f = null;
            for (var i = 0; i < fs.length; i++) if (fs[i].k === v.k) f = fs[i];
            if (!f || f.s !== v.s) return;
            var el = f.el;
            var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
            var d = Object.getOwnPropertyDescriptor(proto, 'value');
            if (d && d.set) d.set.call(el, v.v); else el.value = v.v;
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
            done++;
          });
          return done;
        })($literal)"""
    }

    // --- Reading what the scripts return (evaluateJavascript hands back a JSON-encoded string, or null) ---

    /** The script's string result, or null. */
    internal fun unwrap(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "null") return null
        val element = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
        return if (element is JsonPrimitive && element.isString) element.content else text
    }

    fun parseTable(raw: String?): TableData? {
        val obj = unwrap(raw)?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return null
        fun rows(e: JsonElement?): List<List<String>> = (e as? JsonArray).orEmpty().mapNotNull { row ->
            (row as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }?.take(AgentLimits.MAX_TABLE_COLUMNS)
        }
        val rows = rows(obj["rows"]).filter { r -> r.any { it.isNotBlank() } }.take(AgentLimits.MAX_TABLE_ROWS)
        if (rows.isEmpty()) return null
        return TableData(rows(JsonArray(listOfNotNull(obj["columns"]))).firstOrNull().orEmpty(), rows)
    }

    fun parseFields(raw: String?): List<FormField>? {
        val array = unwrap(raw)?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } as? JsonArray ?: return null
        return array.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val key = o.str("k") ?: return@mapNotNull null
            FormField(
                key = key, label = o.str("l").orEmpty(), type = o.str("t").orEmpty().lowercase(),
                filled = (o["f"] as? JsonPrimitive)?.booleanOrNull == true, signature = o.str("s").orEmpty(), autocomplete = o.str("a").orEmpty(),
            )
        }
    }

    /** How many fields [fill] set. */
    fun parseCount(raw: String?): Int = unwrap(raw)?.trim()?.toIntOrNull() ?: (raw?.trim()?.toIntOrNull() ?: 0)
}
