// MonoBrowser stand-in for Google Analytics' legacy ga.js (original code, Apache-2.0): the `_gaq` queue and
// `_gat` tracker objects exist and accept every call, nothing is sent.
(function () {
  'use strict';
  var w = window;
  var tracker = new Proxy(function () {}, {
    get: function (t, key) {
      if (key === 'then') return undefined;
      return function () { return undefined; };
    },
  });
  var queued = Array.isArray(w._gaq) ? w._gaq : [];
  w._gaq = {
    push: function () {
      for (var i = 0; i < arguments.length; i++) {
        var item = arguments[i];
        if (typeof item === 'function') {
          try { item(); } catch (e) {}
        }
      }
      return 0;
    },
  };
  for (var i = 0; i < queued.length; i++) w._gaq.push(queued[i]);
  w._gat = {
    _getTracker: function () { return tracker; },
    _createTracker: function () { return tracker; },
    _getTrackerByName: function () { return tracker; },
    _anonymizeIp: function () {},
  };
})();
