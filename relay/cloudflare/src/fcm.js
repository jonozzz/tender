// Firebase Cloud Messaging, HTTP v1: an OAuth token from the service account (RS256 JWT),
// then a data message the app decrypts and shows itself.

import { signJWT } from './crypto.js';
import { cached } from './store.js';

export const configured = (env) => Boolean(env.FCM_SERVICE_ACCOUNT);

let account = null;
const credentials = (env) => (account ??= JSON.parse(env.FCM_SERVICE_ACCOUNT));

function accessToken(env) {
  const acc = credentials(env);
  return cached(env, `fcm-access:${acc.client_email}:${acc.private_key_id}`, 0, async () => {
    const now = Math.floor(Date.now() / 1000);
    const assertion = await signJWT(
      { alg: 'RS256', typ: 'JWT', kid: acc.private_key_id },
      { iss: acc.client_email, scope: 'https://www.googleapis.com/auth/firebase.messaging', aud: acc.token_uri, iat: now, exp: now + 3600 },
      acc.private_key,
    );
    const res = await fetch(acc.token_uri, {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion }),
      signal: AbortSignal.timeout(10000),
    });
    const json = await res.json();
    if (!res.ok || !json.access_token) throw new Error(`oauth ${res.status} ${json.error || ''}`);
    // Kept until shortly before it expires.
    return { value: json.access_token, seconds: Number(json.expires_in) - 300 };
  });
}

// { status, reason, gone }; status 0 when Google could not be reached.
export async function send(env, sub, data, { ttl, urgency }) {
  try {
    const acc = credentials(env);
    const res = await fetch(`https://fcm.googleapis.com/v1/projects/${acc.project_id}/messages:send`, {
      method: 'POST',
      headers: { authorization: `Bearer ${await accessToken(env)}`, 'content-type': 'application/json' },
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
