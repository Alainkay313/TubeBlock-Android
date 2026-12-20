const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');
const assets = path.join(__dirname, '../app/src/main/assets');
const html = fs.readFileSync(path.join(assets, 'intro.html'), 'utf8');
const code = fs.readFileSync(path.join(assets, 'intro.js'), 'utf8');

assert.match(html, /<title>TubeBlock<\/title>/);
assert.match(html, /@media \(prefers-reduced-motion: no-preference\)/);
assert.match(html, /default-src 'none'/);
assert.doesNotMatch(html, /https?:|data:|@font-face|<script|<img|<audio|<video|url\(/i);
assert.match(html, /<\/body>/, 'IntroActivity injects its hook before the closing tag');

function scene(reduced) {
  const timers = [];
  const window = {
    matchMedia(query) {
      assert.equal(query, '(prefers-reduced-motion: reduce)');
      return { matches: reduced };
    },
    setTimeout(callback, delay) { timers.push({ callback, delay }); }
  };
  vm.runInNewContext(code, { window });
  return { window, timers };
}
const still = scene(true);
assert.equal(still.window.__tubeIntroDone, true);
assert.equal(still.timers.length, 0, 'Reduced motion skips the delay');
const animated = scene(false);
assert.equal(animated.window.__tubeIntroDone, false);
assert.equal(animated.timers.length, 1);
assert.equal(animated.timers[0].delay, 900);
animated.timers[0].callback();
assert.equal(animated.window.__tubeIntroDone, true);
console.log('Local launch artwork and reduced-motion checks passed');
