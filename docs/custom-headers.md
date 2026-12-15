# Custom headers

Some people put Frigate behind a proxy or tunnel that only lets a request through when it carries
a certain header: Pangolin's header authentication, Cloudflare Access with a service token, or a
reverse proxy that checks a shared secret. Tender can send such headers, per server.

## In the app

Settings > Servers > a server > **Headers** > Add. Each header has a name and a value; the value is
hidden while you type, with an eye to show it. Test and save checks the server with the headers, so
a wrong value shows up right away.

- The headers go to that server's addresses only (its address and its remote address). Other
  servers never see them.
- They are kept with the password: in the Keychain on iOS, iPadOS and the Mac (this device only,
  not in backups), and encrypted on Android. Add them again on a new device.
- Names the app or the system sets itself cannot be used: `Host`, `Content-Type`,
  `Content-Length`, `Cookie`, `Connection`, `Upgrade` and the like. A value cannot hold a line
  break.

Everything the app loads from the server carries them: the API, snapshots and thumbnails, the
websocket, live video, recordings and clips, downloads and push notification thumbnails. On iOS
and the Mac, recordings go through the app's local playback proxy, because AVPlayer cannot add
headers itself.

Web views are the exception, because the system offers no way to add headers to the requests a
page makes itself. Frigate's web interface gets them on its first page only, which is enough when
the proxy hands out a cookie after that request, as Cloudflare Access does. The web live player,
used for WebRTC, two-way talk and MJPEG and when the native player cannot play a stream, sends the
WebRTC handshake through the app (with the headers), but loads MJPEG images and its own MSE stream
without them. WebRTC video itself travels outside HTTP, straight from go2rtc, so a proxy or tunnel
for HTTP does not carry it anyway.

Frigate itself reads only a `Bearer` token from `Authorization`, so a proxy's `Basic` header does
not get in the way of Frigate's own login.

## Signing in at the proxy (Basic)

When the proxy in front of Frigate asks for a username and password itself (Authentik's proxy
provider, nginx or Caddy basic auth, Pangolin's header authentication), there is no need to make a
header by hand. Settings > Servers > a server: fill in the username and password and set **Sign in
with** to **Proxy (Basic)**.

- The username and password then go with every request as `Authorization: Basic`, with the same
  reach as the headers above: only to that server's addresses, kept in the Keychain or encrypted.
- The app does not log in to Frigate itself, so Frigate has to trust the proxy: its
  unauthenticated port (5000), or its own login turned off with the
  [proxy configuration](https://docs.frigate.video/configuration/authentication#proxy-configuration),
  which takes the user and role from the proxy's headers.
- Web views answer the proxy's own username and password prompt with the same username and password,
  so Frigate's web interface and the web live player load as well.
- A server set to **Frigate** that meets a proxy asking for a username and password says so, and
  points to this setting.

**Authentik.** Use a proxy provider and turn on *Intercept header authentication* (on by default).
Authentik then takes `Authorization: Basic` with the Authentik username and an
[app password](https://docs.goauthentik.io/add-secure-apps/providers/proxy/header_authentication/)
(Directory > Tokens and App passwords) as the password. With forward auth (nginx, Traefik or Caddy
asking Authentik), the reverse proxy must pass the `Authorization` header on to Authentik's
outpost. Authentik removes a valid `Authorization`
header before the request reaches Frigate.

When Frigate keeps its own login behind a proxy that asks for Basic, leave **Sign in with** on
**Frigate** with Frigate's username and password, and add the proxy's `Authorization` header by
hand as in the Pangolin example below.

## Examples

**Pangolin.** In the resource's authentication settings, turn on header authentication with a
user name and password. Then add one header in Tender:

| Name | Value |
|---|---|
| `Authorization` | `Basic ` followed by `user:password` in base64 |

Make the base64 part with `printf 'user:password' | base64`. Without Frigate's own login behind
Pangolin, **Sign in with** > **Proxy (Basic)** does the same without a header.

**Cloudflare Access.** Create a service token (Zero Trust > Access > Service credentials) and add
a policy with the action Service Auth that includes the token to the Frigate application. Then add
two headers:

| Name | Value |
|---|---|
| `CF-Access-Client-Id` | the token's client ID |
| `CF-Access-Client-Secret` | the token's client secret |

Without a valid token Cloudflare sends the app to its sign-in page (a Google or email login, say),
which an app cannot pass. Tender recognises that page and says a service token is needed. A policy
for people in a browser can stay next to the Service Auth one.

**nginx with a shared secret.**

```nginx
if ($http_x_frigate_key != "a-long-random-secret") { return 403; }
```

and the header `X-Frigate-Key` in Tender. Use HTTPS: a header travels in plain text over HTTP.

## Together with a client certificate

Headers and a [client certificate](client-certificates.md) can be used on the same server; the
proxy then sees both.
