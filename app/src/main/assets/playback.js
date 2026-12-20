(function () {
  'use strict';
  if (!['https://youtube.com', 'https://www.youtube.com', 'https://m.youtube.com',
    'https://music.youtube.com', 'https://youtu.be'].includes(location.origin)) return;
  if (window.__tubeAudio) return;
  let lastVisible = null;
  let held = false;
  function read() {
    const video = document.querySelector('video');
    if (!video) return null;
    return {
      url: location.href,
      position: Number.isFinite(video.currentTime) ? video.currentTime : 0,
      playing: !video.paused && !video.ended,
      ended: video.ended,
      muted: video.muted || video.volume === 0,
      live: video.duration === Infinity,
      ad: !!document.querySelector('#movie_player.ad-showing, .html5-video-player.ad-showing')
    };
  }
  function remember() {
    if (held) return;
    if (!document.hidden) lastVisible = read();
  }
  function pauseAll() {
    document.querySelectorAll('video,audio').forEach(function (m) { m.pause(); });
  }
  ['play', 'playing', 'pause', 'ended', 'timeupdate', 'seeking', 'volumechange'].forEach(function (event) {
    document.addEventListener(event, function () {
      if (held) { pauseAll(); return; }
      remember();
    }, true);
  });
  window.__tubeAudio = {
    sample: function () {
      if (!document.hidden) remember();
      const value = read();
      // YouTube may pause on visibility loss. Preserve the last user-visible play/pause state,
      // but never reuse it for a different video after SPA navigation.
      if (document.hidden && lastVisible && value && lastVisible.url === value.url) {
        // A visibility pause is the only state to override. Never revive ended or muted media.
        value.playing = lastVisible.playing && !lastVisible.live && !lastVisible.muted && !lastVisible.ad
          && !value.ended && !value.live && !value.muted && !value.ad;
      }
      return JSON.stringify(value);
    },
    hold: function () { held = true; lastVisible = null; pauseAll(); },
    release: function () { held = false; lastVisible = null; },
    resumeAt: function (seconds, expectedUrl) {
      // The native controller retries while metadata loads. A deferred play listener
      // could fire on an entirely different video or after audio mode takes over.
      if (held || location.href !== expectedUrl || !Number.isFinite(seconds)) return false;
      const video = document.querySelector('video');
      if (!video || video.readyState < 1 || document.querySelector('#movie_player.ad-showing, .html5-video-player.ad-showing')) return false;
      video.currentTime = Math.max(0, seconds);
      const result = video.play();
      if (result && result.catch) result.catch(function () {});
      return true;
    }
  };
  document.addEventListener('visibilitychange', remember, true);
  window.setInterval(function () { if (held) pauseAll(); else remember(); }, 400);
  remember();
})();
