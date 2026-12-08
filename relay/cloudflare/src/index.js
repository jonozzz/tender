// Tender push relay as a Cloudflare Worker: the same HTTP contract as ../server.mjs.
//
// Frigate sends its notifications as Web Push (RFC 8030), encrypted for the app's own key
// (RFC 8291, aes128gcm). The relay passes each encrypted message on to Apple (APNs) or
// Google (FCM) without being able to read it; the app decrypts it on the phone.
//
//   POST   /v1/subscriptions        {platform, environment, token, vapid}  -> {id, secret, endpoint}
//   PUT    /v1/subscriptions/:id    {token, environment}   (Authorization: Bearer <secret>)
//   DELETE /v1/subscriptions/:id                            (Authorization: Bearer <secret>)
//   POST   /v1/push/:id             Web Push from Frigate  -> 201, or 410 when the subscription is gone
//   GET    /health
//
// Settings: see wrangler.toml (vars) and README.md (secrets).

import * as apns from './apns.js';
import * as fcm from './fcm.js';
import { b64, equal, randomId, sha256, vapidKey, verifyVapid } from './crypto.js';
import { countSubscriptions, getSubscription, putSubscription, removeSubscription } from './store.js';

// Web Push messages are at most 4096 bytes; APNs payloads too, and base64 adds a third.
// Frigate's notifications are a few hundred bytes.
const MAX_PUSH_BYTES = 2800;

const log = (...args) => console.log(...args);

class HTTPError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}

const reply = (status, json) => (json === undefined
  ? new Response(null, { status })
  : Response.json(json, { status }));

async function readBody(request, limit) {
  if (Number(request.headers.get('content-length')) > limit) throw new HTTPError(413, 'too large');
  const body = new Uint8Array(await request.arrayBuffer());
  if (body.length > limit) throw new HTTPError(413, 'too large');
  return body;
}

async function readJSON(request) {
  const body = await readBody(request, 4096);
  try { return JSON.parse(new TextDecoder().decode(body)); } catch { throw new HTTPError(400, 'bad json'); }
}

const isToken = (platform, t) => typeof t === 'string' &&
  (platform === 'fcm' ? /^[A-Za-z0-9_:-]{32,4096}$/ : /^[0-9a-fA-F]{32,200}$/).test(t);
const isEnvironment = (e) => e === 'sandbox' || e === 'production';
const isVapidKey = (k) => typeof k === 'string' && /^[A-Za-z0-9_-]{86,88}$/.test(k);

async function authorized(request, sub) {
  const m = /^Bearer (.+)$/.exec(request.headers.get('authorization') || '');
  return Boolean(m) && equal(await sha256(m[1]), sub.secret);
}

async function createSubscription(request, env) {
  const body = await readJSON(request);
  const { platform, environment, token } = body;
  const vapid = typeof body.vapid === 'string' ? body.vapid.replace(/=+$/, '') : body.vapid;
  if (platform !== 'apns' && platform !== 'fcm') return reply(400, { error: 'platform must be apns or fcm' });
  if (platform === 'apns' && !isEnvironment(environment)) return reply(400, { error: 'environment must be sandbox or production' });
  if (!isToken(platform, token)) return reply(400, { error: 'token must be the device token' });
  if (!isVapidKey(vapid) || !(await vapidKey(vapid))) return reply(400, { error: 'vapid must be the Frigate server\'s VAPID public key' });
  const id = randomId(), secret = randomId();
  await putSubscription(env, id, {
    platform, environment: platform === 'apns' ? environment : undefined, token, vapid,
    secret: await sha256(secret), created: new Date().toISOString(),
  });
  log('subscribed', id, platform === 'apns' ? environment : platform);
  const base = env.PUBLIC_URL?.replace(/\/$/, '') || new URL(request.url).origin;
  return reply(201, { id, secret, endpoint: `${base}/v1/push/${id}` });
}

