// WebCrypto helpers: base64url, hashes, JWTs (ES256 for APNs, RS256 for Google), VAPID.

const enc = new TextEncoder();

export function b64url(bytes) {
  if (typeof bytes === 'string') bytes = enc.encode(bytes);
  let s = '';
  for (const b of new Uint8Array(bytes)) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function b64(bytes) {
  let s = '';
  for (const b of new Uint8Array(bytes)) s += String.fromCharCode(b);
  return btoa(s);
}

export function unb64url(s) {
  const bin = atob(s.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - (s.length % 4)) % 4));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}

export const sha256 = async (s) => b64url(await crypto.subtle.digest('SHA-256', enc.encode(s)));

export const randomId = () => b64url(crypto.getRandomValues(new Uint8Array(16)));

// Both sides are hashes of the same length; compared without an early exit.
export function equal(a, b) {
  if (a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return d === 0;
}

function pemBody(pem) {
  return unb64url(pem.replace(/-----[^-]+-----/g, '').replace(/\s+/g, '').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''));
}

// A JWT signed with a PKCS#8 key (the .p8 of APNs, the private_key of a service account).
// WebCrypto's ECDSA signature is r||s, which is what JWT wants.
export async function signJWT(header, claims, pkcs8Pem) {
  const alg = header.alg === 'ES256' ? { name: 'ECDSA', namedCurve: 'P-256' } : { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' };
  const key = await crypto.subtle.importKey('pkcs8', pemBody(pkcs8Pem), alg, false, ['sign']);
  const input = `${b64url(JSON.stringify(header))}.${b64url(JSON.stringify(claims))}`;
  const sig = await crypto.subtle.sign(alg.name === 'ECDSA' ? { name: 'ECDSA', hash: 'SHA-256' } : alg.name, key, enc.encode(input));
  return `${input}.${b64url(sig)}`;
}

// MARK: VAPID (RFC 8292)

export async function vapidKey(raw) {
  const point = unb64url(raw);
  if (point.length !== 65 || point[0] !== 4) return null;
  try {
    return await crypto.subtle.importKey('raw', point, { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  } catch {
    return null;
  }
}

// The token and key from either header form: "vapid t=<jwt>,k=<key>" (RFC 8292), or the
// draft form Frigate sends (py_vapid's Vapid01): "WebPush <jwt>" with "Crypto-Key: p256ecdsa=<key>".
function vapidCredentials(headers) {
  const header = headers.get('authorization') || '';
  let m = /^vapid\s+(.+)$/i.exec(header);
  if (m) {
    const params = Object.fromEntries(m[1].split(',').map((p) => {
      const i = p.indexOf('=');
      return [p.slice(0, i).trim(), p.slice(i + 1).trim()];
    }));
    return { t: params.t, k: params.k };
  }
  m = /^WebPush\s+(\S+)$/i.exec(header);
  const k = /p256ecdsa=([A-Za-z0-9_=-]+)/.exec(headers.get('crypto-key') || '');
  if (m && k) return { t: m[1], k: k[1] };
  return null;
}

// Only the Frigate server the app subscribed with may push: its key is pinned in the
// subscription, and every push must carry a valid signature from it. null when it does.
export async function verifyVapid(headers, sub) {
  const cred = vapidCredentials(headers);
  if (!cred) return 'no vapid authorization';
  const k = (cred.k || '').replace(/=+$/, '');
  if (k !== sub.vapid) return 'vapid key does not match the subscription';
  const parts = (cred.t || '').split('.');
  if (parts.length !== 3) return 'malformed vapid token';
  const key = await vapidKey(k);
  if (!key) return 'malformed vapid key';
  let ok = false;
  try {
    ok = await crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, key, unb64url(parts[2]), enc.encode(`${parts[0]}.${parts[1]}`));
  } catch { /* malformed signature */ }
  if (!ok) return 'bad vapid signature';
  let claims;
  try { claims = JSON.parse(new TextDecoder().decode(unb64url(parts[1]))); } catch { return 'malformed vapid claims'; }
  if (!(claims.exp > Date.now() / 1000)) return 'vapid token expired';
  return null;
}
