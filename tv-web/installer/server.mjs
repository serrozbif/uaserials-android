// One-time installer for the TV: DNS on 53, the installer page on 80 and 443, local network only.
// Start:  caffeinate -i node installer/server.mjs      Stop: Ctrl+C or kill
import { execFileSync } from 'node:child_process';
import dgram from 'node:dgram';
import { getServers } from 'node:dns';
import { appendFileSync, chmodSync, existsSync, mkdirSync, readFileSync } from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import { BlockList, isIPv4 } from 'node:net';
import { networkInterfaces } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { NAMES, startDns } from './dns.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const MAX_REPORT = 32768;

export function makeLog(path) {
  mkdirSync(dirname(path), { recursive: true });
  return (text) => {
    const now = new Date();
    const line = `${now.toLocaleDateString('sv')} ${now.toTimeString().slice(0, 8)} ${text}`;
    console.log(line);
    appendFileSync(path, line + '\n');
  };
}

/** Allows this computer and the subnet of its LAN address; nothing beyond that. */
export function lanOnly(address) {
  const allowed = new BlockList();
  allowed.addSubnet('127.0.0.0', 8);
  const own = Object.values(networkInterfaces()).flat().find((item) => item.address === address && item.family === 'IPv4');
  if (own) allowed.addSubnet(address, Number(own.cidr.split('/')[1]));
  return (client = '') => {
    const ip = client.replace(/^::ffff:/, '');
    return isIPv4(ip) && allowed.check(ip);
  };
}

/** The address this computer uses towards the resolver, which is its LAN address. Sends nothing. */
function lanAddress(resolver) {
  return new Promise((resolve, reject) => {
    const socket = dgram.createSocket('udp4');
    socket.on('error', reject);
    socket.connect(53, resolver, () => { const { address } = socket.address(); socket.close(); resolve(address); });
  });
}

/** Creates the self-signed certificate once; the key stays in the gitignored folder. */
export function certificate(folder) {
  const key = join(folder, 'vidaahub.key');
  const cert = join(folder, 'vidaahub.crt');
  if (!existsSync(key) || !existsSync(cert)) {
    mkdirSync(folder, { recursive: true, mode: 0o700 });
    execFileSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-sha256', '-nodes', '-days', '90',
      '-subj', '/CN=vidaahub.com', '-addext', 'subjectAltName=' + NAMES.map((name) => 'DNS:' + name).join(','),
      '-keyout', key, '-out', cert], { stdio: 'pipe' });
    chmodSync(key, 0o600);
  }
  return { key: readFileSync(key), cert: readFileSync(cert) };
}

export function pageHandler({ isAllowed, log }) {
  return async (req, res) => {
    const client = (req.socket.remoteAddress || '').replace(/^::ffff:/, '');
    if (!isAllowed(client)) { req.socket.destroy(); return; }
    const scheme = req.socket.encrypted ? 'https' : 'http';
    const path = req.url.split('?')[0];
    try {
      if (req.method === 'POST' && path === '/log') {
        let body = '';
        for await (const chunk of req) {
          body += chunk;
          if (body.length > MAX_REPORT) { res.writeHead(413, { connection: 'close' }).end(); return; }
        }
        let report;
        try { report = JSON.parse(body); } catch { res.writeHead(400).end(); return; }
        // Serialised again, so a report always stays on one log line.
        log(`tv ${client} ${scheme} ${JSON.stringify(report)}`);
        res.writeHead(204).end();
        return;
      }
      log(`web ${client} ${scheme}://${JSON.stringify(req.headers.host || '').slice(1, -1)} ${req.method} ${JSON.stringify(req.url).slice(1, -1)} ${JSON.stringify(req.headers['user-agent'] || '')}`);
      if (req.method !== 'GET' || (path !== '/' && path !== '/index.html')) { res.writeHead(404).end(); return; }
      res.writeHead(200, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' });
      res.end(readFileSync(join(here, 'page.html')));
    } catch (error) {
      log(`web error ${error.message}`);
      if (!res.headersSent) res.writeHead(500);
      res.end();
    }
  };
}

const listen = (server, port) => new Promise((resolve, reject) => { server.once('error', reject); server.listen(port, '0.0.0.0', resolve); });

async function main() {
  const resolver = process.env.RESOLVER || getServers().find((ip) => isIPv4(ip) && !ip.startsWith('127.'));
  if (!resolver) throw new Error('No IPv4 resolver found; set RESOLVER=<router address>');
  const address = process.env.ADDRESS || await lanAddress(resolver);
  if (address === resolver) throw new Error('This computer is its own resolver; set RESOLVER=<router address>');
  const logFile = join(here, 'logs', 'installer.log');
  const log = makeLog(logFile);
  const isAllowed = lanOnly(address);
  const handler = pageHandler({ isAllowed, log });

  await startDns({ address, upstream: { host: resolver, port: 53 }, isAllowed, log });
  await listen(http.createServer(handler), 80);
  const secure = https.createServer(certificate(join(here, 'certs')), handler);
  // Shows whether the TV refuses the certificate or the TLS version.
  secure.on('tlsClientError', (error, socket) => log(`tls ${socket.remoteAddress || ''} ${error.code || error.message}`));
  await listen(secure, 443);
  log(`ready: DNS ${address}:53 (others go to ${resolver}), http://vidaahub.com/ and https://vidaahub.com/, log ${logFile}`);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  main().catch((error) => { console.error(`Installer did not start: ${error.message}`); process.exit(1); });
}
