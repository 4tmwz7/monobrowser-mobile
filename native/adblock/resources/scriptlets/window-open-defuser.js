function windowOpenDefuser(pattern, delay, replacement) {
  var matchUrl = monoMatcher(pattern);
  var decoy = function () {
    return new Proxy(function () {}, {
      get: function (t, key) { return key === 'closed' ? true : decoy(); },
      set: function () { return true; },
      apply: function () { return undefined; },
    });
  };
  window.open = new Proxy(window.open, {
    apply: function (target, thisArg, args) {
      var url = '';
      try { url = String(args[0]); } catch (e) {}
      if (!matchUrl(url)) return Reflect.apply(target, thisArg, args);
      return replacement === 'obj' ? decoy() : null;
    },
  });
}
