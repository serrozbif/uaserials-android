import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createCipheriv, pbkdf2Sync, randomBytes, createDecipheriv } from 'node:crypto';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const core = require('../public/js/core.js');
const crypto = require('../public/js/crypto.js');
const sample = (name) => readFileSync(new URL(`fixtures/${name}`, import.meta.url), 'utf8');

test('PBKDF2-SHA512 and AES-256-CBC match node:crypto', () => {
  for (const length of [1, 15, 16, 200]) {
    const password = randomBytes(18), salt = randomBytes(256), iv = randomBytes(16), plain = randomBytes(length);
    const key = pbkdf2Sync(password, salt, 999, 32, 'sha512');
    assert.deepEqual(crypto.pbkdf2([...password], [...salt], 999, 32), [...key]);
    const cipher = createCipheriv('aes-256-cbc', key, iv);
    const data = Buffer.concat([cipher.update(plain), cipher.final()]);
    assert.deepEqual(crypto.decryptCbc([...data], [...key], [...iv]), [...plain]);
  }
});

test('home page gives shelves with posters', () => {
  const shelves = core.parseHome(sample('home.html'));
  assert.ok(shelves.length >= 4);
  assert.equal(shelves[0].url, 'https://uaserials.com/series/');
  for (const movie of shelves[0].movies) {
    assert.ok(core.isSite(movie.url) && movie.title);
    assert.match(movie.poster, /\/posters\/\d+\.jpg$/);
  }
});

test('listing has cards and the next page', () => {
  const page = core.parsePage(sample('listing.html'));
  assert.ok(page.movies.length > 10);
  assert.equal(page.next, 'https://uaserials.com/films/page/2/');
});

test('search results carry year and rating', () => {
  const [movie] = core.parsePage(sample('search.html')).movies;
  assert.equal(movie.title, 'Друзі');
  assert.equal(movie.subtitle, '1994');
  assert.match(movie.rating, /^\d(\.\d)?$/);
});

test('a page without cards is an error, not an empty list', () => {
  assert.throws(() => core.parsePage(sample('blocked.html')), /Missing cards/);
});

test('collections', () => {
  const [first] = core.parseCollections(sample('collections.html'));
  assert.match(first.url, /^https:\/\/uaserials\.com\/collections\/\d+\/$/);
  assert.ok(first.title && first.cover && Number(first.count) > 0);
});

test('title page: description, rating and decrypted players', () => {
  const html = sample('title-series.html');
  const info = core.parseInfo(html);
  assert.equal(info.rating, '9.1');
  assert.equal(core.ratingOf(html), '9.1');
  assert.match(info.meta, /2026/);
  assert.ok(info.plot.length > 50);
  const players = core.parsePlayers(html);
  assert.equal(players[0].url, 'https://tortuga.tw/embed/2947');
});

test('series embed: seasons, episodes, voices and subtitles', () => {
  const { episodes } = core.parseEmbed(sample('embed-series.html'));
  assert.deepEqual(episodes.map((e) => e.id), ['1-1', '1-2', '1-3', '2-1', '2-2', '2-3']);
  assert.ok(episodes[0].sources.length > 1);
  assert.ok(episodes[0].sources.every((s) => s.voice && core.isStream(s.url)));
  assert.match(episodes[0].sources[0].subtitles[0].url, /\.vtt$/);
});

test('film embed: one stream with subtitles', () => {
  const { sources } = core.parseEmbed(sample('vod-film.html'));
  assert.ok(core.isStream(sources[0].url));
  assert.equal(sources[0].subtitles[0].label, 'Українські');
});

test('subtitles file', () => {
  const cues = core.parseVtt('WEBVTT\n\n1\n00:00:01.500 --> 00:00:03.000\n<i>Привіт</i>\nдруже\n\n00:01:00.000 --> 00:01:02.000\nТак');
  assert.deepEqual(cues, [{ start: 1.5, end: 3, text: 'Привіт\nдруже' }, { start: 60, end: 62, text: 'Так' }]);
});

test('filters, search address and resume rules match the Android app', () => {
  const genre = core.genres('films')[0];
  assert.equal(core.filterUrl('films', genre, 2024), 'https://uaserials.com/films/f-drama/best/2024/');
  assert.equal(core.olderYearUrl('https://uaserials.com/films/f-drama/best/2024/', 'films', genre), 'https://uaserials.com/films/f-drama/best/2023/');
  assert.equal(core.olderYearUrl('https://uaserials.com/films/best/1980/', 'films', null), null);
  assert.equal(core.sectionOf('https://uaserials.com/series/'), 'series');
  assert.equal(core.sectionOf('https://uaserials.com/anime/'), null);
  assert.equal(core.years(2026).length, 47);
  assert.ok(core.searchUrl(' a b ', true).endsWith('story=a%20b&sort=rating'));
  assert.equal(core.resumePoint(14, 100, false), null);
  assert.equal(core.resumePoint(20, 100, false), 20);
  assert.equal(core.resumePoint(96, 100, false), null);
  assert.equal(core.resumePoint(50, 100, true), null);
  assert.equal(core.formatTime(3725), '1:02:05');
  assert.equal(core.episodeLabel('2-3'), 'сезон 2 · серія 3');
});

test('demo samples parse like the real pages', () => {
  const demo = (name) => readFileSync(new URL(`../public/demo/${name}.html`, import.meta.url), 'utf8');
  assert.equal(core.parseHome(demo('home')).length, 3);
  assert.ok(core.parsePage(demo('listing')).next);
  assert.ok(core.parsePage(demo('search')).movies.length > 10);
  assert.ok(core.parseCollections(demo('collections')).length > 5);
  for (const name of ['title-series', 'title-film']) {
    assert.ok(core.parseInfo(demo(name)).plot);
    assert.ok(core.parsePlayers(demo(name)).length);
  }
});
