// Against the real site, through the proxy. Opt in with LIVE=1; it makes about ten requests,
// one at a time, because the site bans addresses that ask for many pages at once.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { handle } from '../server/handler.mjs';
import config from '../public/js/config.js';

const core = createRequire(import.meta.url)('../public/js/core.js');
const AGENT = 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/130.0 Safari/537.36';

async function page(url) {
  await new Promise((resolve) => setTimeout(resolve, 1500));
  const request = new Request('http://app/p?url=' + encodeURIComponent(url), { headers: { 'user-agent': AGENT } });
  const response = await handle(request);
  assert.equal(response.status, 200, url);
  const text = await response.text();
  assert.ok(!text.includes('<title>Доступ обмежено'), 'the site blocked this address');
  return text;
}

test('live site', { skip: !process.env.LIVE || config.sitePaused(), timeout: 90000 }, async (t) => {
  let shelves;
  await t.test('home, listing, collections, search', async () => {
    shelves = core.parseHome(await page(core.SITE));
    assert.ok(shelves.length >= 4);
    assert.ok(core.parsePage(await page(core.SITE + 'films/')).next);
    assert.ok(core.parseCollections(await page(core.SITE + 'collections/')).length > 5);
    assert.ok(core.parsePage(await page(core.searchUrl('друзі'))).movies.length > 0);
  });
  for (const section of ['series', 'films']) {
    await t.test(`a ${section} title resolves to a stream that answers`, async () => {
      const shelf = shelves.find((s) => s.url.endsWith(`/${section}/`));
      const html = await page(shelf.movies[0].url);
      assert.ok(core.parseInfo(html).plot);
      const video = core.parseEmbed(await page(core.parsePlayers(html)[0].url));
      const source = (video.episodes ? video.episodes[0].sources : video.sources)[0];
      const playlist = await (await fetch(source.url)).text();
      assert.match(playlist, /^#EXTM3U/);
    });
  }
});
