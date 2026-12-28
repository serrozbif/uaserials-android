/* Site and player parsing, shared by the TV app and the tests. ES5 only: the TV engine is old. */
(function (root) {
  'use strict';

  var crypto = typeof module === 'object' && module.exports ? require('./crypto.js') : root.UaCrypto;
  var SITE = 'https://uaserials.com/';
  // Not a user secret: the site's own page script sends this passphrase to every anonymous visitor.
  var PLAYER_PASSPHRASE = '297796CCB81D255125';

  function isSite(url) { return /^https:\/\/(www\.)?uaserials\.com\//.test(url || ''); }
  function isEmbed(url) { return /^https:\/\/tortuga\.tw\/(embed|vod)\/\d+$/.test(url || ''); }
  function isStream(url) { return /^https:\/\/([a-z0-9-]+\.)?tortuga\.tw\/t\/[^\/\s]+\/[^\/\s]+\/index\.m3u8$/.test(url || ''); }

  function absolute(href) {
    if (!href) return '';
    if (/^https?:\/\//.test(href)) return href;
    if (href.slice(0, 2) === '//') return 'https:' + href;
    return SITE + href.replace(/^\//, '');
  }

  // --- a small tolerant HTML tree ---

  var ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', laquo: '«', raquo: '»',
    ndash: '–', mdash: '—', hellip: '…', rsquo: '’', lsquo: '‘' };

  function decode(text) {
    return text.replace(/&(#x?[0-9a-fA-F]+|[a-zA-Z]+);/g, function (all, name) {
      if (name.charAt(0) === '#') {
        var code = name.charAt(1) === 'x' || name.charAt(1) === 'X' ? parseInt(name.slice(2), 16) : parseInt(name.slice(1), 10);
        return String.fromCharCode(code);
      }
      return ENTITIES.hasOwnProperty(name) ? ENTITIES[name] : all;
    });
  }

  var VOID = /^(area|base|br|col|embed|hr|img|input|link|meta|source|track|wbr)$/;

  function parseHtml(html) {
    var tree = { tag: '#root', attrs: {}, children: [], parent: null };
    var node = tree;
    var token = /<!--[\s\S]*?-->|<(script|style)\b(?:"[^"]*"|'[^']*'|[^'">])*>[\s\S]*?<\/\1\s*>|<\/?[a-zA-Z](?:"[^"]*"|'[^']*'|[^'">])*>|<![^>]*>/gi;
    var last = 0, m;
    function text(end) {
      if (end > last) node.children.push({ text: decode(html.slice(last, end)) });
    }
    while ((m = token.exec(html))) {
      text(m.index);
      last = token.lastIndex;
      var t = m[0];
      if (m[1] || t.charAt(1) === '!') continue;
      var name = /^<\/?([a-zA-Z][^\s\/>]*)/.exec(t)[1].toLowerCase();
      if (t.charAt(1) === '/') {
        var open = node;
        while (open !== tree && open.tag !== name) open = open.parent;
        if (open !== tree) node = open.parent;
        continue;
      }
      var el = { tag: name, attrs: {}, children: [], parent: node };
      var attr = /([^\s=\/"'<>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/g;
      attr.lastIndex = name.length + 1;
      var a;
      while ((a = attr.exec(t))) {
        var value = a[2] !== undefined ? a[2] : a[3] !== undefined ? a[3] : a[4];
        el.attrs[a[1].toLowerCase()] = value === undefined ? '' : decode(value);
      }
      node.children.push(el);
      if (!VOID.test(name) && t.charAt(t.length - 2) !== '/') node = el;
    }
    text(html.length);
    return tree;
  }

  function findAll(node, test, out) {
    out = out || [];
    var list = node.children || [];
    for (var i = 0; i < list.length; i++) {
      var child = list[i];
      if (child.tag) {
        if (test(child)) out.push(child);
        findAll(child, test, out);
      }
    }
    return out;
  }

  function first(node, test) { return findAll(node, test)[0] || null; }
  function hasClass(name) {
    return function (el) { return (' ' + (el.attrs['class'] || '').replace(/\s+/g, ' ') + ' ').indexOf(' ' + name + ' ') >= 0; };
  }
  function byTag(tag) { return function (el) { return el.tag === tag; }; }

  function textOf(node) {
    if (!node) return '';
    var out = '';
    (function walk(n) {
      if (n.text !== undefined) out += n.text;
      else n.children.forEach(walk);
    })(node);
    return out.replace(/\s+/g, ' ').trim();
  }

  function textByClass(node, name) { return textOf(first(node, hasClass(name))); }

  function imageOf(el) {
    var img = first(el, byTag('img'));
    if (!img) return null;
    var url = absolute(img.attrs['data-src'] || img.attrs.src);
    return { url: isSite(url) ? url : '', alt: img.attrs.alt || '' };
  }

  function unique(items) {
    var seen = {};
    return items.filter(function (item) {
      if (seen[item.url]) return false;
      seen[item.url] = true;
      return true;
    });
  }

  // --- catalogue ---

  function cards(node) {
    var short = hasClass('short-img'), card = hasClass('uas-card');
    return unique(findAll(node, function (el) {
      return el.tag === 'a' && (short(el) || (card(el) && el.attrs['data-uas-type'] === 'post'));
    }).map(function (a) {
      var url = absolute(a.attrs.href);
      var img = imageOf(a);
      if (!img || !isSite(url)) return null;
      var title = textByClass(a, 'uas-card__title') || img.alt;
      if (!title) return null;
      var label = hasClass('short-label'), year = hasClass('uas-card__year');
      var labels = findAll(a, function (el) { return label(el) || year(el); }).map(textOf).filter(Boolean);
      return { url: url, title: title, poster: img.url, subtitle: labels.join('  ·  '), rating: textByClass(a, 'uas-card__rating') };
    }).filter(Boolean));
  }

  function parseHome(html) {
    var shelves = findAll(parseHtml(html), hasClass('sect')).map(function (section) {
      var heading = first(section, hasClass('main-title'));
      var link = heading && first(heading, byTag('a'));
      if (!link) return null;
      var url = absolute(link.attrs.href);
      var movies = cards(section);
      return movies.length && isSite(url) ? { title: textOf(link), url: url, movies: movies } : null;
    }).filter(Boolean);
    if (!shelves.length) throw new Error('Missing sections');
    return shelves;
  }

  function parsePage(html) {
    var doc = parseHtml(html);
    var movies = cards(doc);
    if (!movies.length && !first(doc, hasClass('uas-res'))) throw new Error('Missing cards');
    var next = null;
    var navigation = first(doc, hasClass('navigation'));
    if (navigation) {
      var current = 1;
      findAll(navigation, byTag('span')).some(function (span) {
        var n = /^\d+$/.test(textOf(span)) ? parseInt(textOf(span), 10) : 0;
        if (n) current = n;
        return !!n;
      });
      findAll(navigation, byTag('a')).some(function (a) {
        if (textOf(a) !== String(current + 1)) return false;
        var url = absolute(a.attrs.href);
        if (isSite(url)) next = url;
        return true;
      });
    }
    return { movies: movies, next: next };
  }

  function parseCollections(html) {
    var out = [];
    findAll(parseHtml(html), hasClass('uas-collection')).forEach(function (box) {
      findAll(box, byTag('a')).forEach(function (a) {
        var url = absolute(a.attrs.href);
        var img = imageOf(a);
        var title = textByClass(a, 'uas-col-title');
        if (isSite(url) && title) out.push({ url: url, title: title, cover: img ? img.url : '', count: textByClass(a, 'uas-col-count') });
      });
    });
    if (!out.length) throw new Error('Missing collections');
    return unique(out);
  }

  function parseInfo(html) {
    var doc = parseHtml(html);
    var lists = findAll(doc, hasClass('short-list'));
    var year = '', genres = '';
    lists.forEach(function (list) {
      findAll(list, byTag('a')).forEach(function (a) {
        if (!year && (a.attrs.href || '').indexOf('/year/') >= 0) year = textOf(a);
      });
      findAll(list, byTag('li')).forEach(function (li) {
        if (!genres && textOf(li).indexOf('Жанр:') === 0) genres = findAll(li, byTag('a')).map(textOf).slice(0, 3).join(', ');
      });
    });
    var imdb = first(doc, hasClass('short-rate-imdb'));
    return {
      rating: imdb ? textOf(first(imdb, byTag('span'))) : '',
      meta: [year, textByClass(doc, 'short-agerating'), genres].filter(Boolean).join('   •   '),
      plot: textByClass(doc, 'ftext')
    };
  }

  function ratingOf(html) {
    var m = /short-rate-imdb[^>]*><span>([0-9]+(?:\.[0-9]+)?)<\/span>/.exec(html);
    return m ? m[1] : '';
  }

  // --- filters ---

  var SERIES = [['Драма', 'drama'], ['Комедія', 'comedy'], ['Мелодрама', 'melodrama'], ['Фантастика', 'fantastic'],
    ['Фентезі', 'fantasy'], ['Жахи', 'horror'], ['Трилер', 'thriller'], ['Детектив', 'detective'], ['Кримінал', 'crime'],
    ['Бойовик', 'action'], ['Вестерн', 'western'], ['Сімейний', 'family'], ['Пригоди', 'adventure'],
    ['Історичний', 'history'], ['Військовий', 'war'], ['Біографічний', 'biography'], ['Спортивний', 'sport'],
    ['Музичний', 'music'], ['Документальний', 'documentary']].map(function (g) { return { label: g[0], slug: g[1] }; });
  var FILMS = SERIES.concat([{ label: 'Мюзикл', slug: 'musical' }, { label: 'Короткий метр', slug: 'short' }])
    .map(function (g) { return { label: g.label, slug: 'f-' + g.slug }; });
  var SECTIONS = { films: FILMS, series: SERIES, cartoons: [], fcartoon: [] };
  var MIN_YEAR = 1980;

  function sectionOf(url) {
    if (!isSite(url)) return null;
    var segment = url.replace(/^https:\/\/[^\/]+\//, '').split('?')[0].replace(/^\/+|\/+$/g, '');
    return SECTIONS.hasOwnProperty(segment) ? segment : null;
  }

  function years(now) {
    var out = [];
    for (var y = now || new Date().getFullYear(); y >= MIN_YEAR; y--) out.push(y);
    return out;
  }

  function filterUrl(section, genre, year) {
    return SITE + section + '/' + (genre ? genre.slug + '/' : '') + (year ? 'best/' + year + '/' : '');
  }

  /* In the all-years rating mode the next page after a year's last one is the older year's ranking. */
  function olderYearUrl(url, section, genre) {
    var m = /\/best\/(\d{4})\//.exec(url);
    return m && +m[1] > MIN_YEAR ? filterUrl(section, genre, +m[1] - 1) : null;
  }

  function searchUrl(query, byRating) {
    return SITE + 'index.php?do=search&subaction=search&story=' + encodeURIComponent(query.trim()) + (byRating ? '&sort=rating' : '');
  }

  // --- player ---

  function base64Bytes(text) {
    var alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
    var clean = text.replace(/[^A-Za-z0-9+\/]/g, ''), out = [], bits = 0, value = 0;
    for (var i = 0; i < clean.length; i++) {
      value = ((value << 6) | alphabet.indexOf(clean.charAt(i))) & 0xffffff;
      bits += 6;
      if (bits >= 8) {
        bits -= 8;
        out.push((value >> bits) & 255);
      }
    }
    return out;
  }

  function utf8(bytes) {
    var escaped = bytes.map(function (b) { return (b < 16 ? '%0' : '%') + b.toString(16); }).join('');
    return decodeURIComponent(escaped);
  }

  function hexBytes(hex) {
    var out = [];
    for (var i = 0; i < hex.length; i += 2) out.push(parseInt(hex.substr(i, 2), 16));
    return out;
  }

  function asciiBytes(text) {
    return text.split('').map(function (c) { return c.charCodeAt(0); });
  }

  /* The players of a title page: [{tabName, url}], from the site's encrypted player-control attribute. */
  function parsePlayers(html) {
    var control = first(parseHtml(html), byTag('player-control'));
    if (!control || !control.attrs['data-tag1']) return [];
    var data = JSON.parse(control.attrs['data-tag1']);
    var key = crypto.pbkdf2(asciiBytes(PLAYER_PASSPHRASE), hexBytes(data.salt), 999, 32);
    var plain = crypto.decryptCbc(base64Bytes(data.ciphertext), key, hexBytes(data.iv));
    return JSON.parse(utf8(plain)).filter(function (p) { return isEmbed(p.url); });
  }

  /* The video provider scrambles player values with a rolling XOR keyed by the first byte. */
  function descramble(value) {
    var bytes = base64Bytes(value);
    return utf8(bytes.slice(1).map(function (b, i) { return b ^ ((bytes[0] + 13 + 7 * i) & 255); }));
  }

  /* "[label]url,[label]url" -> [{label, url}] */
  function parseSubtitles(text) {
    var out = [], m, pattern = /\[([^\]]*)\](https:\/\/tortuga\.tw\/[^,;\s\[\)]+\.vtt)/g;
    while ((m = pattern.exec(text || ''))) out.push({ label: m[1], url: m[2] });
    return out;
  }

  /* "{Voice}url(subtitle:[..]url);{Voice}url" or a plain URL -> [{voice, url, subtitles}] */
  function parseSources(file) {
    return String(file || '').split(';').map(function (part) {
      var voice = /^\s*\{([^}]*)\}/.exec(part);
      var url = /https:\/\/[^\s(){}\[\],]+\.m3u8/.exec(part);
      if (!url || !isStream(url[0])) return null;
      return { voice: voice ? voice[1] : '', url: url[0], subtitles: parseSubtitles(part) };
    }).filter(Boolean);
  }

  /* An embed or vod page: {episodes: [{id, season, seasonTitle, title, sources}]} or {sources: [...]}. */
  function parseEmbed(html) {
    function value(name) {
      var m = new RegExp('\\b' + name + '\\s*:\\s*"([^"]*)"').exec(html);
      return m && m[1] ? descramble(m[1]) : '';
    }
    var file = value('file');
    if (file.charAt(0) === '[' && file.charAt(1) === '{') {
      var episodes = [];
      JSON.parse(file).forEach(function (season, s) {
        var list = season.folder || [season];
        list.forEach(function (episode, e) {
          var sources = parseSources(episode.file);
          var subtitles = parseSubtitles(episode.subtitle);
          sources.forEach(function (source) { if (!source.subtitles.length) source.subtitles = subtitles; });
          if (!sources.length) return;
          episodes.push({
            id: episode.id || (s + 1) + '-' + (e + 1),
            season: s,
            seasonTitle: season.folder ? season.title : 'Сезон ' + (s + 1),
            title: episode.title,
            sources: sources
          });
        });
      });
      if (!episodes.length) throw new Error('No video');
      return { episodes: episodes };
    }
    var sources = parseSources(file);
    if (!sources.length) throw new Error('No video');
    var subtitles = parseSubtitles(value('subtitle'));
    sources.forEach(function (source) { if (!source.subtitles.length) source.subtitles = subtitles; });
    return { sources: sources };
  }

  function parseVtt(text) {
    function seconds(t) {
      return t.replace(',', '.').split(':').reduce(function (sum, part) { return sum * 60 + parseFloat(part); }, 0);
    }
    return text.replace(/\r/g, '').split(/\n\n+/).map(function (block) {
      var lines = block.split('\n');
      for (var i = 0; i < lines.length; i++) {
        var m = /([\d:.,]+)\s*-->\s*([\d:.,]+)/.exec(lines[i]);
        if (m) return { start: seconds(m[1]), end: seconds(m[2]), text: decode(lines.slice(i + 1).join('\n').replace(/<[^>]*>/g, '')) };
      }
      return null;
    }).filter(Boolean);
  }

  // --- progress ---

  var MIN_RESUME = 15;
  var FINISHED = 0.95;

  /* Seconds worth resuming from, or null to forget the position. */
  function resumePoint(position, duration, completed) {
    if (completed || position < MIN_RESUME) return null;
    if (duration > 0 && position >= duration * FINISHED) return null;
    return position;
  }

  function formatTime(seconds) {
    var total = Math.max(0, Math.floor(seconds || 0));
    var h = Math.floor(total / 3600), m = Math.floor(total / 60) % 60, s = total % 60;
    function two(n) { return (n < 10 ? '0' : '') + n; }
    return h > 0 ? h + ':' + two(m) + ':' + two(s) : m + ':' + two(s);
  }

  function episodeLabel(id) {
    var parts = String(id).split('-');
    return parts.length < 2 ? 'серія ' + id : 'сезон ' + parts[0] + ' · серія ' + parts[1];
  }

  var api = {
    SITE: SITE, isSite: isSite, isEmbed: isEmbed, isStream: isStream,
    parseHome: parseHome, parsePage: parsePage, parseCollections: parseCollections, parseInfo: parseInfo, ratingOf: ratingOf,
    sectionOf: sectionOf, genres: function (s) { return SECTIONS[s] || []; }, years: years, filterUrl: filterUrl,
    olderYearUrl: olderYearUrl, searchUrl: searchUrl,
    parsePlayers: parsePlayers, parseEmbed: parseEmbed, parseVtt: parseVtt, descramble: descramble,
    resumePoint: resumePoint, formatTime: formatTime, episodeLabel: episodeLabel
  };
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.UaCore = api;
})(this);
