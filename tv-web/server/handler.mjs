// Development proxy for desktop browsers, which check CORS. The TV does not need it: it loads pages itself.
// Only catalogue pages, player pages and subtitles pass through; video goes from the CDN to the browser.
import config from '../public/js/config.js';
import guards from '../public/js/guard.js';

const sharedGuard = guards.createGuard();

const ALLOWED = [
  /^https:\/\/uaserials\.com\/(?:[^?#]*)$/,
  /^https:\/\/uaserials\.com\/index\.php\?do=search&[^#]*$/,
  /^https:\/\/tortuga\.tw\/(?:embed|vod)\/\d+$/,
  /^https:\/\/tortuga\.tw\/player\/subtitle\/[\w-]+\.vtt$/,
];
const MAX_BYTES = 4_000_000;

export function isAllowed(target) {
  let url;
  try { url = new URL(target); } catch { return false; }
  if (url.username || url.password || url.port) return false;
  return ALLOWED.some((pattern) => pattern.test(url.href));
}

const reply = (status, text) => new Response(text, { status, headers: { 'content-type': 'text/plain; charset=utf-8' } });

const page = (status, body) => new Response(body, {
  status,
  headers: { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' },
});

export async function handle(request, { fetchImpl = fetch, log = () => {}, guard = sharedGuard, pausedUntil = config.SITE_PAUSED_UNTIL } = {}) {
  const url = new URL(request.url);
  if (url.pathname === '/log' && request.method === 'POST') {
    log((await request.text()).slice(0, 500));
    return reply(200, '');
  }
  if (url.pathname !== '/p' || request.method !== 'GET') return reply(404, 'Not found');

  let target = url.searchParams.get('url') || '';
  const wanted = target;
  const low = url.searchParams.get('low') === '1';
  // Redirects are followed by hand so that every hop is checked against the allow list.
  for (let hop = 0; hop < 4; hop++) {
    if (!isAllowed(target)) return reply(403, 'Address is not allowed');
    if (config.isSiteHost(target) && config.sitePaused(Date.now(), pausedUntil)) return reply(503, 'Paused until ' + pausedUntil);
    const known = guard.cached(target);
    if (known) return page(200, known);
    const verdict = await new Promise((resolve) => guard.admit(target, low, resolve));
    if (verdict === 'blocked') return reply(503, 'Blocked by the source');
    if (verdict === 'limit') return reply(429, 'Too many requests');
    log('upstream ' + target);
    let response;
    try {
      response = await fetchImpl(target, {
        redirect: 'manual',
        headers: { 'user-agent': request.headers.get('user-agent') || 'uaserials-tv', 'accept-language': 'uk' },
        signal: AbortSignal.timeout(15000),
      });
    } catch {
      return reply(502, 'Source is unreachable');
    }
    const location = response.headers.get('location');
    if (response.status >= 300 && response.status < 400 && location) {
      target = new URL(location, target).href;
      continue;
    }
    if (Number(response.headers.get('content-length') || 0) > MAX_BYTES) return reply(502, 'Response is too large');
    const body = await response.arrayBuffer();
    if (body.byteLength > MAX_BYTES) return reply(502, 'Response is too large');
    const refused = response.status === 403 || response.status === 429
      || new TextDecoder().decode(body.slice(0, 2000)).includes(guards.BLOCK_PAGE);
    if (refused) {
      guard.block(target);
      log('blocked by the source ' + target);
      return reply(503, 'Blocked by the source');
    }
    if (response.status === 200) {
      guard.store(target, body);
      if (wanted !== target) guard.store(wanted, body);
    }
    return page(response.status, body);
  }
  return reply(502, 'Too many redirects');
}
