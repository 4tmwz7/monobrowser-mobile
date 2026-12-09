function abortOnPropertyRead(chain) {
  if (!chain) return;
  var message = monoRandomMessage();
  monoOnChain(window, chain, function (obj, prop) {
    monoHook(obj, prop, function () { throw new ReferenceError(message); });
  });
}
