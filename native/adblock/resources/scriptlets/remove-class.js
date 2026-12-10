function removeClass(classes, selector, behavior) {
  if (!classes) return;
  var names = classes.split('|').map(function (n) { return n.trim(); }).filter(Boolean);
  if (!names.length) return;
  var sel = selector || names.map(function (n) { return '.' + n; }).join(',');
  var attrFilter = !selector || selector.indexOf('[') === -1
    ? (selector && selector.indexOf('#') !== -1 ? ['class', 'id'] : ['class'])
    : null;
  monoOnDocument(function () {
    var nodes = document.querySelectorAll(sel);
    for (var i = 0; i < nodes.length; i++) {
      for (var j = 0; j < names.length; j++) nodes[i].classList.remove(names[j]);
    }
  }, /\bstay\b/.test(behavior || ''), attrFilter);
}
