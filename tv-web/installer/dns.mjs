// A small DNS server: answers the installer's own names, passes every other query to the usual resolver as is.
import dgram from 'node:dgram';
import net from 'node:net';

export const NAMES = ['vidaahub.com', 'www.vidaahub.com'];
const TYPE_A = 1, TYPE_ANY = 255, CLASS_IN = 1;
const TTL = 30;
const TIMEOUT = 5000;
const MAX_PENDING = 256;

/** Reads the single question of a query, or returns null when the packet is something else. */
export function question(packet) {
  if (packet.length < 17 || packet[2] & 0x80 || packet.readUInt16BE(4) !== 1) return null;
  const labels = [];
  let at = 12;
  for (;;) {
    const size = packet[at];
    if (size === undefined || size > 63) return null;
    at += 1;
    if (size === 0) break;
    if (at + size > packet.length) return null;
    labels.push(packet.toString('latin1', at, at + size));
    at += size;
  }
  if (at + 4 > packet.length) return null;
  return { name: labels.join('.').toLowerCase(), type: packet.readUInt16BE(at), klass: packet.readUInt16BE(at + 2), end: at + 4 };
}

/** The answer for one of our names: the address for A, "no such record" for the other types (AAAA, HTTPS). */
export function ownAnswer(packet, asked, address) {
  const hasAddress = asked.klass === CLASS_IN && (asked.type === TYPE_A || asked.type === TYPE_ANY);
  const head = Buffer.from(packet.subarray(0, asked.end));
  head[2] = 0x84 | (packet[2] & 0x79); // response, authoritative; opcode and RD as asked
  head[3] = 0x80; // recursion available, no error
  head.writeUInt16BE(hasAddress ? 1 : 0, 6);
  head.writeUInt32BE(0, 8);
  if (!hasAddress) return head;
  const record = Buffer.alloc(16);
  record.writeUInt16BE(0xc00c, 0); // the name from the question
  record.writeUInt16BE(TYPE_A, 2);
  record.writeUInt16BE(CLASS_IN, 4);
  record.writeUInt32BE(TTL, 6);
  record.writeUInt16BE(4, 10);
  address.split('.').forEach((part, index) => { record[12 + index] = Number(part); });
  return Buffer.concat([head, record]);
}

function failure(packet) {
  const reply = Buffer.from(packet);
  reply[2] |= 0x80;
  reply[3] = 0x82; // SERVFAIL
  return reply;
}

function forwardUdp(packet, upstream) {
  return new Promise((resolve, reject) => {
    const socket = dgram.createSocket('udp4');
    const finish = (settle, value) => { clearTimeout(timer); socket.close(); settle(value); };
    const timer = setTimeout(() => finish(reject, new Error('resolver timeout')), TIMEOUT);
    socket.on('error', (error) => finish(reject, error));
    socket.on('message', (reply, from) => {
      if (from.address === upstream.host && from.port === upstream.port && reply.length > 11 && reply.readUInt16BE(0) === packet.readUInt16BE(0)) finish(resolve, reply);
    });
    socket.send(packet, upstream.port, upstream.host);
  });
}

/** Calls onMessage for every length-prefixed DNS message of a TCP stream. */
function readFrames(socket, onMessage) {
  let buffer = Buffer.alloc(0);
  socket.on('data', (chunk) => {
    buffer = Buffer.concat([buffer, chunk]);
    while (buffer.length >= 2 && buffer.length >= 2 + buffer.readUInt16BE(0)) {
      const end = 2 + buffer.readUInt16BE(0);
      onMessage(buffer.subarray(2, end));
      buffer = buffer.subarray(end);
    }
  });
}

function frame(packet) {
  const size = Buffer.alloc(2);
  size.writeUInt16BE(packet.length);
  return Buffer.concat([size, packet]);
}

function forwardTcp(packet, upstream) {
  return new Promise((resolve, reject) => {
    const socket = net.connect(upstream.port, upstream.host, () => socket.write(frame(packet)));
    socket.setTimeout(TIMEOUT, () => socket.destroy(new Error('resolver timeout')));
    socket.on('error', reject);
    socket.on('close', () => reject(new Error('resolver closed the connection')));
    readFrames(socket, (reply) => { resolve(reply); socket.destroy(); });
  });
}

/** Starts UDP and TCP listeners. Clients refused by isAllowed get no answer at all. */
export async function startDns({ host = '0.0.0.0', port = 53, address, upstream, isAllowed, log }) {
  const known = new Set();
  let pending = 0;

  async function answer(packet, client, forward) {
    if (packet.length < 12) return null;
    if (!known.has(client)) { known.add(client); log(`dns ${client} started using this DNS server`); }
    const asked = question(packet);
    if (asked && NAMES.includes(asked.name)) {
      log(`dns ${client} ${asked.name} type ${asked.type} -> ${asked.type === TYPE_A ? address : 'handled here'}`);
      return ownAnswer(packet, asked, address);
    }
    if (pending >= MAX_PENDING) return failure(packet);
    pending += 1;
    try {
      return await forward(packet, upstream);
    } catch (error) {
      log(`dns forwarding failed: ${error.message}`);
      return failure(packet);
    } finally {
      pending -= 1;
    }
  }

  const udp = dgram.createSocket('udp4');
  udp.on('message', async (packet, from) => {
    if (!isAllowed(from.address)) return;
    const reply = await answer(packet, from.address, forwardUdp);
    if (reply) udp.send(reply, from.port, from.address, () => {});
  });
  await new Promise((resolve, reject) => { udp.once('error', reject); udp.bind(port, host, resolve); });
  udp.on('error', (error) => log(`dns udp error ${error.message}`));

  const tcp = net.createServer((socket) => {
    socket.on('error', () => {});
    const client = socket.remoteAddress;
    if (!isAllowed(client)) { socket.destroy(); return; }
    socket.setTimeout(2 * TIMEOUT, () => socket.destroy());
    readFrames(socket, async (packet) => {
      const reply = await answer(packet, client, forwardTcp);
      if (reply && socket.writable) socket.write(frame(reply));
    });
  });
  // The same port number as UDP, also when the system picked it.
  await new Promise((resolve, reject) => { tcp.once('error', reject); tcp.listen(udp.address().port, host, resolve); });

  return { port: udp.address().port, close: () => { udp.close(); tcp.close(); } };
}
