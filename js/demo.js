/* Demo mode: saved samples stand in for the site. Video still comes from the video host. */
(function (root) {
  'use strict';
  var app = root.app;

  // Title pages of the two sample series; every other title gets the sample film.
  var SERIES = /\/(12984|12982|12981|12976|12865|1962|12977|9362)-[^\/]*\.html$/;

  function sample(url) {
    if (url === 'https://uaserials.com/') return 'home';
    if (url === 'https://uaserials.com/collections/') return 'collections';
    if (url.indexOf('do=search') >= 0) return 'search';
    if (/\.html$/.test(url)) return SERIES.test(url) ? 'title-series' : 'title-film';
    return 'listing';
  }

  app.demoFetch = function (url, done, low) {
    // Player pages and subtitles are on the video host, which the pause does not concern.
    if (url.indexOf('https://tortuga.tw/') === 0) return app.request(url, done, low);
    var request = new XMLHttpRequest();
    request.open('GET', 'demo/' + sample(url) + '.html', true);
    request.onload = function () { done(request.status === 200 ? null : request.status, request.responseText); };
    request.onerror = function () { done('network', ''); };
    request.send();
  };
})(this);
