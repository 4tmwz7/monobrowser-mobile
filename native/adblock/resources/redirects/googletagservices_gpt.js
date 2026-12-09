// MonoBrowser stand-in for Google Publisher Tag (gpt.js, original code, Apache-2.0): `googletag` accepts every call
// and chains, runs queued `cmd` functions, and never displays an ad.
(function () {
  'use strict';
  var w = window;
  var queued = w.googletag && Array.isArray(w.googletag.cmd) ? w.googletag.cmd : [];
  var self = new Proxy(function () {}, {
    get: function (t, key) {
      if (key === 'then' || key === Symbol.toPrimitive) return undefined;
      if (key === 'getSlots' || key === 'getTargetingKeys' || key === 'getAttributeKeys') return function () { return []; };
      if (key === 'getName' || key === 'getAdUnitPath' || key === 'getSlotElementId' || key === 'getSlotId') {
        return function () { return ''; };
      }
      if (key === 'isInitialLoadDisabled' || key === 'getSlotResponseInformation') return function () { return false; };
      return function () { return self; };
    },
    apply: function () { return self; },
  });
  function run(fn) {
    if (typeof fn !== 'function') return;
    try { fn.call(w.googletag); } catch (e) {}
  }
  var cmd = {
    push: function () {
      for (var i = 0; i < arguments.length; i++) run(arguments[i]);
      return queued.length;
    },
  };
  var tag = {
    apiReady: true,
    pubadsReady: true,
    cmd: cmd,
    pubads: function () { return self; },
    companionAds: function () { return self; },
    content: function () { return self; },
    defineSlot: function () { return self; },
    defineOutOfPageSlot: function () { return self; },
    defineUnit: function () { return self; },
    display: function () {},
    destroySlots: function () { return true; },
    enableServices: function () {},
    disablePublisherConsole: function () {},
    setAdIframeTitle: function () {},
    sizeMapping: function () { return self; },
    getVersion: function () { return ''; },
    openConsole: function () {},
  };
  w.googletag = tag;
  for (var i = 0; i < queued.length; i++) run(queued[i]);
})();
