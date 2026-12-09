function jsonPrune(prunePaths, needlePaths) {
  var prune = prunePaths ? prunePaths.split(/\s+/).filter(Boolean) : [];
  var needles = needlePaths ? needlePaths.split(/\s+/).filter(Boolean) : [];
  if (!prune.length) return;
  var process = function (root) {
    if (!monoIsObject(root)) return root;
    for (var n = 0; n < needles.length; n++) {
      if (monoPathTargets(root, needles[n]).length === 0) return root;
    }
    for (var p = 0; p < prune.length; p++) {
      var targets = monoPathTargets(root, prune[p]);
      for (var t = 0; t < targets.length; t++) {
        try { delete targets[t][0][targets[t][1]]; } catch (e) {}
      }
    }
    return root;
  };
  JSON.parse = new Proxy(JSON.parse, {
    apply: function (target, thisArg, args) {
      return process(Reflect.apply(target, thisArg, args));
    },
  });
  if (typeof Response === 'function' && Response.prototype.json) {
    Response.prototype.json = new Proxy(Response.prototype.json, {
      apply: function (target, thisArg, args) {
        return Reflect.apply(target, thisArg, args).then(process);
      },
    });
  }
}
