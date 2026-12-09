function noRequestAnimationFrameIf(needle) {
  monoDefuseTimer('requestAnimationFrame', needle, '');
}
