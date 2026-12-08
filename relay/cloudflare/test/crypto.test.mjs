// The Worker's WebCrypto code against Node's own crypto (which the Node relay uses).
//
//   node test/crypto.test.mjs

import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { sha256, signJWT, verifyVapid } from '../src/crypto.js';

const verify = (jwt, publicKey, opts = {}) => {
  const [h, b, s] = jwt.split('.');
  return crypto.verify('sha256', Buffer.from(`${h}.${b}`), { key: publicKey, ...opts }, Buffer.from(s, 'base64url'));
};

// ES256, as for APNs: a .p8 is PKCS#8.
const ec = crypto.generateKeyPairSync('ec', { namedCurve: 'P-256' });
const es = await signJWT({ alg: 'ES256', kid: 'KEY' }, { iss: 'TEAM', iat: 1 }, ec.privateKey.export({ type: 'pkcs8', format: 'pem' }));
assert.ok(verify(es, ec.publicKey, { dsaEncoding: 'ieee-p1363' }));
assert.deepEqual(JSON.parse(Buffer.from(es.split('.')[0], 'base64url')), { alg: 'ES256', kid: 'KEY' });

// RS256, as for Google: a service account's private_key is PKCS#8 with \n line ends.
const rsa = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
const rs = await signJWT({ alg: 'RS256', typ: 'JWT' }, { iss: 'a@b' }, rsa.privateKey.export({ type: 'pkcs8', format: 'pem' }));
assert.ok(verify(rs, rsa.publicKey));

// The secret's hash is the Node relay's, so imported subscriptions keep their secrets.
assert.equal(await sha256('secret'), crypto.createHash('sha256').update('secret').digest('base64url'));

// VAPID, signed the way py_vapid does.
const jwk = ec.publicKey.export({ format: 'jwk' });
const vapid = Buffer.concat([Buffer.from([4]), Buffer.from(jwk.x, 'base64url'), Buffer.from(jwk.y, 'base64url')]).toString('base64url');
const input = `${Buffer.from('{"typ":"JWT","alg":"ES256"}').toString('base64url')}.${Buffer.from(JSON.stringify({ exp: Date.now() / 1000 + 60 })).toString('base64url')}`;
const token = `${input}.${crypto.sign('sha256', Buffer.from(input), { key: ec.privateKey, dsaEncoding: 'ieee-p1363' }).toString('base64url')}`;
assert.equal(await verifyVapid(new Headers({ authorization: `vapid t=${token},k=${vapid}` }), { vapid }), null);
assert.equal(await verifyVapid(new Headers({ authorization: `WebPush ${token}`, 'crypto-key': `p256ecdsa=${vapid}=` }), { vapid }), null);
assert.equal(await verifyVapid(new Headers({ authorization: `WebPush ${token}x`, 'crypto-key': `p256ecdsa=${vapid}` }), { vapid }), 'bad vapid signature');

console.log('crypto: ok');
