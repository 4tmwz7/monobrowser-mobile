package com.voluene.monobrowser.browser

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The seed of a site's fingerprint noise: HMAC-SHA256 over the site's identity and the browsing session, keyed with a
 * secret that is made once per install and never leaves the app. Same site + same session = same seed (a page cannot see
 * the noise change between loads, which would give it away), another site or another session = another seed (two sites
 * cannot compare their readings). Private tabs get their own seeds, so a private visit is not linked to a normal one.
 */
object FingerprintSeed {
    const val HEX_LENGTH = 32

    /** 32 hex digits (128 bits) for [site] in [session]. Pure; [secret] is any non-empty byte string. */
    fun derive(secret: ByteArray, site: String, session: String, isPrivate: Boolean): String {
        require(secret.isNotEmpty()) { "empty secret" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        val message = "monobrowser-fp-v1|${if (isPrivate) "p" else "n"}|$session|$site"
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).take(HEX_LENGTH / 2).joinToString("") { "%02x".format(it) }
    }

    fun isValid(seed: String): Boolean = seed.length == HEX_LENGTH && seed.all { it in '0'..'9' || it in 'a'..'f' }
}

/**
 * The document-start script that makes browser fingerprinting less useful (see [FingerprintController]): small
 * deterministic noise on canvas readbacks, WebGL pixels and renderer strings, audio data, and coarser CPU / memory /
 * screen numbers. It runs in every frame, so a third-party frame sees the seed of the page it is embedded in.
 *
 * Built to stay out of the way: nothing global is defined, every patch is in its own try block, replaced functions are
 * method-shorthand functions (no `prototype`, same `name` and `length` as the native one) and `Function.prototype.toString`
 * answers with the native source text for them, canvas readbacks of big canvases and big audio buffers are left alone,
 * the noise is one step of one colour channel on a small share of the pixels, so pictures stay the same to the eye.
 */
object FingerprintScript {
    /** Canvases above this many pixels are never touched (fingerprinting probes are small; large canvases are apps/games). */
    const val MAX_CANVAS_PIXELS = 1 shl 18

    /** Audio buffers above this many samples are never touched (decoded music, not a fingerprinting probe). */
    const val MAX_AUDIO_SAMPLES = 1 shl 16

    const val WEBGL_VENDOR = "Google Inc."
    const val WEBGL_RENDERER = "ANGLE (Android, Generic GPU, OpenGL ES 3.0)"

    /** Hardware concurrency and device memory are reported as at most this. */
    const val MAX_CORES = 4
    const val MAX_MEMORY_GB = 4

    /** Screen sizes are rounded up to a multiple of this many CSS pixels. */
    const val SCREEN_STEP = 50

    private const val SEED_MARK = "__SEED__"

    /** The script for [seed] (see [FingerprintSeed.derive]). */
    fun generate(seed: String): String {
        require(FingerprintSeed.isValid(seed)) { "bad seed" }
        return TEMPLATE_PREFIX + seed + TEMPLATE_SUFFIX
    }

    private val PREPARED_TEMPLATE: String by lazy {
        TEMPLATE
            .replace("__MAX_PIXELS__", MAX_CANVAS_PIXELS.toString())
            .replace("__MAX_SAMPLES__", MAX_AUDIO_SAMPLES.toString())
            .replace("__GL_VENDOR__", WEBGL_VENDOR)
            .replace("__GL_RENDERER__", WEBGL_RENDERER)
            .replace("__MAX_CORES__", MAX_CORES.toString())
            .replace("__MAX_MEMORY__", MAX_MEMORY_GB.toString())
            .replace("__SCREEN_STEP__", SCREEN_STEP.toString())
    }
    private val TEMPLATE_PREFIX: String by lazy { PREPARED_TEMPLATE.substringBefore(SEED_MARK) }
    private val TEMPLATE_SUFFIX: String by lazy { PREPARED_TEMPLATE.substringAfter(SEED_MARK) }

