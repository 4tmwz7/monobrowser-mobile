package com.voluene.monobrowser.handoff

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * JavaScript evaluated inside web pages to capture and restore scroll position, form values and media time.
 * GENERATED TEXT: these strings are byte-identical to src/main/handoff/page-scripts.ts in the desktop app.
 */
object HandoffScripts {
    /** Evaluates to a JSON string { scroll, forms, media }. Form values are only captured by [CAPTURE_WITH_FORMS]. */
    val CAPTURE_WITH_FORMS: String = """(() => {
  const out = { scroll: null, forms: [], media: [] };
  try {
    const root = document.scrollingElement || document.documentElement;
    const max = Math.max(0, root.scrollHeight - window.innerHeight);
    const y = window.scrollY || root.scrollTop || 0;
    const fraction = max > 0 ? Math.min(1, Math.max(0, y / max)) : 0;
    let anchor = null, bestTop = -Infinity;
    const ids = document.querySelectorAll('[id]');
    const n = Math.min(ids.length, 3000);
    for (let i = 0; i < n; i++) {
      const el = ids[i];
      if (!el.id || el.id.length > 256) continue;
      const r = el.getBoundingClientRect();
      if (r.height <= 0 || r.height > window.innerHeight || r.top > 1 || r.bottom <= 0) continue;
      if (r.top > bestTop) { bestTop = r.top; anchor = { id: el.id, offset: Math.round(-r.top) }; }
    }
    out.scroll = { fraction, anchor };
  } catch (e) {}
  try {
    const sensitive = /pass(word|wd)?|pwd|cvv|cvc|card.?(num|no)|ccnum|iban|otp|secret|token|\bpin\b|ssn|2fa|mfa/i;
    const skipTypes = ['password', 'hidden', 'file', 'button', 'submit', 'reset', 'image', 'color', 'range'];
    const controls = Array.from(document.querySelectorAll('input, textarea, select'));
    controls.forEach((c, i) => {
      if (out.forms.length >= 100) return;
      const tag = c.tagName.toLowerCase();
      const type = tag === 'input' ? (c.type || 'text').toLowerCase() : tag;
      if (skipTypes.includes(type) || c.disabled || c.readOnly) return;
      const ac = (c.getAttribute('autocomplete') || '').toLowerCase();
      if (/(^|\s)(cc-|current-password|new-password|one-time-code)/.test(ac)) return;
      if (sensitive.test((c.name || '') + ' ' + (c.id || ''))) return;
      if (c.offsetParent === null && getComputedStyle(c).position !== 'fixed') return;
      const entry = { i, id: c.id || null, name: c.name || null, type };
      if (type === 'checkbox' || type === 'radio') { if (!c.checked) return; entry.checked = true; }
      else { const value = String(c.value || ''); if (!value || value.length > 4096) return; entry.value = value; }
      out.forms.push(entry);
    });
  } catch (e) {}
  try {
    Array.from(document.querySelectorAll('video, audio')).slice(0, 16).forEach((m, i) => {
      if (m.currentTime > 1) out.media.push({ i, tag: m.tagName.toLowerCase(), src: String(m.currentSrc || m.src || '').slice(0, 2048), t: m.currentTime, d: isFinite(m.duration) ? m.duration : null, paused: m.paused });
    });
  } catch (e) {}
  return JSON.stringify(out);
})()"""

    val CAPTURE_NO_FORMS: String = """(() => {
  const out = { scroll: null, forms: [], media: [] };
  try {
    const root = document.scrollingElement || document.documentElement;
    const max = Math.max(0, root.scrollHeight - window.innerHeight);
    const y = window.scrollY || root.scrollTop || 0;
    const fraction = max > 0 ? Math.min(1, Math.max(0, y / max)) : 0;
    let anchor = null, bestTop = -Infinity;
    const ids = document.querySelectorAll('[id]');
    const n = Math.min(ids.length, 3000);
    for (let i = 0; i < n; i++) {
      const el = ids[i];
      if (!el.id || el.id.length > 256) continue;
      const r = el.getBoundingClientRect();
      if (r.height <= 0 || r.height > window.innerHeight || r.top > 1 || r.bottom <= 0) continue;
      if (r.top > bestTop) { bestTop = r.top; anchor = { id: el.id, offset: Math.round(-r.top) }; }
    }
    out.scroll = { fraction, anchor };
  } catch (e) {}
  
  try {
    Array.from(document.querySelectorAll('video, audio')).slice(0, 16).forEach((m, i) => {
      if (m.currentTime > 1) out.media.push({ i, tag: m.tagName.toLowerCase(), src: String(m.currentSrc || m.src || '').slice(0, 2048), t: m.currentTime, d: isFinite(m.duration) ? m.duration : null, paused: m.paused });
    });
  } catch (e) {}
  return JSON.stringify(out);
})()"""

