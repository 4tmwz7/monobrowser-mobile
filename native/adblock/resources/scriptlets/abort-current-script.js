function abortCurrentScript(chain, needle, context) {
  if (!chain) return;
  var message = monoRandomMessage();
  var matchNeedle = monoMatcher(needle);
  var matchContext = monoMatcher(context);
  var shouldAbort = function () {
    var script = document.currentScript;
    if (!script) return false;
    if (needle && !matchNeedle(script.src ? script.src : script.textContent)) return false;
    if (context) {
      var stack = '';
      try { stack = String(new Error().stack); } catch (e) {}
      if (!matchContext(stack)) return false;
    }
    return true;
  };
  var check = function () { if (shouldAbort()) throw new ReferenceError(message); };
  monoOnChain(window, chain, function (obj, prop) { monoHook(obj, prop, check, null); });
}
