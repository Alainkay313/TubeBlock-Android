(function () {
  'use strict';
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
  window.__tubeIntroDone = reduced.matches;
  if (!reduced.matches) {
    window.setTimeout(function () { window.__tubeIntroDone = true; }, 900);
  }
})();
