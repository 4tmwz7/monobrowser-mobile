// MonoBrowser stand-in for Google AdSense' adsbygoogle.js (original code, Apache-2.0): `adsbygoogle.push()` is
// accepted and ignored, no ad is rendered.
(function () {
  'use strict';
  var w = window;
  var queue = Array.isArray(w.adsbygoogle) ? w.adsbygoogle : [];
  queue.loaded = true;
  queue.push = function () { return 0; };
  w.adsbygoogle = queue;
})();
