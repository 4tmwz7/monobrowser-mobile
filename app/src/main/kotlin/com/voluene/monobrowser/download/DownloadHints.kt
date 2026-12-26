package com.voluene.monobrowser.download

/**
 * The WebView tells nothing about a link's `download="name"` attribute, so a script in the page notes it when the link is
 * clicked (also for links that are not in the document) and hands it over through the download bridge.
 */
object DownloadNameScript {
    /** An address is told apart by its start and length: a `data:` one can be megabytes. */
    private const val KEY_CHARS = 512

    fun key(url: String): String = if (url.length > KEY_CHARS) url.take(KEY_CHARS) + "#" + url.length else url

    /** Document-start script. It only reads, never throws, and leaves what the page does as it was. */
    val script: String = """
        (function () {
          try {
            if (location.protocol !== 'http:' && location.protocol !== 'https:') return;
            var early = window.${BlobDownload.BRIDGE};
            var proto = window.HTMLAnchorElement && window.HTMLAnchorElement.prototype;
            if (!proto) return;
            var apply = Reflect.apply, Url = URL, origin = location.origin, Str = String;
            var note = function (a) {
              try {
                if (!a || !a.hasAttribute('download')) return;
                var name = Str(a.getAttribute('download') || '');
                var href = a.href;
                if (!name || typeof href !== 'string' || !href) return;
                var scheme = href.slice(0, 5).toLowerCase();
                if (scheme !== 'blob:' && scheme !== 'data:' && new Url(href).origin !== origin) return;
                if (href.length > $KEY_CHARS) href = href.slice(0, $KEY_CHARS) + '#' + href.length;
                var bridge = early || window.${BlobDownload.BRIDGE};
                bridge.name(href, name.slice(0, 300));
              } catch (e) {}
            };
            window.addEventListener('click', function (event) {
              try {
                var path = event.composedPath();
                for (var i = 0; i < path.length; i++) {
                  var tag = path[i] && path[i].tagName;
                  if (tag === 'A' || tag === 'a' || tag === 'AREA') { note(path[i]); break; }
                }
              } catch (e) {}
            }, true);
            var click = proto.click, dispatch = proto.dispatchEvent;
            var wrap = function (name, value) {
              Object.defineProperty(proto, name, { configurable: true, enumerable: true, writable: true, value: value });
            };
            wrap('click', function () { note(this); return apply(click, this, arguments); });
            wrap('dispatchEvent', function (event) {
              try { if (event && event.type === 'click') note(this); } catch (e) {}
              return apply(dispatch, this, arguments);
            });
          } catch (e) {}
        })();
    """.trimIndent()
}

/** The names noted in one WebView, the last [MAX] of them. Thread-safe (the bridge is called on a WebView thread). */
class DownloadHints {
    private val names = LinkedHashMap<String, String>()

    /** [key]: see [DownloadNameScript.key]. */
    @Synchronized
    fun put(key: String, name: String) {
        val clean = BlobDownload.sanitize(name) ?: return
        if (key.length > MAX_KEY) return
        names.remove(key)
        names[key] = clean
        if (names.size > MAX) names.remove(names.keys.first())
    }

    /** The name for [url], once. */
    @Synchronized
    fun take(url: String): String? = names.remove(DownloadNameScript.key(url))

    private companion object {
        const val MAX = 16
        const val MAX_KEY = 600
    }
}
