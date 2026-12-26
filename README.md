<img src="docs/icon.png" width="96" align="right" alt="Tender icon">

# Tender for Frigate

Native apps for [Frigate NVR](https://frigate.video) on iPhone, iPad, Mac, Android and Android TV.
Tender is an independent app, compatible with Frigate NVR; it is
not affiliated with or endorsed by the Frigate project.

Website: [sweebee.github.io/tender](https://sweebee.github.io/tender/)

| App | Folder | Built with | Requires | Get it |
| --- | --- | --- | --- | --- |
| iPhone, iPad and Mac | [`ios/`](ios) | SwiftUI, Mac Catalyst, no third-party dependencies | iOS 17, macOS 14, Xcode 26 | [App Store](https://apps.apple.com/app/id6833388470), [TestFlight](https://testflight.apple.com/join/s6KEWhy1) |
| Android and Android TV | [`android/`](android) | Kotlin, Jetpack Compose, Material 3 | Android 9 (API 28) | [Google Play](https://play.google.com/store/apps/details?id=nl.wiebenieuwenhuis.tender), [test builds](#android-test-builds) |

Both apps have the same screens and follow Frigate's web UI for names and flows. A feature or
fix in one goes into the other too, unless the platform does not allow it.

> **This app is built entirely by an AI coding agent** (Claude Code): every line of code, the
> Xcode and Gradle projects, the TestFlight and Play release setup and this README. A person
> steers it with plain-language feedback, UX rules ([docs/UX.md](docs/UX.md)) and testing; the
> agent builds both apps, tests them in the iOS Simulator and the Android emulator against real
> Frigate servers (0.18, and 0.19 dev builds), and reviews changes before they go in. No code is
> written or reviewed line by line by hand, so expect rough edges and review the code before
> trusting it with anything important.

## Screenshots

From the iOS app.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/1-live.png" width="200"><br><sub>Live</sub></td>
    <td align="center"><img src="docs/screenshots/2-camera.png" width="200"><br><sub>Camera</sub></td>
    <td align="center"><img src="docs/screenshots/3-review.png" width="200"><br><sub>Review</sub></td>
    <td align="center"><img src="docs/screenshots/4-event.png" width="200"><br><sub>Event</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/5-motion.png" width="200"><br><sub>Motion</sub></td>
    <td align="center"><img src="docs/screenshots/6-playback.png" width="200"><br><sub>Playback</sub></td>
    <td align="center"><img src="docs/screenshots/7-timeline.png" width="200"><br><sub>Timeline</sub></td>
    <td align="center"><img src="docs/screenshots/8-settings.png" width="200"><br><sub>Servers</sub></td>
  </tr>
</table>

<p align="center"><img src="docs/screenshots/9-landscape.png" width="820"><br><sub>Landscape playback: tap to hide the overlay, drag the timeline with a live preview</sub></p>

### iPad and Mac

A narrow rail instead of the tab bar, the video as large as the window allows, and Frigate's
review grid and timeline. The Mac version is a native Mac Catalyst app. Android tablets get the
same rail and layout.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/ipad-2-camera.jpg" width="410"><br><sub>Camera</sub></td>
    <td align="center"><img src="docs/screenshots/ipad-3-review.jpg" width="410"><br><sub>Review with timeline</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/ipad-4-playback.jpg" width="410"><br><sub>Playback</sub></td>
    <td align="center"><img src="docs/screenshots/ipad-5-motion.jpg" width="410"><br><sub>Motion: every camera at one moment</sub></td>
  </tr>
</table>

### Android

The same screens in Kotlin and Jetpack Compose with Material 3, dark by default like the iOS app.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/android-1-live.png" width="200"><br><sub>Live</sub></td>
    <td align="center"><img src="docs/screenshots/android-2-camera.png" width="200"><br><sub>Camera</sub></td>
    <td align="center"><img src="docs/screenshots/android-3-review.png" width="200"><br><sub>Review</sub></td>
    <td align="center"><img src="docs/screenshots/android-4-event.png" width="200"><br><sub>Event</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/android-5-motion.png" width="200"><br><sub>Motion</sub></td>
    <td align="center"><img src="docs/screenshots/android-6-playback.png" width="200"><br><sub>Playback</sub></td>
    <td align="center"><img src="docs/screenshots/android-7-timeline.png" width="200"><br><sub>Timeline</sub></td>
    <td align="center"><img src="docs/screenshots/android-8-settings.png" width="200"><br><sub>Servers</sub></td>
  </tr>
</table>

### Android TV

The same app on a TV, built for the remote: tabs at the top, the camera wall as the home screen
(after 10 seconds the tabs step aside and the cameras fill the screen), menus as panels from the
right, rows of cards with a large preview in Review and Explore, and a horizontal timeline in
Playback and Motion: left and right skip 10 seconds, faster while you hold them.

<p align="center"><img src="docs/screenshots/tv-1-live.jpg" width="820"><br><sub>Live: every camera of the group, with the newest alerts below</sub></p>

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/tv-2-camera.jpg" width="410"><br><sub>Camera: the other cameras to zap to, buttons with words</sub></td>
    <td align="center"><img src="docs/screenshots/tv-4-playback.jpg" width="410"><br><sub>Playback with the timeline</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/tv-3-review.jpg" width="410"><br><sub>Review</sub></td>
    <td align="center"><img src="docs/screenshots/tv-6-explore.jpg" width="410"><br><sub>Explore</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/tv-5-motion.jpg" width="410"><br><sub>Motion</sub></td>
    <td align="center"><img src="docs/screenshots/tv-7-settings.jpg" width="410"><br><sub>Settings</sub></td>
  </tr>
</table>

## Run

**iOS, iPadOS and Mac:**

```bash
open ios/Frigate.xcodeproj
```

Pick an iPhone simulator, or "My Mac (Mac Catalyst)", and run.

**Android:** install it from [Google Play](https://play.google.com/store/apps/details?id=nl.wiebenieuwenhuis.tender),
or get the test builds (see [Android test builds](#android-test-builds)).
To build it yourself, from `android/`:

```bash
./gradlew :app:installDebug
```

This installs the app on a running emulator or device. Or open `android/` in Android Studio.

On first launch the app scans the local network for Frigate servers (ports 8971 and 5000) and
lets you add one. On the Android emulator the scan finds nothing, so type the address there.
Several servers can be added; in Settings you choose whether the tabs show one server or all
of them.

## Features

| Screen | What it does |
| --- | --- |
| Live | Camera grid with refreshing snapshots, live objects and last activity from Frigate's websocket; red outline while an object moves and a dot for motion, automatic live view on activity, recent alerts as looping clips at the top (like Frigate's web UI); one or two columns |
| Camera groups | Frigate's camera groups with its Lucide icons; one group can span all your servers (same name and icon on each); add, edit and delete, and drag its cameras into your own order; arrange the grid yourself per group: drag a camera to move it, drag its corner to make it small, wide, tall or large (Arrange cameras in the tile's menu, kept on the device); "Now active" shows the cameras where something moves, for as long as Birdseye's inactivity threshold |
| Camera | Live stream through go2rtc (MSE, with WebRTC and MJPEG as fallbacks), audio, two-way talk for cameras with a speaker, snapshot, manual recording, PTZ (ONVIF cameras; also with the arrow keys, + and -, and 1 to 9 for the presets), full screen, Frigate's switches, today's events, debug view (boxes, zones, masks, motion, regions, object list) |
| Review | Alerts and detections across servers, as a grid with a timeline on iPad, Mac and tablets, as a list or two per row on phones; filter by camera, label, zone, unreviewed and date (last 24 hours by default); mark reviewed; GenAI summaries with threat level |
| Motion | Every camera's preview at one moment with a motion timeline beside them; drag or play fast (4× to 16×), cameras with motion get a border, tap one to open its recording there; Motion Search (Frigate 0.18, also from playback): draw a region on a camera, pick a time range and jump to each moment it changed |
| Event | Clip playback with the event range highlighted, score, zones, object lifecycle, AI analysis, save to Frigate or the device, share, delete |
| Explore | Tracked objects per label (like Frigate's Explore page), one search field for semantic search and license plates, Find similar, two or three tiles per row in the grid on phones, filters by camera, label, zone, sub label and date, object details with snapshot, lifecycle and GenAI description (edit, regenerate) |
| Playback | Recordings per camera and day, event list or scrubbable timeline with zoom and a live preview while dragging (like Frigate's web UI), calendar, filters by type, label and zone, gaps shown as "no recording", save a span to the device or export it to Frigate |
| Exports | Frigate's exports and cases: play, share, save, rename, move between cases, delete |
| Face Library | Recent recognitions and known faces: train, reclassify, upload, rename, delete |
| Classification | Frigate's custom classification models: examples, training and the new-model wizard |
| Notifications | Frigate's own notifications as native push notifications (iPhone, iPad and Android), switched on per server: the camera and its zones (by their friendly names, as in Frigate), what it saw and who, in your language, with a thumbnail; a newer notification for the same review replaces the earlier one, and tapping one opens it. A sound of your choice tells them apart from other notifications. Frigate's notifications can also be paused and resumed per camera |
| Chat | Ask Frigate's GenAI chat about your cameras and events, with streamed answers (when a server has a GenAI provider with the chat role, Frigate 0.18+) |
| Settings | Servers (add, edit, remove, reorder; login, a remote address, a client certificate and custom headers), Live settings, and per server Frigate's own settings: cameras, record, detect, objects, motion, review, audio, enrichments, profiles, users, zones and masks (with an editor), streams, camera address, add-camera wizard, system status and logs, config editor, Frigate's web interface, restart |
| Android TV | Runs on Android TV with the remote: Live as a camera wall that fills the screen when you leave the remote alone, panels instead of menus, hold OK for more on a card, horizontal timelines, and the screen stays on while Live plays |
| Everywhere | Dark by default, or light or as the system (Settings → Appearance), pinch to zoom on live and recorded video, lighter streams on mobile data, landscape with an overlay that hides on tap, English, Dutch, German, Hungarian and Russian (follows the device language) |

What Frigate allows only admins (switching cameras and masks, deleting, renaming, settings) is
hidden from viewers or shown disabled, as in Frigate's web UI.

Credentials are kept in the Keychain on iOS and in `EncryptedSharedPreferences` on Android.
When a username is set the app logs in through `/api/login`; unauthenticated ports work without
one. An optional remote address is used when the primary address is unreachable.

For a proxy that asks for a client certificate (Cloudflare mTLS, nginx `ssl_verify_client`), a
server can carry one: a `.p12` in the Keychain (this device only) on iOS and the Mac, a certificate
from the Android key store on Android. See [docs/client-certificates.md](docs/client-certificates.md).

For a proxy or tunnel that lets a request through only with a header (Pangolin's header
authentication, Cloudflare Access service tokens), a server can carry custom headers, sent only to
that server's addresses. A proxy that signs in with a username and password (Authentik, basic
auth) can take the server's own username and password: set Sign in with to Proxy (Basic). See
[docs/custom-headers.md](docs/custom-headers.md).

## Implementation notes

- **Recordings are played in one-hour chunks.** Frigate's `/vod` endpoint returns 503 for ranges
  longer than about three hours. Chunks start on a recording segment boundary so the player
  position maps exactly to wall-clock time (`RecordingMap` in `PlaybackView.swift`).
- **HEVC recordings (iOS).** Many cameras deliver H.265 tagged `hev1`, which AVPlayer refuses over HLS.
  `HLSProxy` serves VOD through `127.0.0.1` and rewrites the init segment to `hvc1`; downloaded
  clips get the same patch. This is the same effect as Frigate's `-tag:v hvc1` recording option.
  Proxy URLs start with a random per-launch token, so other apps on the device cannot use it.
- **Client certificates.** On iOS the app's URL sessions and web views answer the certificate
  challenge (`ClientCertificate.swift`); AVPlayer cannot, so playback of a server with a certificate
  goes through `HLSProxy`, media segments included. On Android one OkHttp client (API, Coil,
  ExoPlayer, websockets) carries a key manager that picks the certificate by host, and the web
  views use `CertificateWebViewClient`. Changing a certificate drops pooled connections and the web
  views' remembered answers.
- **Custom headers.** `ProxyHeaders` keeps them per server with the password and maps each of the
  server's hosts to them. On iOS the URL sessions carry them as `httpAdditionalHeaders`, `HLSProxy`
  and `RemoteImage` add them per request, and playback of such a server goes through `HLSProxy`. On
  Android an interceptor on the one OkHttp client adds them. Web views get them on the first load
  only.
- **Motion activity** is requested per camera: when several cameras are requested at once, Frigate
  merges them into one series.
- **Live objects** come from Frigate's websocket: `camera_activity` once on connecting, then the
  `events` topic (new, update, end) and `<camera>/motion`. While the socket is down, the apps poll
  in-progress events instead.

## Deep links

The same on both platforms; useful for testing and shortcuts:

```
frigate://add?url=http://192.168.1.21:8971&name=Home
frigate://live | review | explore | chat | settings
frigate://review?view=motion
frigate://camera/<camera>[?server=<name>]
frigate://playback/<camera>[?day=yyyy-MM-dd&review=<id>&view=timeline]
frigate://playback/<camera>?t=<unix seconds>
frigate://event/<review id>
```

## Push notifications

Frigate sends its notifications with Web Push, the push system of browsers. A native app
cannot receive Web Push: iOS only delivers notifications through Apple's service (APNs), and
Android only through Google's (FCM), and both only accept notifications sent with the app
developer's key. So Tender has a small relay in between ([`relay/`](relay)):

- The app registers with the relay and gives Frigate the relay's address as its push address,
  with a key that only the device has.
- Frigate encrypts every notification for that key. The relay passes it on to Apple or Google
  without being able to read it; the device decrypts it and shows it.
- Only the Frigate server the app registered with can push to it. Turning notifications off for
  a server removes the registration from the relay.

The relay runs as a Cloudflare Worker ([`relay/cloudflare/`](relay/cloudflare)) or as one Node
process behind a web server ([`relay/server.mjs`](relay/server.mjs)).

Frigate 0.18 only sends to a public HTTPS address on port 443, needs an email address in its
notification settings and reads new registrations when it starts; the app sets the email and
Frigate's notifications up and offers the restart.

A notification names its camera and zones as Frigate does: the `friendly_name` from the config
(`cameras.<camera>.friendly_name` and `cameras.<camera>.zones.<zone>.friendly_name`), falling
back to the name tidied up (`side_yard` becomes "Side Yard"). The names are resolved when the app
makes or refreshes the subscription and stored with it.

## Not yet implemented

- Push notifications on the Mac.
- Birdseye: without a go2rtc restream, Frigate sends it as jsmpeg, which the apps cannot play.

## Releasing (iOS)

```bash
ios/scripts/testflight.sh             # internal testers
ios/scripts/testflight.sh --external  # also the external group, submitted for beta review
```

The script archives with a timestamp build number, signs with the "Frigate App Store" profile
and uploads the build. With `--external`, `ios/scripts/distribute.py` waits for processing, sets
"What to Test" from the commits since the previous external build and submits the build to the
group "Testers".

App Store Connect: "Tender for Frigate" (bundle ID `nl.wiebenieuwenhuis.frigate`, team
EBTM3728EJ). The internal group "Intern" gets every build automatically.

## Android test builds

Anyone can test new Android builds before they reach the store:

1. Join the Google Group
   [tender-for-frigate-testers](https://groups.google.com/g/tender-for-frigate-testers) with the
   Google account you use in the Play Store.
2. Open <https://play.google.com/apps/testing/nl.wiebenieuwenhuis.tender> and choose
   *Become a tester*.
3. Install or update Tender from Google Play; you get the test build in place of the store
   version. To go back, leave the test on the same page, then uninstall and reinstall Tender.

Feedback goes to the [issues](https://github.com/sweebee/tender/issues).

## Releasing (Android)

```bash
android/scripts/play-upload.py --build "<what changed>"   # closed test track Alpha
```

The script builds the signed bundle and uploads it to the closed test track with the Play
Developer API; Google reviews it before testers get it. Production releases are promoted in
Play Console. Setup: [docs/android-testing.md](docs/android-testing.md).

## Contributing

Contributions are welcome, also when made with an AI coding agent. See
[CONTRIBUTING.md](CONTRIBUTING.md) for what a change needs: both apps, Dutch, German, Hungarian and Russian strings, the UX
rules, and what was tested.

## Translating

The Android app is translated on [Weblate](https://hosted.weblate.org/engage/tender-for-frigate/),
in the browser and without any code. Pick a language, or start a new one; Weblate sends the
translations here as a pull request. The iOS app does not use Weblate yet: its translations are in
[`ios/Frigate/Localizable.xcstrings`](ios/Frigate/Localizable.xcstrings).

[![Translation status](https://hosted.weblate.org/widget/tender-for-frigate/multi-auto.svg)](https://hosted.weblate.org/engage/tender-for-frigate/)

## Repository layout

```
ios/        iOS, iPadOS and Mac app (Xcode project, sources, release scripts)
android/    Android app (Gradle project); see android/docs/PORTING.md
relay/      push relay: Cloudflare Worker (cloudflare/) or Node (server.mjs)
docs/       UX rules for both apps (UX.md) and screenshots
design/     the source of the app icon
scripts/    lucide-icons.py: the camera group icons for both apps
```

## License

Copyright (C) 2026 Wiebe Nieuwenhuis

Tender is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License v3.0](LICENSE) as published by the Free Software Foundation.
It is distributed in the hope that it will be useful, but without any warranty.

Frigate is a trademark of Frigate, Inc. Tender is an independent project and is not
affiliated with or endorsed by Frigate.
