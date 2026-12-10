// Helper functions shared by the MonoBrowser scriptlets (original code, Apache-2.0). Declared as a dependency of
// every scriptlet, so it is emitted once in front of the invocations. The whole injected script runs inside a
// function (see CosmeticScript), so these names never leak into the page.

// Turns a scriptlet argument into a predicate on strings: "" matches everything, "/re/flags" is a regular
// expression, anything else is a substring; a leading "!" negates.
function monoMatcher(pattern) {
  if (pattern === undefined || pattern === null || pattern === '') return function () { return true; };
  pattern = String(pattern);
  var negate = false;
  if (pattern.charAt(0) === '!') { negate = true; pattern = pattern.slice(1); }
  var test;
  var m = /^\/(.+)\/([a-z]*)$/.exec(pattern);
  if (m) {
    var re = null;
    try { re = new RegExp(m[1], m[2].replace(/[gy]/g, '')); } catch (e) { re = null; }
    test = function (s) { return re !== null && re.test(s); };
  } else {
    test = function (s) { return s.indexOf(pattern) !== -1; };
  }
  return negate ? function (s) { return !test(s); } : test;
}

function monoRandomMessage() {
  return Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2);
}

function monoIsObject(v) {
  return v !== null && (typeof v === 'object' || typeof v === 'function');
}

// Walks "a.b.c" from `owner`; `define(object, lastKey)` runs once the object holding the last key exists. When an
// intermediate object is not there yet, an accessor waits for the page to create it.
function monoOnChain(owner, chain, define) {
  var dot = chain.indexOf('.');
  if (dot === -1) { define(owner, chain); return; }
  var head = chain.slice(0, dot);
  var rest = chain.slice(dot + 1);
  var desc = Object.getOwnPropertyDescriptor(owner, head);
  var current;
  try { current = owner[head]; } catch (e) { return; }
  if (monoIsObject(current)) { monoOnChain(current, rest, define); return; }
  if (desc && desc.configurable === false) return;
  var stored = current;
  Object.defineProperty(owner, head, {
    configurable: true,
    enumerable: desc ? desc.enumerable : true,
    get: function () { return stored; },
    set: function (v) {
      stored = v;
      if (monoIsObject(v)) monoOnChain(v, rest, define);
    },
  });
}

// Keeps `obj[prop]` working (stored value or the page's own accessor) while calling `onGet` / `onSet` first.
function monoHook(obj, prop, onGet, onSet) {
  var desc = Object.getOwnPropertyDescriptor(obj, prop);
  if (desc && desc.configurable === false) return;
  var stored = desc && 'value' in desc ? desc.value : undefined;
  var origGet = desc && desc.get;
  var origSet = desc && desc.set;
  Object.defineProperty(obj, prop, {
    configurable: true,
    enumerable: desc ? desc.enumerable : true,
    get: function () {
      if (onGet) onGet();
      return origGet ? origGet.call(this) : stored;
    },
    set: function (v) {
      if (onSet) onSet();
      if (origSet) origSet.call(this, v);
      else if (!origGet) stored = v;
    },
  });
}

// Runs `fn` now, when the document is parsed and when it finished loading; with `stay` also after DOM changes
// (coalesced and optionally restricted to `attrFilter` attributes to avoid re-scanning on unrelated style/data churn).
function monoOnDocument(fn, stay, attrFilter) {
  var scheduled = false;
  var run = function () {
    scheduled = false;
    try { fn(); } catch (e) {}
  };
  run();
  document.addEventListener('DOMContentLoaded', run, { once: true });
  window.addEventListener('load', run, { once: true });
  if (!stay) return;
  var opts = { childList: true, subtree: true };
  if (attrFilter && attrFilter.length) {
    opts.attributes = true;
    opts.attributeFilter = attrFilter;
  } else if (attrFilter !== false) {
    opts.attributes = true;
  }
  new MutationObserver(function () {
    if (scheduled) return;
    scheduled = true;
    setTimeout(run, 50);
  }).observe(document, opts);
}

// Replaces the callback of window[name] with a no-op when its source text and delay match.
function monoDefuseTimer(name, needle, delay) {
  if (!needle && !delay) return;
  var orig = window[name];
  if (typeof orig !== 'function') return;
  var matchText = needle ? monoMatcher(needle) : null;
  var delayMatches = null;
  if (delay && name !== 'requestAnimationFrame') {
    var negate = delay.charAt(0) === '!';
    var wanted = negate ? delay.slice(1) : delay;
    delayMatches = function (d) { return (String(d) === wanted) !== negate; };
  }
  window[name] = new Proxy(orig, {
    apply: function (target, thisArg, args) {
      if (!delayMatches || delayMatches(args[1])) {
        var hit = true;
        if (matchText) {
          var text = '';
          try { text = String(args[0]); } catch (e) {}
          hit = matchText(text);
        }
        if (hit) {
          args = Array.prototype.slice.call(args);
          args[0] = function () {};
        }
      }
      return Reflect.apply(target, thisArg, args);
    },
  });
}

// Every [owner, key] pair a dotted path ("a.b", "a.*.c", "a.[].c") points to in `root`.
function monoPathTargets(root, path) {
  var parts = path.split('.');
  var level = [root];
  for (var i = 0; i < parts.length - 1; i++) {
    var next = [];
    for (var j = 0; j < level.length; j++) {
      var o = level[j];
      if (!monoIsObject(o)) continue;
      if (parts[i] === '[]') { if (Array.isArray(o)) next = next.concat(o); }
      else if (parts[i] === '*') next = next.concat(Object.keys(o).map(function (k) { return o[k]; }));
      else if (Object.prototype.hasOwnProperty.call(o, parts[i])) next.push(o[parts[i]]);
    }
    level = next;
  }
  var last = parts[parts.length - 1];
  var out = [];
  for (var k = 0; k < level.length; k++) {
    var owner = level[k];
    if (!monoIsObject(owner)) continue;
    if (last === '*' || last === '[]') {
      if (last === '[]' && !Array.isArray(owner)) continue;
      Object.keys(owner).forEach(function (key) { out.push([owner, key]); });
    } else if (Object.prototype.hasOwnProperty.call(owner, last)) {
      out.push([owner, last]);
    }
  }
  return out;
}
