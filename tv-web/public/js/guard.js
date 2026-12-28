/*
 * Keeps the load on the sources low: the site bans addresses that ask for many pages at once.
 * Page cache, request rate limit and the stop after a block page. ES5 only.
 */
(function (root) {
  'use strict';

  var MINUTE = 60000;
  var HOUR = 60 * MINUTE;
  var LIMITS = {
    burst: 6, // requests that may go out back to back
    refillMs: 3000, // then one every three seconds
    hourly: 200, // all requests
    hourlyLow: 60, // of them, optional ones (ratings on tiles)
    maxWaitMs: 9000,
    blockedMs: 24 * HOUR, // after a block page; the block notice named three days
    cacheSize: 8000000
  };

  function lifetime(url) {
    if (url.indexOf('/player/subtitle/') >= 0) return 24 * HOUR;
    // Player pages carry expiring stream tokens.
    if (url.indexOf('https://tortuga.tw/') === 0) return 10 * MINUTE;
    if (/\.html$|\/collections\/$/.test(url)) return 6 * HOUR;
    return 15 * MINUTE;
  }

  function hostOf(url) { return url.split('/')[2] || ''; }
  function sizeOf(body) { return body.byteLength !== undefined ? body.byteLength : body.length; }

  /*
   * options.now and options.later replace the clock in tests. options.store ({load, save}) keeps the
   * hourly count and the block across restarts of the app.
   */
  function createGuard(options) {
    options = options || {};
    var limits = options.limits || LIMITS;
    var now = options.now || Date.now;
    var later = options.later || function (run, ms) { setTimeout(run, ms); };
    var store = options.store || null;
    var state = (store && store.load()) || {};
    var sent = state.sent || [];
    var blocked = state.blocked || {};
    var cache = {}, order = [], size = 0;
    var tokens = limits.burst;
    var refilled = now();

    function persist() { if (store) store.save({ sent: sent, blocked: blocked }); }

    function refill() {
      var steps = Math.floor((now() - refilled) / limits.refillMs);
      if (steps <= 0) return;
      tokens = Math.min(limits.burst, tokens + steps);
      refilled += steps * limits.refillMs;
    }

    function drop(url) {
      if (!cache.hasOwnProperty(url)) return;
      size -= sizeOf(cache[url].body);
      delete cache[url];
      order.splice(order.indexOf(url), 1);
    }

    function isBlocked(url) { return (blocked[hostOf(url)] || 0) > now(); }

    /* done('ok') when the request may go out now, otherwise done('blocked') or done('limit'). */
    function admit(url, low, done) {
      var started = now();
      (function attempt() {
        if (isBlocked(url)) return done('blocked');
        var since = now() - HOUR;
        sent = sent.filter(function (entry) { return entry[0] > since; });
        if (sent.length >= limits.hourly) return done('limit');
        if (low && sent.filter(function (entry) { return entry[1]; }).length >= limits.hourlyLow) return done('limit');
        refill();
        // Optional requests leave half of the burst for what the viewer asked for.
        if (tokens > (low ? limits.burst / 2 : 0)) {
          if (tokens === limits.burst) refilled = now();
          tokens -= 1;
          sent.push([now(), low ? 1 : 0]);
          persist();
          return done('ok');
        }
        if (low || now() - started >= limits.maxWaitMs) return done('limit');
        later(attempt, 500);
      })();
    }

    return {
      admit: admit,
      isBlocked: isBlocked,
      cached: function (url) {
        if (!cache.hasOwnProperty(url)) return null;
        if (cache[url].until > now()) return cache[url].body;
        drop(url);
        return null;
      },
      store: function (url, body) {
        drop(url);
        cache[url] = { body: body, until: now() + lifetime(url) };
        order.push(url);
        size += sizeOf(body);
        while (size > limits.cacheSize && order.length) drop(order[0]);
      },
      /* The source refused us: stop asking it for a while instead of insisting. */
      block: function (url) {
        blocked[hostOf(url)] = now() + limits.blockedMs;
        persist();
      }
    };
  }

  var api = { createGuard: createGuard, LIMITS: LIMITS, BLOCK_PAGE: '<title>Доступ обмежено' };
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.UaGuard = api;
})(this);
