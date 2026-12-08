// Tests the HTTP/2 client in Node: against a local HTTP/2 server (cleartext, prior knowledge)
// and, with --apple, against APNs' sandbox (no token: Apple answers 403 MissingProviderToken).
//
//   node test/h2.test.mjs [--apple]

import assert from 'node:assert/strict';
import http2 from 'node:http2';
import net from 'node:net';
import tls from 'node:tls';
import { Duplex } from 'node:stream';
import { request } from '../src/h2.js';

// A Node socket with web streams, as cloudflare:sockets gives one.
function webSocket(nodeSocket) {
  const { readable, writable } = Duplex.toWeb(nodeSocket);
  return { readable, writable, close: () => nodeSocket.destroy() };
}

const server = http2.createServer();
server.on('stream', (stream, headers) => {
  let body = '';
  stream.setEncoding('utf8');
  stream.on('data', (d) => { body += d; });
  stream.on('end', () => {
    const status = Number(headers['x-want-status'] || 200);
    stream.respond({
      ':status': status,
      'content-type': 'application/json',
      'apns-id': 'A1B2C3D4-0000-1111-2222-333344445555',
      'x-echo-path': headers[':path'],
      'x-echo-auth': headers.authorization || '',
      'x-echo-length': String(body.length),
    });
    stream.end(status === 200 ? '' : JSON.stringify({ reason: 'BadDeviceToken' }));
  });
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const port = server.address().port;

const longAuth = `bearer ${'x'.repeat(300)}`;
for (const want of [200, 400, 410, 429]) {
  for (let round = 0; round < 2; round++) {
    const res = await request(webSocket(net.connect(port, '127.0.0.1')), {
      authority: 'localhost', path: `/3/device/abc${want}`,
      headers: [['authorization', longAuth], ['x-want-status', want], ['content-type', 'application/json']],
      body: JSON.stringify({ aps: { alert: 'hi' }, p: 'x'.repeat(2000) }),
    });
    assert.equal(res.status, want);
    const h = Object.fromEntries(res.headers);
    assert.equal(h['x-echo-path'], `/3/device/abc${want}`);
    assert.equal(h['x-echo-auth'], longAuth);
    assert.equal(h['apns-id'], 'A1B2C3D4-0000-1111-2222-333344445555');
    assert.ok(Number(h['x-echo-length']) > 2000);
    if (want !== 200) assert.equal(JSON.parse(new TextDecoder().decode(res.body)).reason, 'BadDeviceToken');
  }
}
console.log('local HTTP/2 server: ok');

// A server that never answers: the timeout.
const silent = net.createServer(() => {});
await new Promise((r) => silent.listen(0, '127.0.0.1', r));
await assert.rejects(request(webSocket(net.connect(silent.address().port, '127.0.0.1')), { authority: 'x', path: '/', timeoutMs: 300 }), /timeout/);
silent.close();
console.log('timeout: ok');
server.close();

if (process.argv.includes('--apple')) {
  const host = 'api.sandbox.push.apple.com';
  // No ALPN, as on Workers.
  const socket = tls.connect({ host, port: 443, servername: host });
  await new Promise((r) => socket.once('secureConnect', r));
  const res = await request(webSocket(socket), {
    authority: host, path: `/3/device/${'0'.repeat(64)}`,
    headers: [['apns-topic', 'nl.wiebenieuwenhuis.frigate'], ['apns-push-type', 'alert']],
    body: '{"aps":{"alert":"test"}}',
  });
  const reason = JSON.parse(new TextDecoder().decode(res.body)).reason;
  console.log('APNs sandbox:', res.status, reason);
  assert.equal(res.status, 403);
}
