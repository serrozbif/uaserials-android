/* DOM helpers, networking, storage, screen stack and remote-control focus. */
(function (root) {
  'use strict';
  var C = root.UaCore;
  var app = root.app = {};

  app.el = function (tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = text;
    return node;
  };

  app.add = function (parent) {
    for (var i = 1; i < arguments.length; i++) if (arguments[i]) parent.appendChild(arguments[i]);
    return parent;
  };

  app.clear = function (node) { while (node.firstChild) node.removeChild(node.firstChild); };

  // ?demo=1 shows saved samples without asking the site; ?proxy=1 is for desktop browsers, which check CORS.
  app.demo = /[?&]demo=1(&|#|$)/.test(location.search);
  var PROXY = /[?&]proxy=1(&|#|$)/.test(location.search);
  // Only the development server on the home network takes a log.
  var LOG = /^(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(location.hostname);
  var Config = root.UaConfig, Guard = root.UaGuard;

  // --- storage ---

  // The demo keeps its own history and progress.
  var PREFIX = app.demo ? 'ua.demo.' : 'ua.';
  app.load = function (key, fallback) {
    try {
      var value = localStorage.getItem(PREFIX + key);
      return value === null ? fallback : JSON.parse(value);
    } catch (e) { return fallback; }
  };
  app.save = function (key, value) {
    try {
      if (value === null) localStorage.removeItem(PREFIX + key);
      else localStorage.setItem(PREFIX + key, JSON.stringify(value));
    } catch (e) { app.log('storage ' + e.name); }
  };

  // --- network ---

  var guard = Guard.createGuard({
    store: { load: function () { return app.load('guard', null); }, save: function (state) { app.save('guard', state); } }
  });

  function xhr(method, url, body, done) {
    var request = new XMLHttpRequest();
    request.open(method, url, true);
    request.timeout = 20000;
    request.onload = function () {
      done(request.status === 200 ? null : request.status, request.responseText);
    };
    request.onerror = request.ontimeout = function () { done('network', ''); };
    request.send(body);
  }

  app.log = function (message) {
    if (!LOG) return;
    try { xhr('POST', 'log', String(message), function () {}); } catch (e) { /* nowhere to send it */ }
  };

  app.paused = function () { return !app.demo && Config.sitePaused(); };

  /* A picture from the site is left out while nothing may be asked of it. */
  app.image = function (url) {
    if (Config.isSiteHost(url) && (app.demo || app.paused() || guard.isBlocked(url))) return '';
    return url;
  };

  /* Loads a page itself, or through the development proxy, keeping to the limits. */
  app.request = function (url, done, low) {
    function answer(error, text) { setTimeout(function () { done(error, text); }, 0); }
    if (Config.isSiteHost(url) && app.paused()) return answer('paused', '');
    var known = guard.cached(url);
    if (known) return answer(null, known);
    guard.admit(url, low, function (verdict) {
      if (verdict !== 'ok') return answer(verdict === 'limit' ? 429 : verdict, '');
      var address = PROXY ? 'p?url=' + encodeURIComponent(url) + (low ? '&low=1' : '') : url;
      xhr('GET', address, null, function (error, text) {
        if (PROXY && error === 503) return done(text.indexOf('Paused') === 0 ? 'paused' : 'blocked', '');
        if (error === 403 || error === 429 || text.indexOf(Guard.BLOCK_PAGE) >= 0) {
          guard.block(url);
          app.log('blocked by the source ' + url);
          return done('blocked', '');
        }
        if (!error) guard.store(url, text);
        done(error, text);
      });
    });
  };

  /* done(error, text): error is null, an HTTP status, 'network', 'paused' or 'blocked'. */
  app.fetch = function (url, done, low) {
    if (app.demo) return app.demoFetch(url, done, low);
    app.request(url, done, low);
  };

  /* Fetches and parses; done(error, value). */
  app.get = function (url, parse, done, low) {
    app.fetch(url, function (error, text) {
      if (error) return done(error);
      var value;
      try { value = parse(text); } catch (e) {
        app.log('parse ' + url + ' ' + e.message);
        return done(e.message);
      }
      done(null, value);
    }, low);
  };

  // --- screens ---

  var stack = [];
  var container = document.getElementById('app');

  app.top = function () { return stack[stack.length - 1]; };

  app.push = function (screen) {
    var below = app.top();
    if (below && !screen.modal) below.node.classList.add('hidden');
    stack.push(screen);
    container.appendChild(screen.node);
    if (screen.shown) screen.shown();
  };

  app.pop = function () {
    if (stack.length < 2) return false;
    var screen = stack.pop();
    if (screen.closed) screen.closed();
    container.removeChild(screen.node);
    var below = app.top();
    below.node.classList.remove('hidden');
    if (below.resumed) below.resumed();
    app.focus(below.focused);
    return true;
  };

  // --- focus ---

  app.focusable = function (node, activate) {
    node.classList.add('f');
    node.activate = activate;
    node.addEventListener('click', function () { app.focus(node); node.activate(); });
    return node;
  };

  function scrollParent(node, className) {
    for (var p = node.parentNode; p && p !== container; p = p.parentNode) {
      if (p.classList && p.classList.contains(className)) return p;
    }
    return null;
  }

  function offset(node, parent) {
    var x = 0, y = 0;
    for (var n = node; n && n !== parent; n = n.offsetParent) { x += n.offsetLeft; y += n.offsetTop; }
    return { x: x, y: y };
  }

  function reveal(node) {
    var strip = scrollParent(node, 'strip');
    if (strip) {
      var left = offset(node, strip).x;
      if (left - 84 < strip.scrollLeft) strip.scrollLeft = left - 84;
      else if (left + node.offsetWidth + 84 > strip.scrollLeft + strip.clientWidth) strip.scrollLeft = left + node.offsetWidth + 84 - strip.clientWidth;
    }
    var page = scrollParent(node, 'scroll');
    if (page) {
      var top = offset(node, page).y;
      var height = page.clientHeight;
      // The focused row sits a little below the top, so its heading stays visible.
      if (top < page.scrollTop + 120) page.scrollTop = Math.max(0, top - 160);
      else if (top + node.offsetHeight > page.scrollTop + height - 60) page.scrollTop = top + node.offsetHeight - height + 90;
    }
  }

  app.focus = function (node) {
    var screen = app.top();
    if (!screen) return;
    if (!node || !screen.node.contains(node)) node = screen.node.querySelector('.f');
    if (!node) return;
    var old = screen.focused;
    if (old) old.classList.remove('focus');
    if (document.activeElement && document.activeElement !== node && document.activeElement.tagName === 'INPUT') document.activeElement.blur();
    screen.focused = node;
    node.classList.add('focus');
    reveal(node);
    if (node.focused) node.focused();
  };

  /* Moves to the nearest item in the given direction; rows are preferred over diagonals. */
  app.move = function (dx, dy) {
    var screen = app.top();
    var from = screen.focused;
    if (!from || !screen.node.contains(from)) return app.focus(null);
    var a = from.getBoundingClientRect();
    var ax = (a.left + a.right) / 2, ay = (a.top + a.bottom) / 2;
    var all = screen.node.querySelectorAll('.f');
    var best = null, bestScore = Infinity;
    for (var i = 0; i < all.length; i++) {
      var node = all[i];
      if (node === from || !node.offsetWidth) continue;
      var b = node.getBoundingClientRect();
      var bx = (b.left + b.right) / 2, by = (b.top + b.bottom) / 2;
      var score;
      if (dx) {
        if ((bx - ax) * dx <= 1 || Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) <= 0) continue;
        score = Math.abs(bx - ax) + 4 * Math.abs(by - ay);
      } else {
        var gap = dy > 0 ? b.top - a.bottom : a.top - b.bottom;
        if ((by - ay) * dy <= 1 || gap < -20) continue;
        // Nearest row first, then the closest column in it.
        score = Math.max(0, gap) * 100 + Math.abs(bx - ax);
      }
      if (score < bestScore) { bestScore = score; best = node; }
    }
    if (best) app.focus(best);
  };

  app.fit = function () {
    var scale = Math.min(window.innerWidth / 1920, window.innerHeight / 1080) || 1;
    container.style.webkitTransform = container.style.transform = 'scale(' + scale + ')';
  };

  // --- shared library data ---

  var LIMIT = 15;

  function stored(movie) { return { url: movie.url, title: movie.title, poster: movie.poster, subtitle: movie.subtitle || '' }; }
  app.history = function () { return app.load('history', []); };
  app.remember = function (movie) {
    var list = app.history().filter(function (m) { return m.url !== movie.url; });
    list.unshift(stored(movie));
    app.save('history', list.slice(0, LIMIT));
  };
  app.favorites = function () { return app.load('favorites', []); };
  app.isFavorite = function (url) { return app.favorites().some(function (m) { return m.url === url; }); };
  app.toggleFavorite = function (movie) {
    var list = app.favorites().filter(function (m) { return m.url !== movie.url; });
    if (list.length === app.favorites().length) list.unshift(stored(movie));
    app.save('favorites', list);
  };

  function key(url, episode) { return 'p:' + url + (episode ? '#' + episode : ''); }
  app.position = function (url, episode) { return app.load(key(url, episode), null); };
  app.savePosition = function (url, episode, position, duration, completed) {
    app.save(key(url, episode), C.resumePoint(position, duration, completed));
  };
  app.last = function (url) { return app.load('l:' + url, null); };
  app.setLast = function (url, episode, voice) { app.save('l:' + url, { episode: episode, voice: voice }); };
})(this);
