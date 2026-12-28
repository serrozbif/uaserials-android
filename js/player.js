/* Full-screen HTML5 playback of the HLS stream; video data comes straight from the CDN. */
(function (root) {
  'use strict';
  var C = root.UaCore, app = root.app;
  var el = app.el, add = app.add;

  app.play = function (item) {
    var node = el('div', 'screen player');
    var video = el('video');
    var osd = el('div', 'osd');
    var fill = el('i');
    var time = el('span'), hint = el('span'), total = el('span');
    var center = el('div', 'center');
    var caption = el('div', 'caption');
    var hideTimer = null, seekTimer = null, pending = null, cues = [], subtitles = false, started = false, reported = false, savedAt = 0;
    var track = item.source.subtitles[0];

    add(osd, el('div', 'title', item.title + (item.source.voice ? '  ·  ' + item.source.voice : '')),
      add(el('div', 'track'), fill), add(el('div', 'times'), time, hint, total));
    add(node, video, center, osd, caption);
    hint.textContent = 'OK — пауза    ◀ ▶ — перемотка' + (track ? '    ▼ — субтитри' : '');

    var screen = { node: node };

    function wait(text) {
      app.clear(center);
      if (text) add(center, el('div', null, text));
      else add(center, el('div', 'spin'));
      center.classList.remove('hidden');
    }

    function show(stay) {
      osd.classList.remove('hidden');
      clearTimeout(hideTimer);
      if (!stay) hideTimer = setTimeout(function () { if (!video.paused) osd.classList.add('hidden'); }, 4000);
    }

    function paint() {
      var position = pending !== null ? pending : video.currentTime;
      var duration = video.duration || 0;
      fill.style.width = (duration ? Math.min(100, position / duration * 100) : 0) + '%';
      time.textContent = (video.paused && started ? '❚❚  ' : '▶  ') + C.formatTime(position);
      total.textContent = duration && isFinite(duration) ? C.formatTime(duration) : '';
    }

    function save(completed) {
      if (!item.url || !started || (!completed && !video.currentTime)) return;
      app.savePosition(item.url, item.episode, video.currentTime, video.duration, completed);
    }

    function seek(step) {
      var from = pending !== null ? pending : video.currentTime;
      var end = video.duration || from + step;
      pending = Math.max(0, Math.min(end - 3, from + step));
      show();
      paint();
      clearTimeout(seekTimer);
      // Repeated presses add up and are applied once.
      seekTimer = setTimeout(function () {
        video.currentTime = pending;
        pending = null;
      }, 600);
    }

    function start() {
      var result = video.play();
      if (result && result['catch']) result['catch'](function (e) { app.log('play() ' + e.name); });
    }

    function toggle() {
      if (video.paused) start();
      else video.pause();
      show(video.paused);
    }

    function toggleSubtitles() {
      if (!track) return;
      subtitles = !subtitles;
      caption.textContent = '';
      show();
      if (subtitles && !cues.length) {
        app.get(track.url, C.parseVtt, function (error, value) {
          if (!error) cues = value;
        });
      }
    }

    function events(name, handler) { video.addEventListener(name, handler); }

    events('loadedmetadata', function () {
      if (item.position) video.currentTime = item.position;
      app.log('video metadata ' + video.videoWidth + 'x' + video.videoHeight + ' duration=' + Math.round(video.duration));
    });
    events('playing', function () {
      if (!started) app.log('video playing at ' + Math.round(video.currentTime));
      started = true;
      center.classList.add('hidden');
      show();
    });
    events('waiting', function () { wait(); });
    events('seeking', function () { wait(); });
    events('seeked', function () { center.classList.add('hidden'); app.log('video seeked ' + Math.round(video.currentTime)); });
    events('pause', function () { paint(); show(true); save(false); });
    events('timeupdate', function () {
      paint();
      if (Math.abs(video.currentTime - savedAt) >= 5) {
        savedAt = video.currentTime;
        save(false);
      }
      // One line per playback in the server log proves that the picture really advances.
      if (!reported && video.currentTime > item.position + 4) {
        reported = true;
        app.log('video progress ' + Math.round(video.currentTime));
      }
      if (subtitles) {
        var now = video.currentTime;
        caption.textContent = cues.filter(function (cue) { return now >= cue.start && now <= cue.end; })
          .map(function (cue) { return cue.text; }).join('\n');
      }
    });
    events('error', function () {
      app.log('video error ' + (video.error && video.error.code));
      wait('Не вдалося відтворити відео. Натисніть «Назад» і спробуйте ще раз.');
    });
    events('ended', function () {
      save(true);
      started = false;
      var below = app.pop() && app.top();
      if (below && below.resumed) { below.finished = item.episode; below.resumed(); }
    });

    screen.key = function (name) {
      if (name === 'ok' || name === 'playpause') toggle();
      else if (name === 'play') start();
      else if (name === 'pause') { video.pause(); show(true); }
      else if (name === 'left') seek(pending !== null ? -30 : -10);
      else if (name === 'right') seek(pending !== null ? 30 : 10);
      else if (name === 'rewind') seek(-60);
      else if (name === 'forward') seek(60);
      else if (name === 'down') toggleSubtitles();
      else if (name === 'up') show();
      else return false;
      paint();
      return true;
    };
    screen.closed = function () {
      save(false);
      clearTimeout(hideTimer);
      clearTimeout(seekTimer);
      video.pause();
      video.removeAttribute('src');
      video.load();
    };

    app.push(screen);
    wait();
    show();
    // Stream addresses are opaque tokens; only the host goes into the log.
    app.log('video request ' + item.source.url.split('/')[2] + ' "' + item.title + '"');
    video.src = item.source.url;
    start();
  };
})(this);
