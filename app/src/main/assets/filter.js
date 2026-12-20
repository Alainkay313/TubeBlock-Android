(function () {
  'use strict';

  if (!['https://youtube.com', 'https://www.youtube.com', 'https://m.youtube.com',
    'https://music.youtube.com', 'https://youtu.be'].includes(location.origin)) return;
  if (window.__tubeBlockInstalled) return;
  window.__tubeBlockInstalled = true;

  const selectors = [
    'ytd-display-ad-renderer',
    'ytd-promoted-sparkles-web-renderer',
    'ytd-promoted-video-renderer',
    'ytd-ad-slot-renderer',
    'ytd-in-feed-ad-layout-renderer',
    'ytm-promoted-sparkles-web-renderer',
    'ytm-companion-ad-renderer',
    'ytm-display-ad-renderer',
    '.video-ads',
    '.ytp-ad-module',
    '.ytp-ad-overlay-container',
    '.ytp-ad-text-overlay',
    '.ytp-ad-player-overlay',
    '.ytp-ad-survey',
    '#player-ads',
    '#masthead-ad'
  ];

  const style = document.createElement('style');
  style.id = 'tubeblock-style';
  style.textContent = selectors.join(',') + '{display:none!important;visibility:hidden!important;}';
  (document.head || document.documentElement).appendChild(style);

  function removePromotions() {
    document.querySelectorAll(selectors.join(',')).forEach(function (node) {
      node.remove();
    });
  }

  // A single-page navigation can replace the media element during an ad.
  // Only undo changes on the exact video we modified.
  let adjusted = null;
  function restoreVideo() {
    if (!adjusted) return;
    const {video, muted, rate} = adjusted;
    adjusted = null;
    if (!muted && video.muted) video.muted = false;
    if (rate !== null && video.playbackRate === 16) video.playbackRate = rate;
  }
  window.addEventListener('pagehide', restoreVideo);

  function skipVideoAd() {
    const skip = document.querySelector(
      '.ytp-ad-skip-button-modern,.ytp-ad-skip-button,.ytp-skip-ad-button,' +
      '.ytp-ad-player-overlay button[class*="skip"]'
    );
    if (skip) skip.click();

    const player = document.querySelector('#movie_player');
    const video = player && player.classList.contains('ad-showing') && player.querySelector('video');
    if (adjusted && adjusted.video !== video) restoreVideo();
    if (!video) return;
    if (!adjusted) adjusted = {video, muted: video.muted, rate: null};
    video.muted = true;
    try {
      if (Number.isFinite(video.duration) && video.duration > 0) {
        video.currentTime = Math.max(0, video.duration - 0.05);
      } else if (adjusted.rate === null) {
        adjusted.rate = video.playbackRate;
        video.playbackRate = 16;
      }
    } catch (_) {
      // Some media sources reject changes. Never strand the user in muted playback.
      restoreVideo();
    }
  }

  const clean = function () {
    removePromotions();
    skipVideoAd();
  };

  let scheduled = false;
  new MutationObserver(function () {
    if (scheduled) return;
    scheduled = true;
    window.requestAnimationFrame(function () {
      scheduled = false;
      clean();
    });
  }).observe(document.documentElement, {
    childList: true,
    subtree: true
  });

  clean();
  window.setInterval(clean, 700);
})();
