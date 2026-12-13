/* Связка встроенного плеера YouTube с приложением.
   Приложение кладёт видео через window.VOT.load(videoId),
   а обратно получает время, паузу, скорость и конец через NativeBridge.onMessage. */
(function () {
  var frame = document.getElementById('player');
  var hint = document.getElementById('hint');
  var timer = null;
  var last = { t: 0, paused: true, rate: 1 };

  function send(event, extra) {
    var payload = { event: event, t: last.t, paused: last.paused, rate: last.rate };
    if (extra) { for (var k in extra) { if (extra.hasOwnProperty(k)) payload[k] = extra[k]; } }
    try {
      if (window.NativeBridge && window.NativeBridge.onMessage) {
        window.NativeBridge.onMessage(JSON.stringify(payload));
      }
    } catch (e) { }
  }

  function tick() {
    send('time');
  }

  window.VOT = {
    load: function (videoId) {
      if (hint) hint.style.display = 'none';
      var origin = (location.origin && location.origin !== 'null') ? location.origin : '';
      frame.src = 'https://www.youtube.com/embed/' + encodeURIComponent(videoId) +
        '?autoplay=1&playsinline=1&rel=0&enablejsapi=1' +
        (origin ? '&origin=' + encodeURIComponent(origin) : '');
      last.t = 0;
      last.paused = false;
      send('state');
    },
    pause: function () { last.paused = true; send('state'); },
    play: function () { last.paused = false; send('state'); },
    seek: function (ms) { last.t = ms / 1000; send('state'); },
    currentTime: function () { return last.t; }
  };

  /* Сообщения от iframe: 'infoDelivery' присылает текущее время, состояние и скорость. */
  window.addEventListener('message', function (e) {
    if (typeof e.data !== 'string') return;
    var msg;
    try { msg = JSON.parse(e.data); } catch (err) { return; }
    if (msg.event === 'infoDelivery' && msg.info) {
      var info = msg.info;
      if (typeof info.currentTime === 'number') last.t = info.currentTime;
      if (typeof info.playbackRate === 'number' && info.playbackRate > 0) last.rate = info.playbackRate;
      if (typeof info.playerState === 'number') last.paused = info.playerState !== 1;
      if (info.playerState === 0) send('ended');
      send('time');
    } else if (msg.event === 'onStateChange') {
      last.paused = msg.info !== 1;
      if (msg.info === 0) send('ended');
      send('state');
    }
  });

  timer = setInterval(tick, 500);
})();
