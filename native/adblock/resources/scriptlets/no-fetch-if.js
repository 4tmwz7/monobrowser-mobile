function noFetchIf(needle) {
  if (!needle || typeof window.fetch !== 'function') return;
  var known = /^(url|method|body|headers|mode|credentials|cache|redirect|referrer|referrerPolicy|integrity|keepalive):(.*)$/;
  var tests = needle.split(/\s+/).filter(Boolean).map(function (token) {
    var m = known.exec(token);
    return m ? { key: m[1], match: monoMatcher(m[2]) } : { key: 'url', match: monoMatcher(token) };
  });
  var requestFields = ['url', 'method', 'mode', 'credentials', 'cache', 'redirect', 'referrer', 'referrerPolicy', 'integrity'];
  var describe = function (args) {
    var info = {};
    var input = args[0];
    var init = args[1] || {};
    if (input && typeof input === 'object' && typeof input.url === 'string') {
      requestFields.forEach(function (k) { info[k] = input[k]; });
    } else {
      info.url = String(input);
    }
    for (var key in init) {
      if (key === 'headers' && init.headers) {
        try { info.headers = JSON.stringify(Array.from(new Headers(init.headers).entries())); } catch (e) {}
      } else if (typeof init[key] === 'string' || typeof init[key] === 'boolean') {
        info[key] = init[key];
      }
    }
    return info;
  };
  window.fetch = new Proxy(window.fetch, {
    apply: function (target, thisArg, args) {
      try {
        var info = describe(args);
        var hit = tests.every(function (t) { return info[t.key] !== undefined && t.match(String(info[t.key])); });
        if (hit) return Promise.resolve(new Response('', { status: 200, statusText: 'OK' }));
      } catch (e) {}
      return Reflect.apply(target, thisArg, args);
    },
  });
}
