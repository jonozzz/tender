// Tender push relay.
//
// Frigate sends its notifications as Web Push (RFC 8030), encrypted for the app's own key
// (RFC 8291, aes128gcm). The app registers a subscription here and gives Frigate this relay's
// address as the push endpoint. The relay passes each encrypted message on to Apple (APNs) or
// Google (Firebase Cloud Messaging) without being able to read it; the app decrypts it on the phone.
//
// No dependencies: Node 20 or later.
//
//   POST   /v1/subscriptions        {platform, environment, token, vapid}  -> {id, secret, endpoint}
//                                    platform "apns" (environment sandbox or production) or "fcm"
//   PUT    /v1/subscriptions/:id    {token, environment}   (Authorization: Bearer <secret>)
//   DELETE /v1/subscriptions/:id                            (Authorization: Bearer <secret>)
//   POST   /v1/push/:id             Web Push from Frigate  -> 201, or 410 when the subscription is gone
//   GET    /health
//
// Settings (environment variables):
//   HOST            listening address (127.0.0.1: only the proxy in front reaches it)
//   PORT            listening port (8790)
//   PUBLIC_URL      the relay's public https address, for the endpoint it hands out
//                   (default: from the request's Host and X-Forwarded-Proto)
//   DATA_DIR        where subscriptions.json lives (./data)
//   APNS_KEY_PATH   the .p8 key for Apple Push Notifications
//   APNS_KEY_ID     its Key ID
//   APNS_TEAM_ID    the Apple team (EBTM3728EJ)
//   APNS_TOPIC      the app's bundle id (nl.wiebenieuwenhuis.frigate)
//   FCM_SERVICE_ACCOUNT  the Firebase project's service account key (JSON), for Android

import http from 'node:http';
import http2 from 'node:http2';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const HOST = process.env.HOST || '127.0.0.1';
const PORT = Number(process.env.PORT || 8790);
const PUBLIC_URL = process.env.PUBLIC_URL?.replace(/\/$/, '');
const DATA_DIR = process.env.DATA_DIR || path.join(path.dirname(new URL(import.meta.url).pathname), 'data');
const APNS = {
  keyPath: process.env.APNS_KEY_PATH,
  keyId: process.env.APNS_KEY_ID,
  teamId: process.env.APNS_TEAM_ID || 'EBTM3728EJ',
  topic: process.env.APNS_TOPIC || 'nl.wiebenieuwenhuis.frigate',
};
const FCM_SERVICE_ACCOUNT = process.env.FCM_SERVICE_ACCOUNT;

// Web Push messages are at most 4096 bytes; APNs payloads too, and base64 adds a third.
// Frigate's notifications are a few hundred bytes.
const MAX_PUSH_BYTES = 2800;

const log = (...args) => console.log(new Date().toISOString(), ...args);

// MARK: Subscriptions

const store = (() => {
  const file = path.join(DATA_DIR, 'subscriptions.json');
  fs.mkdirSync(DATA_DIR, { recursive: true });
  let subs = {};
  try { subs = JSON.parse(fs.readFileSync(file, 'utf8')); } catch { /* first start */ }
  const save = () => {
    const tmp = file + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify(subs, null, 1), { mode: 0o600 });
    fs.renameSync(tmp, file);
  };
  return {
    get: (id) => (Object.hasOwn(subs, id) ? subs[id] : undefined),
    put: (id, sub) => { subs[id] = sub; save(); },
    remove: (id) => { delete subs[id]; save(); },
    count: () => Object.keys(subs).length,
  };
})();

const hash = (s) => crypto.createHash('sha256').update(s).digest('base64url');
const randomId = () => crypto.randomBytes(16).toString('base64url');

