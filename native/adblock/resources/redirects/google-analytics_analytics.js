// MonoBrowser stand-in for Google Analytics' analytics.js (original code, Apache-2.0): keeps pages that call
// `ga(...)` working while no data is sent anywhere.
(function () {
  'use strict';
  var w = window;
  var queued = w.ga && w.ga.q ? w.ga.q : [];
  var tracker = {
    get: function () { return undefined; },
    set: function () {},
    send: function () {},
    ga: function () {},
  };
  function run(fn) {
    if (typeof fn !== 'function') return;
    try { fn(tracker); } catch (e) {}
  }
  function ga() {
    var args = arguments;
    var cmd = args[0];
    if (cmd === 'ready') { run(args[1]); return; }
    // The last argument may be a hit callback ({ hitCallback: fn }): call it so navigation waiting for it proceeds.
    for (var i = 0; i < args.length; i++) {
      var a = args[i];
      if (typeof a === 'function') { run(a); }
      else if (a && typeof a === 'object' && typeof a.hitCallback === 'function') {
        try { a.hitCallback(); } catch (e) {}
      }
    }
  }
  ga.loaded = true;
  ga.create = function () { return tracker; };
  ga.getByName = function () { return tracker; };
  ga.getAll = function () { return [tracker]; };
  ga.remove = function () {};
  ga.l = Date.now();
  var name = w.GoogleAnalyticsObject || 'ga';
  w[name] = ga;
  for (var i = 0; i < queued.length; i++) {
    try { ga.apply(null, queued[i]); } catch (e) {}
  }
})();
