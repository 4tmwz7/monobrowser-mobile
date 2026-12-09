function noSetTimeoutIf(needle, delay) {
  monoDefuseTimer('setTimeout', needle, delay);
}