function authorized(req, sub) {
  const m = /^Bearer (.+)$/.exec(req.headers.authorization || '');
  if (!m) return false;
  const a = Buffer.from(hash(m[1])), b = Buffer.from(sub.secret);
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

const isToken = (platform, t) => typeof t === 'string' &&
  (platform === 'fcm' ? /^[A-Za-z0-9_:-]{32,4096}$/ : /^[0-9a-fA-F]{32,200}$/).test(t);
const isEnvironment = (e) => e === 'sandbox' || e === 'production';
const isVapidKey = (k) => typeof k === 'string' && /^[A-Za-z0-9_-]{86,88}$/.test(k);

// MARK: VAPID (RFC 8292)
// Only the Frigate server the app subscribed with may push: its VAPID key is pinned at
// registration, and every push must carry a valid signature from that key.

function vapidKey(raw) {
  const point = Buffer.from(raw, 'base64url');
  if (point.length !== 65 || point[0] !== 4) return null;
  return crypto.createPublicKey({
    key: { kty: 'EC', crv: 'P-256', x: point.subarray(1, 33).toString('base64url'), y: point.subarray(33).toString('base64url') },
    format: 'jwk',
  });
}

// The token and key from either header form: "vapid t=<jwt>,k=<key>" (RFC 8292), or the
// draft form Frigate sends (py_vapid's Vapid01): "WebPush <jwt>" with "Crypto-Key: p256ecdsa=<key>".
function vapidCredentials(req) {
  const header = req.headers.authorization || '';
  let m = /^vapid\s+(.+)$/i.exec(header);
  if (m) {
    const params = Object.fromEntries(m[1].split(',').map((p) => {
      const i = p.indexOf('=');
      return [p.slice(0, i).trim(), p.slice(i + 1).trim()];
    }));
    return { t: params.t, k: params.k };
  }
  m = /^WebPush\s+(\S+)$/i.exec(header);
  const k = /p256ecdsa=([A-Za-z0-9_=-]+)/.exec(req.headers['crypto-key'] || '');
  if (m && k) return { t: m[1], k: k[1] };
  return null;
}

function verifyVapid(req, sub) {
  const cred = vapidCredentials(req);
  if (!cred) return 'no vapid authorization';
  const k = (cred.k || '').replace(/=+$/, '');
  if (k !== sub.vapid) return 'vapid key does not match the subscription';
  const parts = (cred.t || '').split('.');
  if (parts.length !== 3) return 'malformed vapid token';
  const key = vapidKey(k);
  if (!key) return 'malformed vapid key';
  const ok = crypto.verify('sha256', Buffer.from(`${parts[0]}.${parts[1]}`), { key, dsaEncoding: 'ieee-p1363' }, Buffer.from(parts[2], 'base64url'));
  if (!ok) return 'bad vapid signature';
  let claims;
  try { claims = JSON.parse(Buffer.from(parts[1], 'base64url').toString()); } catch { return 'malformed vapid claims'; }
  if (!(claims.exp > Date.now() / 1000)) return 'vapid token expired';
  return null;
}

// MARK: APNs

const apns = (() => {
  let jwt = null, jwtAt = 0;
  const sessions = {};
  const key = () => APNS.keyPath && fs.readFileSync(APNS.keyPath, 'utf8');

  function token() {
    // Apple wants a new token at most every 20 minutes and refuses one older than an hour.
    if (jwt && Date.now() - jwtAt < 40 * 60 * 1000) return jwt;
    const head = Buffer.from(JSON.stringify({ alg: 'ES256', kid: APNS.keyId })).toString('base64url');
    const body = Buffer.from(JSON.stringify({ iss: APNS.teamId, iat: Math.floor(Date.now() / 1000) })).toString('base64url');
    const sig = crypto.sign('sha256', Buffer.from(`${head}.${body}`), { key: key(), dsaEncoding: 'ieee-p1363' }).toString('base64url');
    jwt = `${head}.${body}.${sig}`;
    jwtAt = Date.now();
    return jwt;
  }

  function session(environment) {
    const existing = sessions[environment];
    if (existing && !existing.closed && !existing.destroyed) return existing;
    const host = environment === 'production' ? 'https://api.push.apple.com' : 'https://api.sandbox.push.apple.com';
    const s = http2.connect(host);
    s.on('error', (e) => log('apns session error', environment, e.message));
    s.on('goaway', () => s.close());
    sessions[environment] = s;
    return s;
  }

  function send(sub, payload, { ttl, urgency }) {
    return new Promise((resolve) => {
      const headers = {
        ':method': 'POST',
        ':path': `/3/device/${sub.token}`,
        authorization: `bearer ${token()}`,
        'apns-topic': APNS.topic,
        'apns-push-type': 'alert',
        'apns-priority': urgency === 'low' || urgency === 'very-low' ? '5' : '10',
        // Frigate's TTL: 0 for an alert that is still going on (only worth showing now),
        // an hour once it ended.
        'apns-expiration': String(ttl > 0 ? Math.floor(Date.now() / 1000) + ttl : 0),
        'content-type': 'application/json',
      };
      let req;
      try { req = session(sub.environment).request(headers); } catch (e) { return resolve({ status: 0, reason: e.message }); }
      let body = '';
      req.setEncoding('utf8');
      req.on('response', (h) => {
        req.on('data', (d) => { body += d; });
        req.on('end', () => {
          let reason;
          try { reason = JSON.parse(body).reason; } catch { /* empty body on success */ }
          resolve({ status: h[':status'], reason });
        });
      });
      req.on('error', (e) => resolve({ status: 0, reason: e.message }));
      req.setTimeout(10000, () => { req.close(); resolve({ status: 0, reason: 'timeout' }); });
      req.end(JSON.stringify(payload));
    });
  }

  return { send, configured: () => Boolean(APNS.keyPath && APNS.keyId) };
})();

// MARK: Firebase Cloud Messaging (HTTP v1)

const fcm = (() => {
  let account = null, access = null, accessUntil = 0;
  const credentials = () => {
    if (!account && FCM_SERVICE_ACCOUNT) account = JSON.parse(fs.readFileSync(FCM_SERVICE_ACCOUNT, 'utf8'));
    return account;
  };

  // A Google OAuth token from the service account, kept until shortly before it expires.
  async function accessToken() {
    if (access && Date.now() < accessUntil) return access;
    const acc = credentials();
    const now = Math.floor(Date.now() / 1000);
    const head = Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT', kid: acc.private_key_id })).toString('base64url');
    const body = Buffer.from(JSON.stringify({
      iss: acc.client_email, scope: 'https://www.googleapis.com/auth/firebase.messaging',
      aud: acc.token_uri, iat: now, exp: now + 3600,
    })).toString('base64url');
    const sig = crypto.sign('sha256', Buffer.from(`${head}.${body}`), acc.private_key).toString('base64url');
    const res = await fetch(acc.token_uri, {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: `${head}.${body}.${sig}` }),
      signal: AbortSignal.timeout(10000),
    });
    const json = await res.json();
    if (!res.ok || !json.access_token) throw new Error(`oauth ${res.status} ${json.error || ''}`);
    access = json.access_token;
    accessUntil = Date.now() + (Number(json.expires_in) - 300) * 1000;
    return access;
  }

  // A data message: the app decrypts it and shows the notification itself.
  async function send(sub, data, { ttl, urgency }) {
    try {
      const acc = credentials();
      const res = await fetch(`https://fcm.googleapis.com/v1/projects/${acc.project_id}/messages:send`, {
        method: 'POST',
        headers: { authorization: `Bearer ${await accessToken()}`, 'content-type': 'application/json' },
        body: JSON.stringify({ message: {
          token: sub.token,
          data,
          // As for APNs: Frigate's TTL, and high priority unless Frigate asks for less.
          android: { priority: urgency === 'low' || urgency === 'very-low' ? 'normal' : 'high', ttl: `${Math.max(0, ttl)}s` },
        } }),
        signal: AbortSignal.timeout(10000),
      });
      if (res.ok) return { status: 200 };
      let error = {};
      try { error = (await res.json()).error || {}; } catch { /* no body */ }
      const code = (error.details || []).map((d) => d.errorCode).find(Boolean);
      // The app was removed or its token replaced.
      const gone = code === 'UNREGISTERED' || (res.status === 400 && /registration token/i.test(error.message || ''));
      return { status: res.status, reason: code || error.status || error.message, gone };
    } catch (e) {
      return { status: 0, reason: e.message };
    }
  }

  return { send, configured: () => Boolean(FCM_SERVICE_ACCOUNT) };
})();

