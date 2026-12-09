function noSetIntervalIf(needle, delay) {
  monoDefuseTimer('setInterval', needle, delay);
}
