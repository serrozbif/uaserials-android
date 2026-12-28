/* One place for the pause. Shared by the TV app and the development proxy. ES5 only. */
(function (root) {
  'use strict';
  // The site banned the home network on 28 December 2026. Until this moment nothing is asked of
  // uaserials.com, under any User-Agent. It lapses by itself; '' switches it off.
  var SITE_PAUSED_UNTIL = '2026-12-31T17:00:00Z';

  function isSiteHost(url) { return /^https?:\/\/([a-z0-9-]+\.)*uaserials\.com([:\/]|$)/i.test(url || ''); }

  function sitePaused(now, until) {
    var end = Date.parse(until === undefined ? SITE_PAUSED_UNTIL : until) || 0;
    return (now === undefined ? Date.now() : now) < end;
  }

  var api = { SITE_PAUSED_UNTIL: SITE_PAUSED_UNTIL, sitePaused: sitePaused, isSiteHost: isSiteHost };
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.UaConfig = api;
})(this);