    private val TEMPLATE = """
(function () {
  'use strict';
  var seedHex = '__SEED__';
  var S = [
    parseInt(seedHex.slice(0, 8), 16) | 0, parseInt(seedHex.slice(8, 16), 16) | 0,
    parseInt(seedHex.slice(16, 24), 16) | 0, parseInt(seedHex.slice(24, 32), 16) | 0
  ];
  var imul = Math.imul, dp = Object.defineProperty, gopd = Object.getOwnPropertyDescriptor;
  var MAXPX = __MAX_PIXELS__, MAXSAMPLES = __MAX_SAMPLES__;

  function mix(a, b, c) {
    var h = S[0] ^ imul(a | 0, 0x9E3779B1);
    h = imul(h ^ (h >>> 15), 0x85EBCA6B) ^ S[1] ^ imul(b | 0, 0xC2B2AE35);
    h = imul(h ^ (h >>> 13), 0x27D4EB2F) ^ S[2] ^ imul(c | 0, 0x165667B1);
    h = imul(h ^ (h >>> 16), 0x85EBCA6B) ^ S[3];
    h = imul(h ^ (h >>> 13), 0xC2B2AE35);
    return (h ^ (h >>> 16)) >>> 0;
  }

  // Replaced functions answer toString() with the native source text.
  var nativeToString = Function.prototype.toString;
  var natives = new WeakMap();
  var fakeToString = {
    toString() {
      var o = natives.get(this);
      return nativeToString.call(o === undefined ? this : o);
    }
  }.toString;
  natives.set(fakeToString, nativeToString);
  try {
    dp(Function.prototype, 'toString', { value: fakeToString, writable: true, configurable: true, enumerable: false });
  } catch (e) {}

  function patchMethod(target, name, make) {
    try {
      if (!target) return;
      var d = gopd(target, name);
      if (!d || typeof d.value !== 'function') return;
      var orig = d.value;
      var impl = make(orig);
      var holder = { [name]() { return impl(this, arguments); } };
      var fn = holder[name];
      dp(fn, 'length', { value: orig.length, configurable: true });
      natives.set(fn, orig);
      dp(target, name, { value: fn, writable: d.writable, enumerable: d.enumerable, configurable: d.configurable });
    } catch (e) {}
  }

  function patchGetter(target, name, make) {
    try {
      if (!target) return;
      var d = gopd(target, name);
      if (!d || typeof d.get !== 'function') return;
      var orig = d.get;
      var impl = make(orig);
      var holder = { get [name]() { return impl(this); } };
      var fn = gopd(holder, name).get;
      natives.set(fn, orig);
      dp(target, name, { get: fn, set: d.set, enumerable: d.enumerable, configurable: d.configurable });
    } catch (e) {}
  }

  // ---- canvas: one step of one colour channel on a small share of the pixels, the same pixel for the same coordinates ----
  function noisePixels(data, w, h, x0, y0) {
    var len = data.length;
    for (var y = 0; y < h; y++) {
      var py = y0 + y;
      for (var x = 0; x < w; x++) {
        var px = x0 + x;
        if (((px + 3 * py) & 7) !== 0) continue;
        var m = mix(px, py, 1);
        if ((m & 3) !== 0) continue;
        var o = (y * w + x) * 4;
        if (o + 3 >= len || data[o + 3] === 0) continue;
        var ch = (m >>> 2) % 3;
        var step = ((m >>> 5) & 1) ? 1 : -1;
        var v = data[o + ch], nv = v + step;
        data[o + ch] = (nv < 0 || nv > 255) ? v - step : nv;
      }
    }
  }

  var createElement, canvasGetContext, ctxGetImageData, ctxPutImageData, ctxDrawImage;
  try {
    createElement = Document.prototype.createElement;
    canvasGetContext = HTMLCanvasElement.prototype.getContext;
    ctxGetImageData = CanvasRenderingContext2D.prototype.getImageData;
    ctxPutImageData = CanvasRenderingContext2D.prototype.putImageData;
    ctxDrawImage = CanvasRenderingContext2D.prototype.drawImage;
  } catch (e) {}

  function noisyCopy(canvas) {
    try {
      var w = canvas.width, h = canvas.height;
      if (w * h < 16 || w * h > MAXPX) return null;
      var c = createElement.call(document, 'canvas');
      c.width = w; c.height = h;
      var ctx = canvasGetContext.call(c, '2d');
      ctxDrawImage.call(ctx, canvas, 0, 0);
      var img = ctxGetImageData.call(ctx, 0, 0, w, h);
      noisePixels(img.data, w, h, 0, 0);
      ctxPutImageData.call(ctx, img, 0, 0);
      return c;
    } catch (e) { return null; }
  }

  function noiseImageData(img, args) {
    try {
      if (!img || !img.data || img.width * img.height < 16 || img.width * img.height > MAXPX) return img;
      var sx = +args[0] || 0, sw = +args[2] || 0;
      var sy = +args[1] || 0, sh = +args[3] || 0;
      noisePixels(img.data, img.width, img.height, Math.floor(sw < 0 ? sx + sw : sx), Math.floor(sh < 0 ? sy + sh : sy));
    } catch (e) {}
    return img;
  }

  patchMethod(typeof HTMLCanvasElement !== 'undefined' ? HTMLCanvasElement.prototype : null, 'toDataURL', function (orig) {
    return function (self, args) {
      var c = self instanceof HTMLCanvasElement ? noisyCopy(self) : null;
      return orig.apply(c || self, args);
    };
  });
  patchMethod(typeof HTMLCanvasElement !== 'undefined' ? HTMLCanvasElement.prototype : null, 'toBlob', function (orig) {
    return function (self, args) {
      var c = self instanceof HTMLCanvasElement ? noisyCopy(self) : null;
      return orig.apply(c || self, args);
    };
  });
  patchMethod(typeof CanvasRenderingContext2D !== 'undefined' ? CanvasRenderingContext2D.prototype : null, 'getImageData', function (orig) {
    return function (self, args) { return noiseImageData(orig.apply(self, args), args); };
  });
  if (typeof OffscreenCanvasRenderingContext2D !== 'undefined') {
    patchMethod(typeof OffscreenCanvasRenderingContext2D !== 'undefined' ? OffscreenCanvasRenderingContext2D.prototype : null, 'getImageData', function (orig) {
      return function (self, args) { return noiseImageData(orig.apply(self, args), args); };
    });
  }
  if (typeof OffscreenCanvas !== 'undefined') {
    var OC = OffscreenCanvas;
    patchMethod(typeof OC !== 'undefined' ? OC.prototype : null, 'convertToBlob', function (orig) {
      return function (self, args) {
        var target = self;
        try {
          if (self instanceof OC && self.width * self.height >= 16 && self.width * self.height <= MAXPX) {
            var c = new OC(self.width, self.height);
            var ctx = c.getContext('2d');
            ctx.drawImage(self, 0, 0);
            var img = ctx.getImageData(0, 0, self.width, self.height);
            noisePixels(img.data, self.width, self.height, 0, 0);
            ctx.putImageData(img, 0, 0);
            target = c;
          }
        } catch (e) { target = self; }
        return orig.apply(target, args);
      };
    });
  }

  // ---- WebGL: pixels read back, and the real GPU names ----
  function patchGL(proto) {
    if (!proto) return;
    patchMethod(proto, 'readPixels', function (orig) {
      return function (self, args) {
        var r = orig.apply(self, args);
        try {
          var buf = args[6];
          if (args.length >= 7 && buf && (buf instanceof Uint8Array || buf instanceof Uint8ClampedArray) && args[4] === 0x1908 && args[5] === 0x1401) {
            var w = args[2] | 0, h = args[3] | 0;
            if (w * h >= 16 && w * h <= MAXPX) {
              var off = args.length >= 8 ? (args[7] | 0) : 0;
              var n = Math.min(w * h * 4, buf.length - off);
              if (n > 0) noisePixels(new Uint8Array(buf.buffer, buf.byteOffset + off, n), w, Math.floor(n / (w * 4)), args[0] | 0, args[1] | 0);
            }
          }
        } catch (e) {}
        return r;
      };
    });
    patchMethod(proto, 'getParameter', function (orig) {
      return function (self, args) {
        var r = orig.apply(self, args);
        if (typeof r === 'string') {
          if (args[0] === 0x9245) return '__GL_VENDOR__';
          if (args[0] === 0x9246) return '__GL_RENDERER__';
        }
        return r;
      };
    });
  }
  patchGL(typeof WebGLRenderingContext !== 'undefined' ? WebGLRenderingContext.prototype : null);
  patchGL(typeof WebGL2RenderingContext !== 'undefined' ? WebGL2RenderingContext.prototype : null);

  // ---- audio: a tenth of a millionth on the samples a page reads ----
  function unit(i, k) { return mix(i, k, 7) / 4294967296 - 0.5; }
  var noised = new WeakSet();
  if (typeof AudioBuffer !== 'undefined') {
    patchMethod(typeof AudioBuffer !== 'undefined' ? AudioBuffer.prototype : null, 'getChannelData', function (orig) {
      return function (self, args) {
        var arr = orig.apply(self, args);
        try {
          if (arr && arr.length <= MAXSAMPLES && !noised.has(self)) {
            noised.add(self);
            var k = (args[0] | 0) + 1;
            for (var i = 0; i < arr.length; i++) arr[i] += unit(i, k) * 2e-7;
          }
        } catch (e) {}
        return arr;
      };
    });
    patchMethod(typeof AudioBuffer !== 'undefined' ? AudioBuffer.prototype : null, 'copyFromChannel', function (orig) {
      return function (self, args) {
        var r = orig.apply(self, args);
        try {
          var dest = args[0];
          if (dest && dest.length <= MAXSAMPLES && !noised.has(self)) {
            var k = (args[1] | 0) + 1, start = args[2] | 0;
            for (var i = 0; i < dest.length; i++) dest[i] += unit(start + i, k) * 2e-7;
          }
        } catch (e) {}
        return r;
      };
    });
  }
  if (typeof AnalyserNode !== 'undefined') {
    var P = AnalyserNode.prototype;
    patchMethod(P, 'getFloatFrequencyData', function (orig) {
      return function (self, args) {
        var r = orig.apply(self, args);
        try { var a = args[0]; for (var i = 0; i < a.length; i++) a[i] += unit(i, 11) * 2e-4; } catch (e) {}
        return r;
      };
    });
    patchMethod(P, 'getFloatTimeDomainData', function (orig) {
      return function (self, args) {
        var r = orig.apply(self, args);
        try { var a = args[0]; for (var i = 0; i < a.length; i++) a[i] += unit(i, 12) * 2e-7; } catch (e) {}
        return r;
      };
    });
    ['getByteFrequencyData', 'getByteTimeDomainData'].forEach(function (name, k) {
      patchMethod(P, name, function (orig) {
        return function (self, args) {
          var r = orig.apply(self, args);
          try {
            var a = args[0];
            for (var i = 0; i < a.length; i++) {
              var m = mix(i, 13 + k, 7);
              if ((m & 15) === 0) { var v = a[i], nv = v + (((m >>> 4) & 1) ? 1 : -1); a[i] = (nv < 0 || nv > 255) ? v : nv; }
            }
          } catch (e) {}
          return r;
        };
      });
    });
  }

  // ---- navigator and screen: coarser numbers ----
  patchGetter(typeof Navigator !== 'undefined' ? Navigator.prototype : null, 'hardwareConcurrency', function (orig) {
    return function (self) { var v = orig.call(self); return typeof v === 'number' ? Math.min(v, __MAX_CORES__) : v; };
  });
  patchGetter(typeof Navigator !== 'undefined' ? Navigator.prototype : null, 'deviceMemory', function (orig) {
    return function (self) { var v = orig.call(self); return typeof v === 'number' ? Math.min(v, __MAX_MEMORY__) : v; };
  });
  ['width', 'height', 'availWidth', 'availHeight'].forEach(function (name) {
    patchGetter(typeof Screen !== 'undefined' ? Screen.prototype : null, name, function (orig) {
      return function (self) {
        var v = orig.call(self);
        return typeof v === 'number' ? Math.ceil(v / __SCREEN_STEP__) * __SCREEN_STEP__ : v;
      };
    });
  });
})();
""".trimIndent()
}
