const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/filter.js'), 'utf8');

for (const origin of ['http://youtube.com', 'https://consent.google.com', 'https://youtube.com.example']) {
  const frame = { window: {}, location: { origin } };
  vm.runInNewContext(source, frame);
  assert.equal(frame.window.__tubeBlockInstalled, undefined);
}

let interval, mutation, frame, pagehide, ad = false;
let video = { muted: false, playbackRate: 1.25, currentTime: 10, duration: 50 };
const preview = { muted: true, playbackRate: 1, currentTime: 0, duration: 20 };
const player = {
  classList: { contains: name => name === 'ad-showing' && ad },
  querySelector: selector => selector === 'video' ? video : null
};
const context = vm.createContext({
  location: new URL('https://m.youtube.com/'),
  document: {
    head: { appendChild() {} },
    createElement: () => ({}),
    querySelectorAll: () => [],
    querySelector: selector => selector === '#movie_player' ? player : selector === 'video' ? preview : null
  },
  window: {
    addEventListener(type, callback) { if (type === 'pagehide') pagehide = callback; },
    setInterval(callback) { interval = callback; },
    requestAnimationFrame(callback) { assert.equal(frame, undefined); frame = callback; }
  },
  MutationObserver: class {
    constructor(callback) { mutation = callback; }
    observe() {}
  }
});
vm.runInContext(source, context);
assert.equal(video.currentTime, 10, 'Normal content is untouched');
ad = true;
mutation();
mutation();
frame();
assert.equal(video.muted, true);
assert.equal(preview.currentTime, 0, 'Unrelated video was not targeted');
video.playbackRate = 1.75;
ad = false;
interval();
assert.equal(video.muted, false);
assert.equal(video.playbackRate, 1.75, 'Keep rate changes made outside the filter');

ad = true;
video.duration = NaN;
interval();
const old = video;
video = { muted: true, playbackRate: 0.75, duration: 120, currentTime: 4 };
ad = false;
interval();
assert.equal(old.muted, false);
assert.equal(old.playbackRate, 1.75);
assert.equal(video.muted, true, 'Never copy an old mute setting onto the replacement player');
assert.equal(video.playbackRate, 0.75);
assert.equal(video.currentTime, 4);

video.muted = false;
ad = true;
interval();
pagehide();
assert.equal(video.muted, false, 'Page hide restores the original audio settings');
Object.defineProperty(video, 'currentTime', { set() { throw new Error('seek unavailable'); } });
interval();
assert.equal(video.muted, false, 'Media errors do not strand the video in muted playback');
console.log('Filter isolation and restoration checks passed (simulated DOM)');
