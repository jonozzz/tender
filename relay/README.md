# Tender push relay

Passes Frigate's own notifications on to Apple (APNs) and Google (Firebase Cloud Messaging), so
they arrive as native notifications in Tender. In the app: Settings, Push notifications (iPhone,
iPad and Android; not yet on the Mac).

- Frigate sends its notifications as Web Push, encrypted for a key that only the device has.
  The relay cannot read them; it only forwards the encrypted message to APNs or FCM.
- Each subscription pins the Frigate server's VAPID key: only that server can push to it.
- Turning a server off in the app deletes the subscription here; Frigate's next push gets 410
  and Frigate drops it.

Frigate 0.18 only sends to a public https address on port 443, needs an email address in its
notification settings, and reads new subscriptions when it starts (the app offers the restart).

## Running it on Cloudflare

`cloudflare/` holds the same relay as a Cloudflare Worker, which runs on Workers' free plan.
It has the same HTTP contract, so the apps and Frigate do not notice which one they talk to.
See [cloudflare/README.md](cloudflare/README.md).

## Running it on a Mac for testing

```bash
brew install cloudflared
APNS_KEY_ID=<key id> ./relay/run-local.sh
```

The key is read from `~/.appstoreconnect/private_keys/AuthKey_<key id>.p8`. The script prints a
temporary `https://….trycloudflare.com` address. The app has the relay's address built in
(`PushManager.relayURL` in `ios/Frigate/App/Push.swift`): point it there for a debug build only,
and turn notifications off in the app before stopping the script. Frigate stops sending at the
first subscription it cannot reach, so one at a dead address blocks the rest.

Node 20 or later, no dependencies. Settings are in the header of `server.mjs`.

## Running it on a server

The relay is one Node process behind a web server that gives it https on port 443 (NGINX,
Caddy, …). It listens on 127.0.0.1 only; no extra port is opened.

1. **Address.** A DNS record for the relay's host name (e.g. `push.example.com`) pointing to
   the server, and a certificate for it (e.g. Let's Encrypt).
2. **Node** 20.6 or later on the server.
3. **Files:** `server.mjs` and `relay.env.example` in a folder of their own, with `data/` and
   `keys/` next to them. Put the APNs key (`AuthKey_<key id>.p8`) and, for Android, the
   Firebase service account key in `keys/`, readable only by the user the relay runs as
   (`chmod 600`). Copy `relay.env.example` to `relay.env` and fill it in.
4. **Proxy:** pass the host name on to `http://127.0.0.1:8790`; `nginx-location.conf` is the
   NGINX version.
5. **Service:** run `node --env-file=relay.env server.mjs` in that folder as a service that
   starts with the server and restarts when it stops (systemd, Supervisor, …).
6. **Check:** `curl https://push.example.com/health` answers
   `{"ok":true,"apns":true,"fcm":true,"subscriptions":0}`. The app has the address built in
   (`PushManager.relayURL` on iOS, `PushManager.RELAY_URL` on Android).
7. **Backup:** `data/subscriptions.json` is all the state there is; copy it elsewhere daily.

Updating: copy the new `server.mjs` over and restart the service.

For Android the relay needs the Firebase project's service account key (`FCM_SERVICE_ACCOUNT`);
the app decrypts and shows the notification itself.

One key serves both of Apple's environments: Xcode builds register as `sandbox`, TestFlight and
App Store builds as `production`, and the relay sends each to the right one.
