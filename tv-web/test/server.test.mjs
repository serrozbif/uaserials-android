import test from 'node:test';
import assert from 'node:assert/strict';
import { handle, isAllowed } from '../server/handler.mjs';
import guards from '../public/js/guard.js';
import config from '../public/js/config.js';
import { isLan, start } from '../server/local.mjs';

const { createGuard, LIMITS } = guards;
const ask = (target, options) => handle(new Request('http://app/p?url=' + encodeURIComponent(target)), { guard: createGuard(), pausedUntil: '', ...options });
const upstream = (body, init) => async () => new Response(body, init);

test('only the addresses the app needs are allowed', () => {
  for (const ok of ['https://uaserials.com/', 'https://uaserials.com/films/page/2/', 'https://uaserials.com/1-a.html',
    'https://uaserials.com/index.php?do=search&subaction=search&story=x', 'https://tortuga.tw/embed/29', 'https://tortuga.tw/vod/1',
    'https://tortuga.tw/player/subtitle/1_ua.vtt']) assert.ok(isAllowed(ok), ok);
  for (const bad of ['http://uaserials.com/', 'https://uaserials.com.evil.test/', 'https://evil.test/?u=https://uaserials.com/',
    'https://user@uaserials.com/', 'https://uaserials.com:8443/', 'https://uaserials.com/index.php?do=register',
    'https://calypso.tortuga.tw/t/a/b/index.m3u8', 'https://tortuga.tw/other', 'http://10.0.0.1/', 'file:///etc/passwd', ''])
    assert.ok(!isAllowed(bad), bad);
});

test('passes a page through with the caller user agent', async () => {
  let seen;
  const response = await handle(new Request('http://app/p?url=https://uaserials.com/', { headers: { 'user-agent': 'TV' } }),
    { guard: createGuard(), pausedUntil: '', fetchImpl: async (url, init) => { seen = init.headers; return new Response('<html>'); } });
  assert.equal(await response.text(), '<html>');
  assert.equal(seen['user-agent'], 'TV');
  assert.match(response.headers.get('content-type'), /^text\/plain/);
});

test('refuses foreign targets and redirects to them', async () => {
  assert.equal((await ask('https://example.com/', { fetchImpl: upstream('x') })).status, 403);
  const away = upstream(null, { status: 302, headers: { location: 'https://example.com/' } });
  assert.equal((await ask('https://uaserials.com/', { fetchImpl: away })).status, 403);
});

test('local server serves the app, stays inside public/ and is LAN only', async (t) => {
  assert.ok(isLan('10.0.0.10') && isLan('::ffff:127.0.0.1'));
  assert.ok(!isLan('8.8.8.8'));
  const server = start(0, '127.0.0.1', true);
  await new Promise((resolve) => server.once('listening', resolve));
  t.after(() => server.close());
  const base = `http://127.0.0.1:${server.address().port}`;
  const front = await fetch(base + '/', { redirect: 'manual' });
  assert.equal(front.headers.get('location'), '/?demo=1');
  assert.match(await (await fetch(base + '/?demo=1')).text(), /UASerials/);
  assert.notEqual((await fetch(base + '/..%2fserver%2flocal.mjs')).status, 200);
  assert.equal((await fetch(base + '/p?url=https://example.com/')).status, 403);
});

function clock() {
  let time = 1_000_000;
  return { now: () => time, later: (run, ms) => { time += ms; run(); }, pass: (ms) => { time += ms; } };
}
const admit = (guard, low) => new Promise((resolve) => guard.admit('https://uaserials.com/', low, resolve));

test('a repeated page comes from the cache', async () => {
  const time = clock();
  let calls = 0;
  const options = { guard: createGuard(time), pausedUntil: '', fetchImpl: async () => new Response('page ' + ++calls) };
  const url = 'https://uaserials.com/1-a.html';
  assert.equal(await (await ask(url, options)).text(), 'page 1');
  assert.equal(await (await ask(url, options)).text(), 'page 1');
  time.pass(7 * 3600_000);
  assert.equal(await (await ask(url, options)).text(), 'page 2');
});

test('requests are spaced out and capped per hour, also across restarts', async () => {
  const time = clock();
  let saved = null;
  const store = { load: () => saved, save: (state) => { saved = JSON.parse(JSON.stringify(state)); } };
  const guard = createGuard({ ...time, store });
  const started = time.now();
  for (let i = 0; i < 10; i++) assert.equal(await admit(guard), 'ok');
  assert.ok(time.now() - started >= (10 - LIMITS.burst) * LIMITS.refillMs);
  for (let i = 10; i < LIMITS.hourly; i++) await admit(guard);
  assert.equal(await admit(guard), 'limit');
  assert.equal(await admit(createGuard({ ...time, store })), 'limit');
  time.pass(3600_000);
  assert.equal(await admit(guard), 'ok');
});

test('optional requests never use up the burst and are refused without waiting', async () => {
  const guard = createGuard(clock());
  const low = [];
  for (let i = 0; i < 5; i++) low.push(await admit(guard, true));
  assert.deepEqual(low, ['ok', 'ok', 'ok', 'limit', 'limit']);
  assert.equal(await admit(guard), 'ok');
});

test('a block page stops further requests to that host, whoever asks', async () => {
  let calls = 0;
  const options = { guard: createGuard(clock()), pausedUntil: '', fetchImpl: async () => { calls++; return new Response('<title>Доступ обмежено — UASerials</title>'); } };
  assert.equal((await ask('https://uaserials.com/', options)).status, 503);
  const other = new Request('http://app/p?url=https://uaserials.com/films/', { headers: { 'user-agent': 'another' } });
  assert.equal((await handle(other, options)).status, 503);
  assert.equal(calls, 1);
});

test('while the site is paused nothing is asked of it, the video host still works', async () => {
  const asked = [];
  const options = { pausedUntil: '2999-01-01T00:00:00Z', fetchImpl: async (url) => { asked.push(url); return new Response('ok'); } };
  const response = await ask('https://uaserials.com/', options);
  assert.equal(response.status, 503);
  assert.match(await response.text(), /^Paused until/);
  assert.equal((await ask('https://tortuga.tw/embed/1', options)).status, 200);
  assert.deepEqual(asked, ['https://tortuga.tw/embed/1']);
});

test('the pause lapses by itself', () => {
  assert.ok(config.sitePaused(Date.parse('2026-12-31T16:59:00Z')));
  assert.ok(!config.sitePaused(Date.parse('2026-12-31T17:00:00Z')));
  assert.ok(!config.sitePaused(0, ''));
});
