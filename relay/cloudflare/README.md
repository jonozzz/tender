# Tender push relay on Cloudflare Workers

The relay of `../server.mjs` as a Cloudflare Worker, with the same HTTP contract: the apps and
Frigate do not see a difference. It runs on Workers' free plan.

- **Storage:** a D1 database (`schema.sql`) holds the subscriptions, and the APNs and Google
  tokens that all of the Worker's instances share. D1 has one primary, so a new subscription
  can be used at once. KV can take a minute to show a new key elsewhere, and a push that finds
  no subscription answers 410, which makes Frigate drop it.
- **APNs** only speaks HTTP/2. Workers' `fetch()` speaks HTTP/1.1, so the Worker opens a TLS
  socket (`cloudflare:sockets`) and speaks HTTP/2 itself (`src/h2.js`, one request per
  connection). Apple accepts that without ALPN, which Workers' sockets do not offer.
  `APNS_TRANSPORT` in `wrangler.toml` picks the way: `socket`, `fetch` (in production
  Cloudflare's network turns the request into HTTP/2; undocumented, and it fails under
  `wrangler dev`), or `auto` (socket, and fetch when the socket cannot connect).
- **FCM** (Android) works over plain `fetch()`, as in the Node relay.
- **JWTs** are signed with WebCrypto: ES256 for APNs, RS256 for Google.

## Free plan

| | Free plan | The relay uses |
|---|---|---|
| Requests | 100,000 a day | one per push, subscription change or health check |
| CPU time | 10 ms per request | 3–7 ms per push; 11–12 ms on an instance's first request (measured December 2026, `npx wrangler tail`) |
| D1 | 5 million rows read, 100,000 written a day; 5 GB | 1–2 rows read per push; a write per subscription change and per token renewal |
| Logs | Workers Logs, a few days | one line per request |

Waiting for Apple or Google does not count as CPU time. The free plan let the first requests
over 10 ms through; if pushes ever fail with error 1102 (exceeded resource limits), the paid
plan (30 s CPU) solves it.

Measured on the deployed Worker in December 2026: both the socket and `fetch()` reach APNs.

## Deploying

Node 22 or later (`.node-version`). In `relay/cloudflare`:

```bash
npm install
npx wrangler login
npx wrangler deploy
```

The first deploy makes the D1 database `tender-relay` and prints the Worker's address
(`https://tender-relay.<account>.workers.dev`). Then:

```bash
npx wrangler d1 execute tender-relay --remote --file=schema.sql
npx wrangler secret put APNS_KEY_ID
npx wrangler secret put APNS_KEY < AuthKey_XXXXXXXXXX.p8
npx wrangler secret put FCM_SERVICE_ACCOUNT < firebase-service-account.json
curl https://tender-relay.<account>.workers.dev/health
```

`/health` answers `{"ok":true,"apns":true,"fcm":true,"subscriptions":0}`.

**Check APNs from Cloudflare** before pointing anything at it: `node test/contract.test.mjs
https://tender-relay.<account>.workers.dev` subscribes with a made-up device token and pushes
once. With the right key Apple answers BadDeviceToken and the test prints `push to APNs
sandbox: 410`; a 502 says why Apple refused. `npx wrangler tail` shows whether the socket
worked or the Worker fell back to `fetch()` (`apns socket failed, using fetch`).

## Own domain

The domain has to be on Cloudflare. Pass it at every deploy, so it stays out of the repo:

- `npx wrangler deploy --domain push.example.com`: a Custom Domain. Cloudflare makes the DNS
  record and certificate; there must be no other record for that name.
- `npx wrangler deploy --route "push.example.com/*"`: a route on an existing proxied record.
  The Worker answers in place of the server behind it, and deleting the route (dashboard,
  Workers & Pages, tender-relay, Settings, Domains & Routes) sends traffic back to that
  server. Handy for a move.

A deploy with `--route` or `--domain` turns the `workers.dev` address off, unless
`wrangler.toml` says `workers_dev = true`.

## Moving from the Node relay

Frigate stores each subscription's endpoint (`https://<relay>/v1/push/<id>`). When the Worker
takes over the same address and has the same subscriptions, nothing changes for the apps or
Frigate. An unknown id gets 410, and Frigate then drops that subscription for good, so:

1. Deploy with `--var MIGRATING:true`: an unknown subscription then gets 503 (Frigate skips
   one notification) instead of 410.
2. Copy `data/subscriptions.json` from the server and import it:
   ```bash
   node scripts/import-subscriptions.mjs subscriptions.json > subscriptions.sql.import
   npx wrangler d1 execute tender-relay --remote --file=subscriptions.sql.import
   ```
3. Point the address at the Worker (the route or domain above).
4. Copy and import `subscriptions.json` again: subscriptions made on the server in between
   are added, existing ones are left alone.
5. Deploy again without `--var MIGRATING:true`, and stop the Node relay.

## Testing

```bash
npm test                                         # HTTP/2 client and WebCrypto, in Node
node test/h2.test.mjs --apple                    # the HTTP/2 client against APNs' sandbox
npx wrangler d1 execute tender-relay --local --file=schema.sql
npx wrangler dev                                 # the Worker on http://localhost:8787
node test/contract.test.mjs http://localhost:8787
```

For `wrangler dev`, put `APNS_KEY_ID` and `APNS_KEY` (the .p8's contents in double quotes)
in `.dev.vars`. That file is in `.gitignore`. The contract test also runs against the Node
relay: `node test/contract.test.mjs http://127.0.0.1:8790`.

## Limits

- One TLS connection per push to Apple. Apple asks providers to keep connections open and
  may see many short ones as abuse; at a few hundred notifications a day that is not an
  issue. Holding a connection open would need a Durable Object.
- Frigate's VAPID tokens, Web Push sizes and the 410 handling are as in `../server.mjs`.
