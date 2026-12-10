function removeAttr(attrs, selector, behavior) {
  if (!attrs) return;
  var names = attrs.split('|').map(function (n) { return n.trim(); }).filter(Boolean);
  if (!names.length) return;
  var sel = selector || names.map(function (n) { return '[' + n + ']'; }).join(',');
  var attrFilter = !selector ? names : (selector.indexOf('[') === -1 ? names.concat(['class', 'id']) : null);
  monoOnDocument(function () {
    var nodes = document.querySelectorAll(sel);
    for (var i = 0; i < nodes.length; i++) {
      for (var j = 0; j < names.length; j++) nodes[i].removeAttribute(names[j]);
    }
  }, /\bstay\b/.test(behavior || ''), attrFilter);
}
