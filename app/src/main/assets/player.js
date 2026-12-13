/* Мост к мобильному YouTube (m.youtube.com).
   Ловит <video> на странице, читает время/паузу/скорость и отдаёт их в Android
   через window.NativeBridge.onMessage. Основной мост приложение вставляет само
   (PlayerBridge.JS_INJECT); этот файл — страховка для локальной заглушки. */
(function () {
  var last = { t: 0, paused: true, rate: 1 };
  var timer = null;

  function send(event, extra) {
    var payload = Object.assign({ event: event, t: last.t, paused: last.paused, rate: last.rate }, extra || {});
    try {
      if (window.NativeBridge && window.NativeBridge.onMessage) {
        window.NativeBridge.onMessage(JSON.stringify(payload));
      }
    } catch (e) { /* мост не готов */ }
  }

  function findVideo() {
    return document.querySelector('video.html5-main-video') || document.querySelector('video');
  }

  function tick() {
    var v = findVideo();
    if (v) {
      last.t = v.currentTime || 0;
      last.rate = v.playbackRate > 0 ? v.playbackRate : 1;
      last.paused = !!v.paused;
      send('time');
    }
  }

  function startTimer() {
    if (timer) return;
    timer = setInterval(tick, 500);
  }

  // Приглушение оригинала: глушим сам <video>, чтобы русская дорожка была слышна.
  function setMuted(muted) {
    var v = findVideo();
    if (v) {
      v.muted = !!muted;
      return true;
    }
    return false;
  }

  function setVolume(volume) {
    var v = findVideo();
    if (v) {
      v.volume = Math.max(0, Math.min(1, Number(volume)));
      return true;
    }
    return false;
  }

  function play() {
    var v = findVideo();
    if (v) { v.play(); return true; }
    return false;
  }

  function pause() {
    var v = findVideo();
    if (v) { v.pause(); return true; }
    return false;
  }

  function seek(seconds) {
    var v = findVideo();
    if (v) { v.currentTime = Number(seconds) || 0; return true; }
    return false;
  }

  window.VOT = {
    mute: setMuted,
    setVolume: setVolume,
    play: play,
    pause: pause,
    seek: seek,
    currentTime: function () { return last.t; }
  };

  startTimer();
})();