// MARK: HTTP

function readBody(req, limit) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > limit) { reject(Object.assign(new Error('too large'), { status: 413 })); req.destroy(); return; }
      chunks.push(c);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

async function readJSON(req) {
  try { return JSON.parse((await readBody(req, 4096)).toString('utf8')); } catch (e) {
    throw Object.assign(new Error('bad json'), { status: e.status || 400 });
  }
}

function reply(res, status, json) {
  if (json === undefined) { res.writeHead(status).end(); return; }
  res.writeHead(status, { 'content-type': 'application/json' }).end(JSON.stringify(json));
}

function publicBase(req) {
  if (PUBLIC_URL) return PUBLIC_URL;
  const proto = req.headers['x-forwarded-proto'] || 'http';
  return `${proto}://${req.headers.host}`;
}

async function createSubscription(req, res) {
  const body = await readJSON(req);
  const { platform, environment, token } = body;
  const vapid = typeof body.vapid === 'string' ? body.vapid.replace(/=+$/, '') : body.vapid;
  if (platform !== 'apns' && platform !== 'fcm') return reply(res, 400, { error: 'platform must be apns or fcm' });
  if (platform === 'apns' && !isEnvironment(environment)) return reply(res, 400, { error: 'environment must be sandbox or production' });
  if (!isToken(platform, token)) return reply(res, 400, { error: 'token must be the device token' });
  if (!isVapidKey(vapid) || !vapidKey(vapid)) return reply(res, 400, { error: 'vapid must be the Frigate server\'s VAPID public key' });
  const id = randomId(), secret = randomId();
  store.put(id, { platform, environment: platform === 'apns' ? environment : undefined, token, vapid, secret: hash(secret), created: new Date().toISOString() });
  log('subscribed', id, platform === 'apns' ? environment : platform);
  reply(res, 201, { id, secret, endpoint: `${publicBase(req)}/v1/push/${id}` });
}

