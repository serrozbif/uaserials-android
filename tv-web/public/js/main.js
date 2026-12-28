/* Remote and keyboard input, start-up. */
(function (root) {
  'use strict';
  var app = root.app;

  var KEYS = {
    37: 'left', 38: 'up', 39: 'right', 40: 'down', 13: 'ok', 32: 'playpause',
    8: 'back', 27: 'back', 461: 'back', 10009: 'back',
    179: 'playpause', 415: 'play', 19: 'pause', 413: 'back', 412: 'rewind', 417: 'forward', 227: 'rewind', 228: 'forward'
  };
  var MOVES = { left: [-1, 0], right: [1, 0], up: [0, -1], down: [0, 1] };

  document.addEventListener('keydown', function (event) {
    var name = KEYS[event.keyCode];
    var screen = app.top();
    var typing = document.activeElement && document.activeElement.tagName === 'INPUT';
    if (!name) { app.log('key ' + event.keyCode); return; }
    if (typing) {
      // The field keeps editing keys; the rest moves on.
      if (event.keyCode === 8 || name === 'left' || name === 'right' || name === 'playpause') return;
      if (name === 'ok') { event.preventDefault(); return document.activeElement.submit(); }
    }
    if (name === 'back') {
      if (app.pop()) event.preventDefault();
      // An installed app has no address bar: Back on the home screen closes it. A held key does not.
      // In an ordinary browser tab close() does nothing and the key keeps its usual meaning.
      else if (!event.repeat) root.close();
      return;
    }
    event.preventDefault();
    if (screen.key && screen.key(name)) return;
    if (MOVES[name]) app.move(MOVES[name][0], MOVES[name][1]);
    else if (name === 'ok' && screen.focused) screen.focused.activate();
  });

  window.onerror = function (message, source, line) { app.log('error ' + message + ' ' + source + ':' + line); };
  window.addEventListener('resize', app.fit);
  app.fit();
  app.log('start ' + location.pathname + location.search + ' ' + window.innerWidth + 'x' + window.innerHeight + ' ' + navigator.userAgent);
  app.push(app.home());
})(this);
