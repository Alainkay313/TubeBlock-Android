const fs = require('fs');
const vm = require('vm');
const assert = require('assert/strict');
const path = require('path');
const events = {};
let interval;
let ad = false;
let hasVideo = true;
const video = {
  currentTime: 42, paused: false, ended: false, muted: false, volume: 1, duration: 600, readyState: 1,
  pause() { if (!this.paused) { this.paused = true; emit('pause'); } },
  play() { this.paused = false; emit('play'); return Promise.resolve(); },
  addEventListener(event, callback) { this.listener = callback; }
};
const document = {
  hidden: false,
  querySelector: selector => selector === 'video' ? (hasVideo ? video : null) : (ad ? {} : null),
  querySelectorAll: () => hasVideo ? [video] : [],
  addEventListener: (event, callback) => { (events[event] ||= []).push(callback); }
};
function emit(event) { for (const fn of events[event] || []) fn(); }
const location = new URL('https://www.youtube.com/watch?v=aqz-KE-bpKQ');
const window = { setInterval: fn => { interval = fn; } };
const context = vm.createContext({ window, document, location });
const source = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/playback.js'), 'utf8');
for (const origin of ['https://www.youtube.com.example', 'https://consent.google.com', 'http://youtube.com', 'https://m.youtube.com:8080']) {
  const frame = { window: {}, location: { origin } };
  vm.runInNewContext(source, frame);
  assert.equal(frame.window.__tubeAudio, undefined);
}
vm.runInContext(source, context);
const api = window.__tubeAudio;
const sample = () => JSON.parse(api.sample());
assert.equal(sample().playing, true);
video.pause();
assert.equal(sample().playing, false);
document.hidden = true;
assert.equal(sample().playing, false, 'Do not restart a user-paused video after locking');
document.hidden = false;
video.play();
video.currentTime = 52;
emit('timeupdate');
document.hidden = true;
video.pause();
assert.equal(sample().playing, true, 'Visibility-triggered site pause retains previous play intent');
assert.equal(sample().position, 52);
ad = true;
assert.equal(sample().playing, false, 'An ad starting on visibility loss cancels the handoff');
ad = false;
video.ended = true;
assert.equal(sample().playing, false, 'A finished video cannot be restarted from an earlier sample');
video.ended = false;
video.volume = 0;
assert.equal(sample().playing, false, 'A muted video cannot be restarted from an earlier sample');
video.volume = 1;
location.href = 'https://www.youtube.com/watch?v=AbC_def-123';
assert.equal(sample().playing, false, 'Never reuse play intent for another video');
document.hidden = false;
api.hold();
assert.equal(api.resumeAt(8, location.href), false, 'Native playback overrides queued browser resume');
video.play();
assert.equal(video.paused, true, 'Native audio ownership stops browser autoplay');
interval();
assert.equal(video.paused, true);
api.release();
video.play();
assert.equal(video.paused, false);
assert.equal(api.resumeAt(95.5, 'https://www.youtube.com/watch?v=aqz-KE-bpKQ'), false);
video.readyState = 0;
assert.equal(api.resumeAt(95.5, location.href), false);
assert.equal(video.listener, undefined, 'No delayed autoplay listener survives navigation');
video.readyState = 1;
assert.equal(api.resumeAt(95.5, location.href), true);
assert.equal(video.currentTime, 95.5);
assert.equal(video.paused, false);
ad = true;
assert.equal(api.resumeAt(3, location.href), false, 'Keep the return position while an ad is playing');
assert.equal(sample().ad, true);
ad = false;
video.ended = true;
assert.equal(sample().playing, false);
assert.equal(sample().ended, true);
hasVideo = false;
assert.equal(sample(), null);
const listenerCount = Object.values(events).reduce((n, values) => n + values.length, 0);
vm.runInContext(source, context);
assert.equal(window.__tubeAudio, api);
assert.equal(Object.values(events).reduce((n, values) => n + values.length, 0), listenerCount, 'Reinjection is idempotent');
console.log('Playback JavaScript regression tests passed (simulated DOM)');