async function updateSubscription(req, res, id) {
  const sub = store.get(id);
  if (!sub) return reply(res, 404, { error: 'unknown subscription' });
  if (!authorized(req, sub)) return reply(res, 401, { error: 'unauthorized' });
  if (req.method === 'DELETE') {
    store.remove(id);
    log('unsubscribed', id);
    return reply(res, 204);
  }
  const { token, environment } = await readJSON(req);
  if (!isToken(sub.platform, token)) return reply(res, 400, { error: 'token must be the device token' });
  if (sub.platform === 'apns' && environment !== undefined && !isEnvironment(environment)) return reply(res, 400, { error: 'environment must be sandbox or production' });
  store.put(id, { ...sub, token, environment: sub.platform === 'apns' ? environment ?? sub.environment : undefined });
  log('token updated', id);
  reply(res, 204);
}

async function push(req, res, id) {
  const sub = store.get(id);
  // 410 makes Frigate drop the subscription.
  if (!sub) return reply(res, 410);
  const problem = verifyVapid(req, sub);
  if (problem) { log('push refused', id, problem); return reply(res, 401, { error: problem }); }
  if ((req.headers['content-encoding'] || '').toLowerCase() !== 'aes128gcm') return reply(res, 415, { error: 'only aes128gcm' });
  const body = await readBody(req, MAX_PUSH_BYTES);
  if (body.length < 103) return reply(res, 400, { error: 'too short for aes128gcm' });
  const options = { ttl: Number(req.headers.ttl) || 0, urgency: req.headers.urgency };

  if (sub.platform === 'fcm') {
    if (!fcm.configured()) { log('push dropped: FCM is not configured', id); return reply(res, 503, { error: 'fcm not configured' }); }
    const result = await fcm.send(sub, { p: body.toString('base64'), s: id }, options);
    if (result.status === 200) {
      log('pushed', id, body.length, 'bytes (fcm)');
      return reply(res, 201);
    }
    if (result.gone) {
      log('device gone', id, result.status, result.reason);
      store.remove(id);
      return reply(res, 410);
    }
    log('fcm failed', id, result.status, result.reason);
    return reply(res, 502, { error: result.reason || 'fcm failed' });
  }

  if (!apns.configured()) { log('push dropped: APNs is not configured', id); return reply(res, 503, { error: 'apns not configured' }); }

  const payload = {
    aps: {
      // Shown when the app cannot decrypt the message (no key on this device any more).
      alert: { 'loc-key': 'New notification from Frigate' },
      sound: 'default',
      'mutable-content': 1,
    },
    p: body.toString('base64'),
    s: id,
  };
  const result = await apns.send(sub, payload, options);
  if (result.status === 200) {
    log('pushed', id, body.length, 'bytes');
    return reply(res, 201);
  }
  if (result.status === 410 || (result.status === 400 && ['BadDeviceToken', 'DeviceTokenNotForTopic'].includes(result.reason))) {
    log('device gone', id, result.status, result.reason);
    store.remove(id);
    return reply(res, 410);
  }
  log('apns failed', id, result.status, result.reason);
  reply(res, 502, { error: result.reason || 'apns failed' });
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://relay');
    const parts = url.pathname.split('/').filter(Boolean);
    if (req.method === 'GET' && url.pathname === '/health') return reply(res, 200, { ok: true, apns: apns.configured(), fcm: fcm.configured(), subscriptions: store.count() });
    if (parts[0] === 'v1' && parts[1] === 'subscriptions') {
      if (parts.length === 2 && req.method === 'POST') return await createSubscription(req, res);
      if (parts.length === 3 && ['PUT', 'DELETE'].includes(req.method)) return await updateSubscription(req, res, parts[2]);
    }
    if (parts[0] === 'v1' && parts[1] === 'push' && parts.length === 3 && req.method === 'POST') return await push(req, res, parts[2]);
    reply(res, 404, { error: 'not found' });
  } catch (e) {
    if (!res.headersSent) reply(res, e.status || 500, { error: e.status ? e.message : 'internal error' });
    if (!e.status) log('error', e);
  }
});

server.listen(PORT, HOST, () => log(`relay on ${HOST}:${PORT}, APNs ${apns.configured() ? `key ${APNS.keyId}` : 'not configured'}, FCM ${fcm.configured() ? 'configured' : 'not configured'}`));
