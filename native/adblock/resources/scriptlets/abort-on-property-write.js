function abortOnPropertyWrite(chain) {
  if (!chain) return;
  var message = monoRandomMessage();
  monoOnChain(window, chain, function (obj, prop) {
    monoHook(obj, prop, null, function () { throw new ReferenceError(message); });
  });
}
