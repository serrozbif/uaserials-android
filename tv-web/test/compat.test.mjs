// The TV runs Chrome 47. Syntax is checked with a real ES5 parser; newer library calls and CSS by name.
import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
const scripts = readdirSync(root + 'public/js').map((name) => `public/js/${name}`);

const pages = ['dev/probe.html', 'installer/page.html'];

test('shipped scripts, the probe and the installer page are ES5', () => {
  execFileSync(process.execPath, ['--expose-internals', 'test/check-es5.cjs', ...scripts, ...pages], { cwd: root, stdio: 'pipe' });
});

test('no library calls newer than Chrome 47', () => {
  const newer = /\b(?:fetch\(|Promise\b|Object\.(?:assign|values|entries|fromEntries)\b|Array\.(?:from|of)\b|URLSearchParams\b|new URL\b|Symbol\b|Map\(|Set\(|IntersectionObserver\b|requestIdleCallback\b)|\.(?:includes|padStart|padEnd|flat|flatMap|finally|append|prepend|replaceWith|toggleAttribute|scrollIntoViewIfNeeded)\(|\.key === |\.code === /;
  for (const name of [...scripts, ...pages]) {
    readFileSync(root + name, 'utf8').split('\n').forEach((line, index) => {
      // app.fetch is the app's own function, not the browser's.
      assert.doesNotMatch(line.replace(/app\.fetch\(/g, ''), newer, `${name}:${index + 1}`);
    });
  }
});

test('no CSS newer than Chrome 47', () => {
  const page = readFileSync(root + 'installer/page.html', 'utf8').match(/<style>([\s\S]*?)<\/style>/)[1];
  const css = (readFileSync(root + 'public/app.css', 'utf8') + page).replace(/\/\*[\s\S]*?\*\//g, '');
  assert.doesNotMatch(css, /display:\s*(?:inline-)?grid|[\s;{](?:row-|column-)?gap\s*:|var\(|--[a-z]|aspect-ratio|:focus-visible|:is\(|:where\(|:has\(|\binset\s*:|\b(?:min|max|clamp)\(|place-(?:items|content)|position:\s*sticky|backdrop-filter/);
});

test('every address in the app is relative', () => {
  for (const name of ['public/index.html', 'public/app.css', ...scripts]) {
    assert.doesNotMatch(readFileSync(root + name, 'utf8'), /(?:src|href)=["']\/|url\(["']?\/|open\('(?:GET|POST)', '\/|location\.href = '\//, name);
  }
});
