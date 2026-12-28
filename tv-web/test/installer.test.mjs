import test from 'node:test';
import assert from 'node:assert/strict';
import dgram from 'node:dgram';
import { Resolver } from 'node:dns/promises';
import http from 'node:http';
import { ownAnswer, question, startDns } from '../installer/dns.mjs';
import { lanOnly, pageHandler } from '../installer/server.mjs';

const OURS = '10.0.0.10';
const quiet = () => {};

function query(name, type) {
  const labels = name.split('.').map((label) => Buffer.concat([Buffer.from([label.length]), Buffer.from(label)]));
  return Buffer.concat([Buffer.from([0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0]), ...labels, Buffer.from([0, 0, type, 0, 1])]);
}

test('dns: question is read, malformed packets are not', () => {
  assert.equal(question(query('VidaaHub.com', 1)).name, 'vidaahub.com');
  assert.equal(question(Buffer.alloc(5)), null);
  assert.equal(question(query('vidaahub.com', 1).subarray(0, 20)), null);
  const packet = query('vidaahub.com', 28);
  const reply = ownAnswer(packet, question(packet), OURS);
  assert.equal(reply.readUInt16BE(6), 0, 'no address for AAAA');
  assert.equal(reply[3] & 15, 0, 'but the name exists');
});

test('dns: own names are answered, other queries reach the resolver byte for byte', async (t) => {
  const seen = [];
  const upstream = dgram.createSocket('udp4');
  upstream.on('message', (packet, from) => {
    seen.push(packet);
    upstream.send(ownAnswer(packet, question(packet), '10.9.9.9'), from.port, from.address);
  });
  await new Promise((resolve) => upstream.bind(0, '127.0.0.1', resolve));
  const options = { host: '127.0.0.1', port: 0, address: OURS, upstream: { host: '127.0.0.1', port: upstream.address().port }, log: quiet };
  const dns = await startDns({ ...options, isAllowed: () => true });
  const closed = await startDns({ ...options, isAllowed: () => false });
  t.after(() => { upstream.close(); dns.close(); closed.close(); });

  const resolver = new Resolver();
  resolver.setServers([`127.0.0.1:${dns.port}`]);
  assert.deepEqual(await resolver.resolve4('vidaahub.com'), [OURS]);
  assert.deepEqual(await resolver.resolve4('www.vidaahub.com'), [OURS]);
  assert.equal(seen.length, 0);
  assert.deepEqual(await resolver.resolve4('notvidaahub.com'), ['10.9.9.9']);
  assert.equal(seen.length, 1);

  const packet = query('example.org', 16);
  const client = dgram.createSocket('udp4');
  client.send(packet, dns.port, '127.0.0.1');
  await new Promise((resolve) => client.once('message', resolve));
  client.close();
  assert.deepEqual(seen[1], packet);

  const stranger = new Resolver({ timeout: 200, tries: 1 });
  stranger.setServers([`127.0.0.1:${closed.port}`]);
  await assert.rejects(stranger.resolve4('vidaahub.com'));
});

test('only this computer and its subnet are allowed', () => {
  const isAllowed = lanOnly('127.0.0.1');
  assert.ok(isAllowed('127.0.0.1') && isAllowed('::ffff:127.0.0.1'));
  assert.ok(!isAllowed('8.8.8.8') && !isAllowed('10.0.0.7') && !isAllowed('::1') && !isAllowed(undefined));
});

test('page server: page, reports and limits', async (t) => {
  const lines = [];
  const server = http.createServer(pageHandler({ isAllowed: () => true, log: (line) => lines.push(line) }));
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const base = `http://127.0.0.1:${server.address().port}`;
  const page = await (await fetch(base)).text();
  assert.match(page, /Встановити UASerials[\s\S]*Видалити UASerials/);
  assert.equal((await fetch(base + '/../server.mjs')).status, 404);
  assert.equal((await fetch(base + '/log', { method: 'POST', body: '{"event":"a\\nb"}' })).status, 204);
  assert.ok(lines.at(-1).endsWith('{"event":"a\\nb"}'));
  assert.equal((await fetch(base + '/log', { method: 'POST', body: 'text' })).status, 400);
  assert.equal((await fetch(base + '/log', { method: 'POST', body: 'x'.repeat(40000) })).status, 413);
});
