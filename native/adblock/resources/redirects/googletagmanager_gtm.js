// MonoBrowser stand-in for Google Tag Manager's gtm.js (original code, Apache-2.0): `dataLayer` keeps working as a
// plain array, and the "event callback" of pushed events is still called so pages that wait for it do not hang.
(function () {
  'use strict';
  var w = window;
  var layer = w.dataLayer = Array.isArray(w.dataLayer) ? w.dataLayer : [];
  var push = layer.push;
  function callback(item) {
    if (item && typeof item === 'object' && typeof item.eventCallback === 'function') {
      try { setTimeout(item.eventCallback, 0); } catch (e) {}
    }
  }
  layer.push = function () {
    for (var i = 0; i < arguments.length; i++) callback(arguments[i]);
    return push.apply(layer, arguments);
  };
  w.google_tag_manager = w.google_tag_manager || {};
})();