async function updateSubscription(request, env, id) {
  const sub = await getSubscription(env, id);
  if (!sub) return reply(404, { error: 'unknown subscription' });
  if (!(await authorized(request, sub))) return reply(401, { error: 'unauthorized' });
  if (request.method === 'DELETE') {
    await removeSubscription(env, id);
    log('unsubscribed', id);
    return reply(204);
  }
  const { token, environment } = await readJSON(request);
  if (!isToken(sub.platform, token)) return reply(400, { error: 'token must be the device token' });
  if (sub.platform === 'apns' && environment !== undefined && !isEnvironment(environment)) return reply(400, { error: 'environment must be sandbox or production' });
  await putSubscription(env, id, { ...sub, token, environment: sub.platform === 'apns' ? environment ?? sub.environment : undefined });
  log('token updated', id);
  return reply(204);
}

async function push(request, env, id) {
  const sub = await getSubscription(env, id);
  if (!sub) {
    // 410 makes Frigate drop the subscription. While subscriptions are being moved here from
    // another relay (MIGRATING), an unknown one may only not have arrived yet.
    if (env.MIGRATING === 'true') { log('push for unknown subscription during migration', id); return reply(503, { error: 'unknown subscription' }); }
    return reply(410);
  }
  const problem = await verifyVapid(request.headers, sub);
  if (problem) { log('push refused', id, problem); return reply(401, { error: problem }); }
  if ((request.headers.get('content-encoding') || '').toLowerCase() !== 'aes128gcm') return reply(415, { error: 'only aes128gcm' });
  const body = await readBody(request, MAX_PUSH_BYTES);
  if (body.length < 103) return reply(400, { error: 'too short for aes128gcm' });
  const options = { ttl: Number(request.headers.get('ttl')) || 0, urgency: request.headers.get('urgency') };

  if (sub.platform === 'fcm') {
    if (!fcm.configured(env)) { log('push dropped: FCM is not configured', id); return reply(503, { error: 'fcm not configured' }); }
    const result = await fcm.send(env, sub, { p: b64(body), s: id }, options);
    if (result.status === 200) {
      log('pushed', id, body.length, 'bytes (fcm)');
      return reply(201);
    }
    if (result.gone) {
      log('device gone', id, result.status, result.reason);
      await removeSubscription(env, id);
      return reply(410);
    }
    log('fcm failed', id, result.status, result.reason);
    return reply(502, { error: result.reason || 'fcm failed' });
  }

  if (!apns.configured(env)) { log('push dropped: APNs is not configured', id); return reply(503, { error: 'apns not configured' }); }

  const payload = {
    aps: {
      // Shown when the app cannot decrypt the message (no key on this device any more).
      alert: { 'loc-key': 'New notification from Frigate' },
      sound: 'default',
      'mutable-content': 1,
    },
    p: b64(body),
    s: id,
  };
  const result = await apns.send(env, sub, payload, options);
  if (result.status === 200) {
    log('pushed', id, body.length, 'bytes');
    return reply(201);
  }
  if (result.status === 410 || (result.status === 400 && ['BadDeviceToken', 'DeviceTokenNotForTopic'].includes(result.reason))) {
    log('device gone', id, result.status, result.reason);
    await removeSubscription(env, id);
    return reply(410);
  }
  log('apns failed', id, result.status, result.reason);
  return reply(502, { error: result.reason || 'apns failed' });
}

export default {
  async fetch(request, env) {
    try {
      const url = new URL(request.url);
      const parts = url.pathname.split('/').filter(Boolean);
      if (request.method === 'GET' && url.pathname === '/health') {
        return reply(200, { ok: true, apns: apns.configured(env), fcm: fcm.configured(env), subscriptions: await countSubscriptions(env) });
      }
      if (parts[0] === 'v1' && parts[1] === 'subscriptions') {
        if (parts.length === 2 && request.method === 'POST') return await createSubscription(request, env);
        if (parts.length === 3 && ['PUT', 'DELETE'].includes(request.method)) return await updateSubscription(request, env, parts[2]);
      }
      if (parts[0] === 'v1' && parts[1] === 'push' && parts.length === 3 && request.method === 'POST') return await push(request, env, parts[2]);
      return reply(404, { error: 'not found' });
    } catch (e) {
      if (e instanceof HTTPError) return reply(e.status, { error: e.message });
      log('error', e.stack || e.message);
      return reply(500, { error: 'internal error' });
    }
  },
};
