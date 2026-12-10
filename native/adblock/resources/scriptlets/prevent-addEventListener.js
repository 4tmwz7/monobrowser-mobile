function preventAddEventListener(typeNeedle, handlerNeedle) {
  if (!typeNeedle && !handlerNeedle) return;
  var matchType = typeNeedle ? monoMatcher(typeNeedle) : null;
  var matchHandler = handlerNeedle ? monoMatcher(handlerNeedle) : null;
  var orig = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = new Proxy(orig, {
    apply: function (target, thisArg, args) {
      try {
        if (!matchType || matchType(String(args[0]))) {
          if (!matchHandler) return undefined;
          var h = args[1];
          var text = typeof h === 'function' ? String(h) : (h && typeof h.handleEvent === 'function' ? String(h.handleEvent) : '');
          if (matchHandler(text)) return undefined;
        }
      } catch (e) {}
      return Reflect.apply(target, thisArg, args);
    },
  });
}
