// Development server, LAN clients only: serves public/ (then dev/) and the proxy for desktop browsers.
// DEMO=1 sends the bare address to the demo mode.
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { handle } from './handler.mjs';

const base = join(fileURLToPath(new URL('.', import.meta.url)), '..');
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.png': 'image/png' };

export function isLan(address = '') {
  const ip = address.replace(/^::ffff:/, '');
  return ip === '::1' || /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip);
}

const stamp = () => new Date().toTimeString().slice(0, 8);

async function file(pathname) {
  for (const folder of ['public', 'dev']) {
    const root = join(base, folder);
    const path = normalize(join(root, pathname === '/' ? 'index.html' : pathname));
    if (!path.startsWith(root + sep)) return { status: 403 };
    try {
      return { status: 200, path, data: await readFile(path) };
    } catch (error) {
      if (error.code !== 'ENOENT') throw error;
    }
  }
  return { status: 404 };
}

export function start(port = Number(process.env.PORT || 8095), host = '0.0.0.0', demo = process.env.DEMO === '1') {
  const server = createServer(async (req, res) => {
    const client = req.socket.remoteAddress;
    const log = (text) => console.log(`${stamp()} ${client} ${text}`);
    if (!isLan(client)) { res.writeHead(403).end(); return; }
    const url = new URL(req.url, 'http://local');
    try {
      if (url.pathname === '/p' || url.pathname === '/log') {
        if (url.pathname === '/p') log('page ' + url.searchParams.get('url'));
        let body = '';
        for await (const chunk of req) { body += chunk; if (body.length > 2000) break; }
        const request = new Request(url, {
          method: req.method,
          headers: { 'user-agent': req.headers['user-agent'] || '' },
          body: req.method === 'POST' ? body : undefined,
        });
        const response = await handle(request, { log });
        res.writeHead(response.status, Object.fromEntries(response.headers));
        res.end(Buffer.from(await response.arrayBuffer()));
        return;
      }
      if (demo && url.pathname === '/' && !url.search) {
        log('GET / -> demo ' + (req.headers['user-agent'] || ''));
        res.writeHead(302, { location: '/?demo=1' }).end();
        return;
      }
      const found = await file(url.pathname);
      if (found.status !== 200) { res.writeHead(found.status).end(); return; }
      log('GET ' + req.url + ' ' + (req.headers['user-agent'] || ''));
      res.writeHead(200, { 'content-type': TYPES[extname(found.path)] || 'application/octet-stream', 'cache-control': 'no-cache' });
      res.end(found.data);
    } catch {
      res.writeHead(500).end();
    }
  });
  return server.listen(port, host, () => console.log(`UASerials TV: http://localhost:${port}/`));
}

if (process.argv[1] === fileURLToPath(import.meta.url)) start();
