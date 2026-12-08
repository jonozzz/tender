// Apple Push Notification service: token auth (ES256 JWT from the .p8 key), HTTP/2.
//
// Two ways to reach Apple from a Worker (APNS_TRANSPORT):
//   socket  HTTP/2 over a TLS socket (cloudflare:sockets), with the client in h2.js
//   fetch   Workers' fetch(); the runtime speaks HTTP/1.1, and Cloudflare's network turns that
//           into HTTP/2 towards Apple. That works in production, but is not documented and
//           does not work under `wrangler dev`.
//   auto    socket, and fetch when the socket cannot connect (the default)

import { connect } from 'cloudflare:sockets';
import { request as h2request } from './h2.js';
import { sha256, signJWT } from './crypto.js';
import { cached } from './store.js';

const HOSTS = { production: 'api.push.apple.com', sandbox: 'api.sandbox.push.apple.com' };

export const configured = (env) => Boolean(env.APNS_KEY && env.APNS_KEY_ID);

// Apple refuses a token older than an hour and one renewed more than every 20 minutes
// (TooManyProviderTokenUpdates). The token is kept in D1, so all of the Worker's instances
// share one; a new key (or Key ID) gets a new token at once.
async function token(env) {
  const teamId = env.APNS_TEAM_ID || 'EBTM3728EJ';
  const key = (await sha256(env.APNS_KEY)).slice(0, 12);
  return cached(env, `apns-jwt:${teamId}:${env.APNS_KEY_ID}:${key}`, 40 * 60, () => signJWT(
    { alg: 'ES256', kid: env.APNS_KEY_ID },
    { iss: teamId, iat: Math.floor(Date.now() / 1000) },
    env.APNS_KEY,
  ));
}

async function viaSocket(host, path, headers, body) {
  const socket = connect({ hostname: host, port: 443 }, { secureTransport: 'on', allowHalfOpen: false });
  try {
    await socket.opened;
  } catch (e) {
    socket.close().catch(() => {});
    throw Object.assign(e, { beforeConnect: true });
  }
  const res = await h2request(socket, { authority: host, path, headers: Object.entries(headers), body, timeoutMs: 10000 });
  return { status: res.status, body: new TextDecoder().decode(res.body) };
}

async function viaFetch(host, path, headers, body) {
  const res = await fetch(`https://${host}${path}`, { method: 'POST', headers, body, signal: AbortSignal.timeout(10000) });
  return { status: res.status, body: await res.text() };
}

// { status, reason }; status 0 when Apple could not be reached.
export async function send(env, sub, payload, { ttl, urgency }) {
  const host = HOSTS[sub.environment] || HOSTS.production;
  const path = `/3/device/${sub.token}`;
  const body = JSON.stringify(payload);
  let headers;
  try {
    headers = {
      authorization: `bearer ${await token(env)}`,
      'apns-topic': env.APNS_TOPIC || 'nl.wiebenieuwenhuis.frigate',
      'apns-push-type': 'alert',
      'apns-priority': urgency === 'low' || urgency === 'very-low' ? '5' : '10',
      // Frigate's TTL: 0 for an alert that is still going on (only worth showing now),
      // an hour once it ended.
      'apns-expiration': String(ttl > 0 ? Math.floor(Date.now() / 1000) + ttl : 0),
      'content-type': 'application/json',
    };
  } catch (e) {
    return { status: 0, reason: `token: ${e.message}` };
  }

  const transport = env.APNS_TRANSPORT || 'auto';
  let res;
  try {
    if (transport === 'fetch') {
      res = await viaFetch(host, path, headers, body);
    } else {
      try {
        res = await viaSocket(host, path, headers, body);
      } catch (e) {
        if (transport !== 'auto' || !e.beforeConnect) throw e;
        console.log('apns socket failed, using fetch:', e.message);
        res = await viaFetch(host, path, headers, body);
      }
    }
  } catch (e) {
    return { status: 0, reason: e.message };
  }
  let reason;
  try { reason = JSON.parse(res.body).reason; } catch { /* empty body on success */ }
  return { status: res.status, reason };
}
