function preventAddEventListener(typeNeedle, handlerNeedle) {
  if (!typeNeedle && !handlerNeedle) return;
  var matchType = monoMatcher(typeNeedle);
  var matchHandler = monoMatcher(handlerNeedle);
  var orig = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = new Proxy(orig, {
    apply: function (target, thisArg, args) {
      try {
        var h = args[1];
        var text = typeof h === 'function' ? String(h) : (h && typeof h.handleEvent === 'function' ? String(h.handleEvent) : '');
        if (matchType(String(args[0])) && matchHandler(text)) return undefined;
      } catch (e) {}
      return Reflect.apply(target, thisArg, args);
    },
  });
}
