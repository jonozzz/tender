// Runs the relay's HTTP contract against a running relay: the Worker (`npx wrangler dev`) or
// the Node one (../server.mjs). Uses a made-up APNs device token, so Apple answers
// BadDeviceToken (with a valid key) and the relay drops the subscription with 410.
//
//   node test/contract.test.mjs http://localhost:8787

import assert from 'node:assert/strict';
import crypto from 'node:crypto';

const base = (process.argv[2] || 'http://localhost:8787').replace(/\/$/, '');
const call = async (method, path, { json, headers = {}, body } = {}) => {
  const res = await fetch(base + path, {
    method,
    headers: { ...(json ? { 'content-type': 'application/json' } : {}), ...headers },
    body: json ? JSON.stringify(json) : body,
  });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
};

// A Frigate-like VAPID key pair.
const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' });
const jwk = publicKey.export({ format: 'jwk' });
const vapid = Buffer.concat([Buffer.from([4]), Buffer.from(jwk.x, 'base64url'), Buffer.from(jwk.y, 'base64url')]).toString('base64url');
const vapidJWT = (key = privateKey, exp = Math.floor(Date.now() / 1000) + 3600) => {
  const input = `${Buffer.from('{"typ":"JWT","alg":"ES256"}').toString('base64url')}.${Buffer.from(JSON.stringify({ aud: base, exp, sub: 'mailto:test@example.com' })).toString('base64url')}`;
  return `${input}.${crypto.sign('sha256', Buffer.from(input), { key, dsaEncoding: 'ieee-p1363' }).toString('base64url')}`;
};
const pushHeaders = (token = vapidJWT(), form = 'draft') => ({
  'content-encoding': 'aes128gcm', ttl: '0', urgency: 'high',
  ...(form === 'draft' ? { authorization: `WebPush ${token}`, 'crypto-key': `p256ecdsa=${vapid}` } : { authorization: `vapid t=${token},k=${vapid}` }),
});
const message = crypto.randomBytes(180);
// Too large: the Worker answers 413; the Node relay closes the connection (its proxy answers).
const tooLarge = async (method, path, opts) => {
  try { assert.equal((await call(method, path, opts)).status, 413); } catch (e) { if (!(e instanceof TypeError)) throw e; }
};

const health = await call('GET', '/health');
assert.equal(health.status, 200);
assert.equal(health.data.ok, true);
console.log('health', health.data);

// Bad requests.
assert.equal((await call('POST', '/v1/subscriptions', { json: { platform: 'x' } })).status, 400);
assert.equal((await call('POST', '/v1/subscriptions', { json: { platform: 'apns', environment: 'sandbox', token: 'zz', vapid } })).status, 400);
assert.equal((await call('POST', '/v1/subscriptions', { json: { platform: 'apns', environment: 'sandbox', token: 'ab'.repeat(32), vapid: 'A'.repeat(87) } })).status, 400);
assert.equal((await call('POST', '/v1/subscriptions', { body: 'not json' })).status, 400);
await tooLarge('POST', '/v1/subscriptions', { body: 'x'.repeat(5000) });
assert.equal((await call('GET', '/nope')).status, 404);

// Subscribe, change, unsubscribe.
const created = await call('POST', '/v1/subscriptions', { json: { platform: 'apns', environment: 'sandbox', token: 'ab'.repeat(32), vapid: vapid + '=' } });
assert.equal(created.status, 201);
const { id, secret, endpoint } = created.data;
assert.ok(endpoint.endsWith(`/v1/push/${id}`));
assert.equal((await call('PUT', `/v1/subscriptions/${id}`, { json: { token: 'cd'.repeat(32) } })).status, 401);
assert.equal((await call('PUT', `/v1/subscriptions/${id}`, { json: { token: 'cd'.repeat(32) }, headers: { authorization: 'Bearer wrong' } })).status, 401);
assert.equal((await call('PUT', `/v1/subscriptions/${id}`, { json: { token: 'cd'.repeat(32), environment: 'nope' }, headers: { authorization: `Bearer ${secret}` } })).status, 400);
assert.equal((await call('PUT', `/v1/subscriptions/${id}`, { json: { token: 'cd'.repeat(32), environment: 'sandbox' }, headers: { authorization: `Bearer ${secret}` } })).status, 204);
assert.equal((await call('PUT', '/v1/subscriptions/unknown', { json: { token: 'cd'.repeat(32) }, headers: { authorization: `Bearer ${secret}` } })).status, 404);

// Pushes that are refused before anything is sent.
const other = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' }).privateKey;
assert.equal((await call('POST', `/v1/push/${id}`, { body: message, headers: { 'content-encoding': 'aes128gcm' } })).status, 401);
assert.equal((await call('POST', `/v1/push/${id}`, { body: message, headers: pushHeaders(vapidJWT(other)) })).status, 401);
assert.equal((await call('POST', `/v1/push/${id}`, { body: message, headers: pushHeaders(vapidJWT(privateKey, 1000)) })).status, 401);
assert.equal((await call('POST', `/v1/push/${id}`, { body: message, headers: { ...pushHeaders(), 'content-encoding': 'aesgcm' } })).status, 415);
assert.equal((await call('POST', `/v1/push/${id}`, { body: message.subarray(0, 50), headers: pushHeaders() })).status, 400);
await tooLarge('POST', `/v1/push/${id}`, { body: crypto.randomBytes(3000), headers: pushHeaders() });

// A real push to Apple with a made-up device token.
const pushed = await call('POST', `/v1/push/${id}`, { body: message, headers: pushHeaders(undefined, 'rfc') });
console.log('push to APNs sandbox:', pushed.status, pushed.data);
if (pushed.status === 410) {
  // BadDeviceToken: Apple accepted the key and the request, the device does not exist.
  assert.equal((await call('POST', `/v1/push/${id}`, { body: message, headers: pushHeaders() })).status, 410);
  console.log('subscription dropped after BadDeviceToken: ok');
} else {
  assert.equal(pushed.status, 502);
  const del = await call('DELETE', `/v1/subscriptions/${id}`, { headers: { authorization: `Bearer ${secret}` } });
  assert.equal(del.status, 204);
  assert.equal((await call('POST', `/v1/push/${id}`, { body: message, headers: pushHeaders() })).status, 410);
}
assert.equal((await call('POST', '/v1/push/unknown', { body: message, headers: pushHeaders() })).status, 410);

// FCM subscription: created and removed (sending needs the service account).
const fcm = await call('POST', '/v1/subscriptions', { json: { platform: 'fcm', token: 'f'.repeat(40) + ':APA91b', vapid } });
assert.equal(fcm.status, 201);
assert.equal((await call('DELETE', `/v1/subscriptions/${fcm.data.id}`, { headers: { authorization: `Bearer ${fcm.data.secret}` } })).status, 204);

console.log('contract: ok');
