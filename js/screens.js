/* Catalogue screens: home, listings with filters, search, favourites, collections, title page, pickers. */
(function (root) {
  'use strict';
  var C = root.UaCore, app = root.app;
  var el = app.el, add = app.add;

  // --- building blocks ---

  function chip(label, activate, on) {
    return app.focusable(el('div', 'chip' + (on ? ' on' : ''), label), activate);
  }

  function screen(className) {
    var node = el('div', 'screen' + (className ? ' ' + className : ''));
    var scroll = el('div', 'scroll');
    node.appendChild(scroll);
    return { node: node, scroll: scroll };
  }

  function header(title) {
    return add(el('div', 'bar'), chip('← Назад', function () { app.pop(); }), el('h1', null, title));
  }

  function spinner() { return add(el('div', 'note'), el('div', 'spin')); }

  var REFUSED = {
    blocked: 'Сайт заблокував доступ із цієї мережі. Застосунок припинив запити до нього.',
    paused: 'Звернення до uaserials.com призупинено до 31 грудня: сайт заблокував цю мережу.'
  };

  // Another address of the same page, so the demo and the real app share one install.
  function demoChip() {
    return app.demo
      ? chip('Вийти з демо', function () { location.href = 'index.html'; })
      : chip('Відкрити демо-режим', function () { location.href = 'index.html?demo=1'; }, true);
  }

  function failure(retry, error) {
    var text = REFUSED[error] ? REFUSED[error] : error === 429 ? 'Забагато запитів. Зачекайте хвилину.' : 'Не вдалося завантажити дані. Перевірте інтернет.';
    return add(el('div', 'note'), el('div', null, text), error === 'paused' || error === 'blocked' ? demoChip() : null, chip('Повторити', retry));
  }

  // Posters load only when focus gets close: the TV has little memory.
  function lazy(url) {
    var img = el('img');
    if (app.image(url)) img.setAttribute('data-src', url);
    else img.className = 'hidden';
    img.alt = '';
    return img;
  }

  // Where there is no picture the name is written on the tile.
  function artwork(url, name) {
    return add(el('div', 'art'), lazy(url), app.image(url) ? null : el('div', 'ph', name));
  }

  function loadImages(node) {
    var images = node.querySelectorAll('img[data-src]');
    for (var i = 0; i < images.length; i++) {
      var img = images[i];
      var box = img.getBoundingClientRect();
      if (box.top < window.innerHeight * 2 && box.left < window.innerWidth * 2) {
        img.src = img.getAttribute('data-src');
        img.removeAttribute('data-src');
      }
    }
  }
  app.loadImages = loadImages;

  // Ratings are not part of most listings. The site bans addresses that fetch many pages at once,
  // so only the card the focus rests on is looked up, and the answer is kept.
  var RATINGS = 400;
  var ratings = app.load('ratings', {}), ratingTimer = null;

  function showRating(card, rating) {
    if (rating && !card.querySelector('.rate')) card.querySelector('.art').appendChild(el('div', 'rate', '★ ' + rating));
  }

  function rate(card, url) {
    clearTimeout(ratingTimer);
    if (card.querySelector('.rate') || ratings[url] !== undefined) return showRating(card, ratings[url]);
    ratingTimer = setTimeout(function () {
      if (app.top().focused !== card) return;
      app.get(url, C.ratingOf, function (error, rating) {
        if (error) return;
        if (Object.keys(ratings).length >= RATINGS) ratings = {};
        ratings[url] = rating;
        app.save('ratings', ratings);
        showRating(card, rating);
      }, true);
    }, 1500);
  }

  function movieCard(movie) {
    var card = el('div', 'card');
    var art = artwork(movie.poster, movie.title);
    add(card, art, el('div', 'name', movie.title), el('div', 'sub', movie.subtitle));
    card.setAttribute('data-url', movie.url);
    showRating(card, movie.rating || ratings[movie.url]);
    app.focusable(card, function () { openTitle(movie); });
    card.focused = function () {
      loadImages(app.top().node);
      rate(card, movie.url);
      if (card.near) card.near();
    };
    return card;
  }

  function moreCard(activate, wide) {
    var card = add(el('div', (wide ? 'wide' : 'card') + ' more'), el('div', 'art', 'Усі →'));
    app.focusable(card, activate);
    card.focused = function () { loadImages(app.top().node); };
    return card;
  }

  function collectionCard(item) {
    var card = el('div', 'wide');
    add(card, artwork(item.cover, item.title), el('div', 'name', item.title), el('div', 'sub', item.count ? item.count + ' назв' : ''));
    app.focusable(card, function () { openListing({ title: item.title, url: item.url }); });
    card.focused = function () { loadImages(app.top().node); };
    return card;
  }

  function row(title, cards) {
    var strip = el('div', 'strip');
    cards.forEach(function (c) { strip.appendChild(c); });
    return add(el('div'), el('h2', null, title), strip);
  }

  // --- home ---

  function home() {
    var view = screen();
    var shelves = null, collections = null, failed = null, shownHistory = '';

    function top() {
      return add(el('div', 'bar'), add(el('div', 'brand'), el('span', null, 'UA'), document.createTextNode(app.demo ? 'Serials · ДЕМО' : 'Serials')),
        app.demo ? demoChip() : null,
        chip('Пошук', openSearch), chip('Обране', openSaved), chip('Добірки', openCollections));
    }

    function render() {
      var focused = view.focused, key = null, index = 0;
      if (focused && view.scroll.contains(focused)) {
        key = focused.parentNode.getAttribute('data-row');
        index = Array.prototype.indexOf.call(focused.parentNode.children, focused);
      }
      app.clear(view.scroll);
      view.scroll.appendChild(top());
      if (failed) view.scroll.appendChild(failure(load, failed));
      else if (!shelves) view.scroll.appendChild(spinner());
      else {
        var history = app.history();
        shownHistory = JSON.stringify(history);
        if (history.length) addRow('recent', 'Ви дивились', history.map(movieCard));
        else view.scroll.appendChild(hero(shelves[0].movies[0]));
        shelves.forEach(function (shelf, i) {
          if (i === 2 && collections) {
            addRow('collections', 'Добірки', collections.slice(0, 12).map(collectionCard).concat(moreCard(openCollections, true)));
          }
          addRow(shelf.url, shelf.title, shelf.movies.map(movieCard).concat(moreCard(function () { openListing(shelf); })));
        });
      }
      if (app.top() !== view) return;
      var target = key && view.scroll.querySelector('[data-row="' + key + '"]');
      app.focus(target ? target.children[Math.min(index, target.children.length - 1)]
        : view.scroll.querySelector('.strip .f, .hero .f, .note .f'));
      loadImages(view.node);
    }

    function addRow(key, title, cards) {
      var node = row(title, cards);
      node.lastChild.setAttribute('data-row', key);
      view.scroll.appendChild(node);
    }

    function hero(movie) {
      var node = el('div', 'hero');
      var img = app.image(movie.poster) ? el('img') : null;
      if (img) img.src = movie.poster;
      var button = chip('▶ Деталі', function () { openTitle(movie); }, true);
      return add(node, el('div', 'over', 'НОВЕ НА САЙТІ'), el('div', 'title', movie.title), button, img);
    }

    function load() {
      failed = null;
      render();
      app.get(C.SITE, C.parseHome, function (error, value) {
        if (error) failed = error;
        else shelves = value;
        app.log(error ? 'home failed ' + error : 'home loaded ' + value.length + ' shelves');
        render();
        app.get(C.SITE + 'collections/', C.parseCollections, function (e, list) {
          if (e) return;
          collections = list;
          render();
        });
      });
    }

    view.shown = load;
    view.resumed = function () {
      if (shelves && JSON.stringify(app.history()) !== shownHistory) render();
    };
    return view;
  }

  // --- listings ---

  /* A grid fed page by page; `source.url` is the next page to load. */
  function pager(view) {
    var grid = el('div', 'grid');
    var footer = el('div');
    var state = { next: null, loading: false, seen: {}, count: 0, turn: 0, older: null, empty: 'Нічого не знайдено' };

    function near() {
      var cards = grid.children;
      var index = Array.prototype.indexOf.call(cards, view.focused);
      if (index >= 0 && index >= cards.length - 13) load();
    }

    function load() {
      if (state.loading || !state.next) return;
      var turn = state.turn, url = state.next;
      state.loading = true;
      app.clear(footer);
      footer.appendChild(spinner());
      app.get(url, C.parsePage, function (error, page) {
        if (turn !== state.turn) return;
        state.loading = false;
        app.clear(footer);
        if (error) {
          // A year without titles is skipped in the all-years rating mode.
          var older = (error === 404 || error === 'Missing cards') && state.older && state.older(url);
          if (older) { state.next = older; return load(); }
          if (error === 404 || error === 'Missing cards') { state.next = null; return finish(); }
          footer.appendChild(failure(load, error));
          return;
        }
        page.movies.forEach(append);
        state.next = page.next && page.next !== url ? page.next : state.older && state.older(url);
        app.loadImages(view.node);
        if (app.top() === view && (!view.focused || !view.node.contains(view.focused))) app.focus(grid.firstChild);
        finish();
        if (state.count < 12) load();
      });
    }

    function append(movie) {
      if (state.seen[movie.url]) return;
      state.seen[movie.url] = true;
      state.count++;
      var card = movieCard(movie);
      card.near = near;
      grid.appendChild(card);
    }

    function finish() {
      if (!state.count && !state.next) footer.appendChild(el('div', 'note', state.empty));
    }

    return {
      grid: grid,
      footer: footer,
      reset: function (url, older, empty) {
        state.turn++;
        state.next = url;
        state.loading = false;
        state.seen = {};
        state.count = 0;
        state.older = older || null;
        state.empty = empty || 'Нічого не знайдено';
        app.clear(grid);
        app.clear(footer);
        view.scroll.scrollTop = 0;
        load();
      },
      append: append,
      finish: finish
    };
  }

  function openListing(shelf) {
    var view = screen();
    var section = C.sectionOf(shelf.url);
    var genre = null, year = null, byRating = false;
    var chips = el('div', 'chips');
    var list = pager(view);
    add(view.scroll, header(shelf.title), chips, list.grid, list.footer);

    function renderChips(focusIndex) {
      app.clear(chips);
      if (!section) return;
      var genres = C.genres(section), years = C.years();
      if (genres.length) {
        chips.appendChild(chip('Жанр: ' + (genre ? genre.label : 'усі'), function () {
          pick('Жанр', ['Усі'].concat(genres.map(function (g) { return g.label; })), genre ? genre.label : 'Усі', function (i) {
            genre = genres[i - 1] || null;
            apply(0);
          });
        }, !!genre));
      }
      chips.appendChild(chip('Рік: ' + (year || 'усі'), function () {
        pick('Рік', ['Усі'].concat(years.map(String)), year ? String(year) : 'Усі', function (i) {
          // A year page is already ordered by rating.
          if (year && !years[i - 1]) byRating = false;
          year = years[i - 1] || null;
          apply(genres.length ? 1 : 0);
        });
      }, !!year));
      var sorted = !!year || byRating;
      chips.appendChild(chip('Сортування: ' + (sorted ? 'за рейтингом' : 'останні оновлення'), function () {
        pick('Сортування', ['Останні оновлення', 'За рейтингом'], sorted ? 'За рейтингом' : 'Останні оновлення', function (i) {
          byRating = i === 1;
          if (!byRating) year = null;
          apply(genres.length ? 2 : 1);
        });
      }, sorted));
      if (genre || year) chips.appendChild(chip('✕ Скинути', function () { genre = null; year = null; byRating = false; apply(0); }));
      if (focusIndex !== undefined && app.top() === view) app.focus(chips.children[focusIndex]);
    }

    function apply(focusIndex) {
      renderChips(focusIndex);
      var ranked = byRating && !year;
      var url = section ? C.filterUrl(section, genre, year || (ranked ? C.years()[0] : null)) : shelf.url;
      list.reset(url, ranked ? function (link) { return C.olderYearUrl(link, section, genre); } : null,
        genre || year ? 'За вибраними фільтрами нічого не знайдено' : null);
    }

    app.push(view);
    renderChips();
    list.reset(shelf.url);
    app.focus(view.node.querySelector('.f'));
  }

  function openSearch() {
    var view = screen();
    var byRating = false, query = '';
    var input = el('input');
    input.type = 'text';
    input.placeholder = 'Назва фільму або серіалу';
    var list = pager(view);
    var sort = chip('', function () {
      pick('Сортування', ['За релевантністю', 'За рейтингом'], byRating ? 'За рейтингом' : 'За релевантністю', function (i) {
        byRating = i === 1;
        label();
        app.focus(sort);
        if (query) run();
      });
    });
    function label() {
      sort.textContent = 'Сортування: ' + (byRating ? 'за рейтингом' : 'за релевантністю');
      sort.classList.toggle('on', byRating);
    }
    function run() {
      list.reset(C.searchUrl(query, byRating), null, 'За запитом «' + query + '» нічого не знайдено');
    }
    function submit() {
      if (!input.value.trim()) return;
      query = input.value.trim();
      input.blur();
      app.focus(find);
      run();
    }
    app.focusable(input, function () { input.focus(); });
    input.submit = submit;
    var find = chip('Знайти', submit, true);
    label();
    add(view.scroll, header('Пошук'), add(el('div', 'bar'), input, find, sort), list.grid, list.footer);
    app.push(view);
    app.focus(input);
    input.focus();
  }

  function openSaved() {
    var view = screen();
    var grid = el('div', 'grid');
    add(view.scroll, header('Обране'), grid);
    var shown = null;
    function render() {
      var list = app.favorites();
      if (JSON.stringify(list) === shown) return;
      shown = JSON.stringify(list);
      app.clear(grid);
      list.forEach(function (movie) { grid.appendChild(movieCard(movie)); });
      if (!list.length) grid.appendChild(el('div', 'note', 'Додайте фільм або серіал до обраного на сторінці опису.'));
    }
    view.resumed = function () { render(); app.loadImages(view.node); };
    app.push(view);
    render();
    app.focus(grid.querySelector('.f') || view.node.querySelector('.f'));
    app.loadImages(view.node);
  }

  function openCollections() {
    var view = screen();
    var grid = el('div', 'grid');
    add(view.scroll, header('Добірки'), grid);
    function load() {
      app.clear(grid);
      grid.appendChild(spinner());
      app.get(C.SITE + 'collections/', C.parseCollections, function (error, list) {
        app.clear(grid);
        if (error) grid.appendChild(failure(load, error));
        else list.forEach(function (item) { grid.appendChild(collectionCard(item)); });
        if (app.top() === view) {
          app.focus(grid.querySelector('.f'));
          app.loadImages(view.node);
        }
      });
    }
    app.push(view);
    app.focus(view.node.querySelector('.f'));
    load();
  }

  // --- option picker ---

  function pick(title, options, selected, done) {
    var view = screen('modal');
    view.modal = true;
    var panel = el('div', 'panel');
    view.node.replaceChild(panel, view.scroll);
    panel.appendChild(view.scroll);
    var chips = el('div', 'chips');
    var current = null;
    options.forEach(function (label, i) {
      var item = chip(label, function () { app.pop(); done(i); }, label === selected);
      if (label === selected) current = item;
      chips.appendChild(item);
    });
    add(view.scroll, el('h2', null, title), chips);
    app.push(view);
    app.focus(current);
  }

  // --- title page ---

  var PAGE_TTL = 20 * 60 * 1000;

  function openTitle(movie) {
    var view = screen();
    var info = null, players = null, video = null, loadedAt = 0, failed = null;

    /* Player links carry short-lived tokens, so old ones are fetched again before playing. */
    function loadVideo(done) {
      var main = players.filter(function (p) { return !/трейлер/i.test(p.tabName); })[0];
      if (!main) return done('Сайт не надав відео для цієї назви');
      app.get(main.url, C.parseEmbed, function (error, value) {
        if (error) return done('Сайт не надав сумісного відеопотоку');
        video = value;
        loadedAt = Date.now();
        done(null);
      });
    }

    function load() {
      failed = null;
      render();
      app.get(movie.url, function (html) { return { info: C.parseInfo(html), players: C.parsePlayers(html) }; }, function (error, value) {
        if (error) { failed = REFUSED[error] || 'Не вдалося завантажити сторінку'; return render(); }
        info = value.info;
        players = value.players;
        render();
        loadVideo(function (message) {
          failed = message;
          render();
        });
      });
    }

    function fresh(then) {
      if (Date.now() - loadedAt < PAGE_TTL) return then();
      loadVideo(function (message) {
        if (message) { failed = message; return render(); }
        then();
      });
    }

    function playFilm(position) {
      fresh(function () {
        var voice = app.load('voice:' + movie.url, '');
        var source = video.sources.filter(function (s) { return s.voice === voice; })[0] || video.sources[0];
        app.remember(movie);
        app.play({ url: movie.url, title: movie.title, source: source, position: position });
      });
    }

    function actions() {
      var box = el('div', 'chips');
      if (failed) {
        box.appendChild(chip('Повторити', load, true));
      } else if (!video) {
        return spinner();
      } else if (video.episodes) {
        var last = app.last(movie.url);
        var position = last && app.position(movie.url, last.episode);
        if (position) {
          box.appendChild(chip('▶ Продовжити: ' + C.episodeLabel(last.episode) + ' з ' + C.formatTime(position), function () {
            fresh(function () { playEpisode(last.episode, last.voice); });
          }, true));
        }
        box.appendChild(chip('☰ Вибрати серію', function () { openEpisodes(movie, video, fresh, playEpisode); }, !position));
      } else {
        var saved = app.position(movie.url);
        if (saved) {
          add(box, chip('▶ Продовжити з ' + C.formatTime(saved), function () { playFilm(saved); }, true),
            chip('↺ Спочатку', function () { playFilm(0); }));
        } else {
          box.appendChild(chip('▶ Дивитися', function () { playFilm(0); }, true));
        }
        var voices = video.sources.map(function (s) { return s.voice; }).filter(Boolean);
        if (voices.length > 1) {
          var voice = app.load('voice:' + movie.url, voices[0]);
          box.appendChild(chip('Озвучення: ' + voice, function () {
            pick('Озвучення', voices, voice, function (i) { app.save('voice:' + movie.url, voices[i]); render(); });
          }));
        }
      }
      var trailer = players && players.filter(function (p) { return /трейлер/i.test(p.tabName); })[0];
      if (trailer) box.appendChild(chip('Трейлер', function () {
        app.get(trailer.url, C.parseEmbed, function (error, value) {
          if (!error && value.sources) app.play({ title: movie.title + ' — трейлер', source: value.sources[0], position: 0 });
        });
      }));
      var saved2 = app.isFavorite(movie.url);
      var favorite = chip(saved2 ? '♥ Вилучити з обраного' : '♡ До обраного', function () {
        app.toggleFavorite(movie);
        render();
        app.focus(view.node.querySelector('[data-favorite]'));
      });
      favorite.setAttribute('data-favorite', '1');
      box.appendChild(favorite);
      return box;
    }

    function playEpisode(id, voice) {
      var episode = video.episodes.filter(function (e) { return e.id === id; })[0];
      if (!episode) return;
      var source = episode.sources.filter(function (s) { return s.voice === voice; })[0] || episode.sources[0];
      app.remember(movie);
      app.setLast(movie.url, id, source.voice);
      app.play({
        url: movie.url, episode: id, title: movie.title + ' · ' + C.episodeLabel(id), source: source,
        position: app.position(movie.url, id) || 0
      });
    }

    function render() {
      var index = view.focused ? Array.prototype.indexOf.call(view.scroll.querySelectorAll('.f'), view.focused) : -1;
      app.clear(view.scroll);
      var body = el('div', 'body');
      var poster = app.image(movie.poster) ? el('img', 'poster') : el('div', 'poster');
      if (poster.tagName === 'IMG') poster.src = movie.poster;
      add(body, el('h3', null, movie.title), movie.subtitle && el('div', 'meta', movie.subtitle));
      if (info) {
        add(body, info.rating && el('div', 'imdb', 'IMDb  ' + info.rating), info.meta && el('div', 'meta', info.meta),
          el('div', 'plot', info.plot || ''));
      }
      if (failed) body.appendChild(el('div', 'meta', failed));
      body.appendChild(info || failed ? actions() : spinner());
      add(view.scroll, add(el('div', 'bar'), chip('← Назад', function () { app.pop(); })), add(el('div', 'details'), poster, body));
      if (app.top() !== view) return;
      var all = view.scroll.querySelectorAll('.f');
      // The main action is focused until the user moves somewhere else.
      app.focus(index > 0 ? all[Math.min(index, all.length - 1)] : all[1] || all[0]);
    }

    view.resumed = function () { view.focused = null; render(); };
    app.push(view);
    load();
  }

  // --- episodes ---

  function openEpisodes(movie, video, fresh, play) {
    var view = screen();
    var last = app.last(movie.url);
    var current = video.episodes.filter(function (e) { return last && e.id === last.episode; })[0];
    var season = current ? current.season : video.episodes[0].season;
    var voice = (last && last.voice) || video.episodes[0].sources[0].voice;

    function unique(list) {
      return list.filter(function (item, i) { return list.indexOf(item) === i; });
    }
    function voicesOf(episodes) {
      return unique([].concat.apply([], episodes.map(function (e) { return e.sources.map(function (s) { return s.voice; }); }))).filter(Boolean);
    }

    function render(focusKey) {
      var scrollTop = view.scroll.scrollTop;
      app.clear(view.scroll);
      view.scroll.appendChild(header(movie.title));
      var voices = voicesOf(video.episodes);
      if (voices.length && voices.indexOf(voice) < 0) voice = voices[0];
      var has = function (e) { return !voice || e.sources.some(function (s) { return s.voice === voice; }); };
      var seasons = unique(video.episodes.filter(has).map(function (e) { return e.season; }));
      if (seasons.indexOf(season) < 0) season = seasons[0];
      var episodes = video.episodes.filter(function (e) { return e.season === season && has(e); });

      function group(label, items, className) {
        var box = el('div', 'chips' + (className ? ' ' + className : ''));
        items.forEach(function (item) { box.appendChild(item); });
        add(view.scroll, el('div', 'label', label), box);
      }
      function keyed(node, key) { node.setAttribute('data-key', key); return node; }

      if (voices.length > 1) {
        group('Озвучення', voices.map(function (name, i) {
          return keyed(chip(name, function () { voice = name; render('v' + i); }, name === voice), 'v' + i);
        }));
      }
      if (seasons.length > 1) {
        group('Сезон', seasons.map(function (s) {
          var title = video.episodes.filter(function (e) { return e.season === s; })[0].seasonTitle;
          return keyed(chip(title, function () { season = s; render('s' + s); }, s === season), 's' + s);
        }));
      }
      var mark = null;
      group('Серія', episodes.map(function (episode) {
        var node = chip(episode.title, function () {
          fresh(function () {
            // A refreshed list has new links; the id stays the same.
            play(episode.id, voice);
          });
        }, current && episode.id === current.id);
        var position = app.position(movie.url, episode.id);
        if (position) node.appendChild(el('small', null, 'з ' + C.formatTime(position)));
        if (current && episode.id === current.id) mark = node;
        return keyed(node, episode.id);
      }), 'episodes');
      if (app.top() !== view) return;
      view.scroll.scrollTop = focusKey ? scrollTop : 0;
      var target = focusKey && view.scroll.querySelector('[data-key="' + focusKey + '"]');
      app.focus(target || mark || view.scroll.querySelector('.episodes .f'));
    }

    view.resumed = function () {
      last = app.last(movie.url);
      current = video.episodes.filter(function (e) { return last && e.id === last.episode; })[0];
      var key = current && current.id;
      if (current) season = current.season;
      // After a finished episode the next one is one click away.
      if (current && view.finished === current.id) {
        var next = video.episodes[video.episodes.indexOf(current) + 1];
        if (next) { season = next.season; key = next.id; }
      }
      view.finished = null;
      view.focused = null;
      render(key);
    };
    app.push(view);
    render();
  }

  app.home = home;
})(this);
