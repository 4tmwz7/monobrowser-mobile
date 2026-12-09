function setConstant(chain, rawValue) {
  if (!chain || rawValue === undefined) return;
  var value;
  switch (rawValue) {
    case 'undefined': value = undefined; break;
    case 'false': value = false; break;
    case 'true': value = true; break;
    case 'null': value = null; break;
    case 'noopFunc': value = function () {}; break;
    case 'trueFunc': value = function () { return true; }; break;
    case 'falseFunc': value = function () { return false; }; break;
    case 'throwFunc': value = function () { throw new ReferenceError(''); }; break;
    case 'noopPromiseResolve': value = function () { return Promise.resolve(); }; break;
    case 'noopPromiseReject': value = function () { return Promise.reject(); }; break;
    case 'emptyArr': case '[]': value = []; break;
    case 'emptyObj': case '{}': value = {}; break;
    case 'emptyStr': case '': value = ''; break;
    case 'yes': value = 'yes'; break;
    case 'no': value = 'no'; break;
    default:
      if (/^-?\d{1,5}$/.test(rawValue)) {
        value = parseInt(rawValue, 10);
        if (value < -32767 || value > 32767) return;
      } else {
        return;
      }
  }
  monoOnChain(window, chain, function (obj, prop) {
    var desc = Object.getOwnPropertyDescriptor(obj, prop);
    if (desc && desc.configurable === false) return;
    Object.defineProperty(obj, prop, {
      configurable: true,
      enumerable: desc ? desc.enumerable : true,
      get: function () { return value; },
      set: function () {},
    });
  });
}