    val SCROLL_FRACTION: String = """(() => {
  const root = document.scrollingElement || document.documentElement;
  const max = Math.max(0, root.scrollHeight - window.innerHeight);
  return max > 0 ? Math.min(1, Math.max(0, (window.scrollY || root.scrollTop || 0) / max)) : 0;
})()"""

    fun scrollTo(fraction: Double): String = """(() => {
  const root = document.scrollingElement || document.documentElement;
  const max = Math.max(0, root.scrollHeight - window.innerHeight);
  window.scrollTo(0, __F__ * max);
})()""".replace("__F__", fraction.coerceIn(0.0, 1.0).toString())

    private const val RESTORE_TEMPLATE_MARK = "__DATA__"
    private val RESTORE_TEMPLATE: String = """((data) => {
  const state = window.__mbHandoff || (window.__mbHandoff = { y: null });
  try {
    if (data.scroll && (state.y === null || Math.abs((window.scrollY || 0) - state.y) < 4)) {
      const root = document.scrollingElement || document.documentElement;
      const max = Math.max(0, root.scrollHeight - window.innerHeight);
      let target = data.scroll.fraction * max;
      if (data.scroll.anchor) {
        const el = document.getElementById(data.scroll.anchor.id);
        if (el) target = el.getBoundingClientRect().top + (window.scrollY || 0) + data.scroll.anchor.offset;
      }
      window.scrollTo(0, Math.max(0, Math.min(max, target)));
      state.y = window.scrollY || 0;
    }
  } catch (e) {}
  try {
    const controls = Array.from(document.querySelectorAll('input, textarea, select'));
    (data.forms || []).forEach((f) => {
      let c = (f.id && document.getElementById(f.id)) || (f.name && controls.find((x) => x.name === f.name)) || controls[f.i];
      if (!c) return;
      const tag = c.tagName.toLowerCase();
      const type = tag === 'input' ? (c.type || 'text').toLowerCase() : tag;
      if (type !== f.type || type === 'password' || type === 'hidden' || type === 'file') return;
      if (f.checked) { if (!c.checked) { c.checked = true; c.dispatchEvent(new Event('change', { bubbles: true })); } return; }
      if (typeof f.value !== 'string' || c.value) return; // never overwrite what the user already typed
      const proto = tag === 'textarea' ? HTMLTextAreaElement.prototype : tag === 'select' ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, 'value');
      if (setter && setter.set) setter.set.call(c, f.value); else c.value = f.value;
      c.dispatchEvent(new Event('input', { bubbles: true }));
      c.dispatchEvent(new Event('change', { bubbles: true }));
    });
  } catch (e) {}
  try {
    const media = Array.from(document.querySelectorAll('video, audio'));
    (data.media || []).forEach((m) => {
      const el = media[m.i];
      if (!el || el.tagName.toLowerCase() !== m.tag) return;
      const seek = () => { try { el.currentTime = m.t; } catch (e) {} };
      if (el.readyState >= 1) seek(); else el.addEventListener('loadedmetadata', seek, { once: true });
    });
  } catch (e) {}
})(__DATA__)"""

    /** Restores scroll, form values and media position of a handed-off tab. Safe to run several times. */
    fun restore(tab: HandoffTab): String {
        val data = buildJsonObject {
            if (tab.scroll != null) put("scroll", buildJsonObject {
                put("fraction", tab.scroll.fraction)
                if (tab.scroll.anchorId != null) put("anchor", buildJsonObject { put("id", tab.scroll.anchorId); put("offset", tab.scroll.anchorOffset) })
                else put("anchor", kotlinx.serialization.json.JsonNull)
            } ) else put("scroll", kotlinx.serialization.json.JsonNull)
            put("forms", Protocol.tabJson(tab.copy(media = emptyList()))["forms"] ?: buildJsonArray { })
            put("media", Protocol.tabJson(tab.copy(forms = emptyList()))["media"] ?: buildJsonArray { })
        }.toString().replace("<", "\\u003c")
        return RESTORE_TEMPLATE.replace(RESTORE_TEMPLATE_MARK, data)
    }

    /** Delays (ms after load) at which the restore script runs: pages often build their DOM late. */
    val RESTORE_DELAYS_MS: List<Long> = listOf(0L, 900L, 2800L)
}
