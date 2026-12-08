# Product

<!-- impeccable:product-schema 1 -->

## Platform

adaptive

The product is two native apps: SwiftUI for iPhone, iPad and Mac (Mac Catalyst), and Kotlin with
Jetpack Compose and Material 3 for Android phones, tablets and Android TV. The landing page
(a separate web surface) is `web`.

## Stack

Landing page: static HTML/CSS on GitHub Pages, no build step (the user's choice).

## Users

People who run Frigate NVR, the open-source, self-hosted video recorder with object detection,
at home or for a small site. They already have cameras and a Frigate server, often several, and
want to check live video, alerts and recordings from their phone, tablet, Mac or TV without the
web UI in a browser.

Second audience: developers and Frigate tinkerers who may read the code, file issues or
contribute; the source is public on GitHub.

## Product Purpose

Tender is a native client for Frigate: live view, review, motion, playback, explore, exports and
Frigate's settings, for several servers side by side. It follows Frigate's own web UI for names,
flows and API use, so a Frigate user feels at home. Success: Frigate users install it and use it
daily instead of the web UI on their devices.

## Positioning

A native app on every Apple and Android screen, Android TV included, that talks straight to your
own Frigate servers: no account, no cloud, no analytics, no tracking. Push notifications come
from Frigate itself through a relay that cannot read them. Independent and open source
(GPL-3.0); not affiliated with or endorsed by the Frigate project.

## Operating Context

- Home networks, and away from home through a remote address (VPN, reverse proxy, client
  certificates for mTLS).
- Frigate 0.18 (and 0.19 development builds); go2rtc for live streams.
- Phone in hand when a notification arrives; TV on the wall as a camera wall; Mac or iPad at a desk.

## Capabilities and Constraints

- Live camera grid and camera groups (Frigate's groups and Lucide icons, across servers), live
  objects from Frigate's websocket, audio, two-way talk, PTZ, manual recording, Frigate's switches.
- Review of alerts and detections, motion review across all cameras, playback with a scrubbable
  timeline, explore with semantic search and Find similar, exports, face library,
  classification, GenAI chat, Frigate's settings and zone/mask editor.
- Push notifications on iPhone, iPad and Android (not yet on the Mac).
- Android TV: a remote-first interface with a camera wall that fills the screen.
- English, Dutch, German and Hungarian.
- Not yet: Birdseye without a go2rtc restream; push on the Mac.
- Where to get it: App Store (iPhone, iPad, Mac), TestFlight, Google Play (phones, tablets, TV
  pending review), APK on GitHub releases.
- Price: not stated anywhere in the repo; do not claim "free".

## Brand Commitments

- Name: "Tender for Frigate" (short: Tender). Always state independence from the Frigate project.
- Icon: a brass porthole with a blue eye (`docs/icon.png`, `design/icon/`).
- The apps are dark by default; Settings → Appearance offers Light and System too. Video and
  anything drawn on it stays dark.
- The landing page is in English only.
- The landing page does not mention that the app is built by an AI agent (that note stays in the
  README).
- Never show the user's home address or server host names; screenshots show no people.
- Landing page: the category standard (a clean dark app page), played straight at the craft level of
  Home Assistant's and Immich's sites; the user chose it over own-world directions (December 2026).

## Evidence on Hand

- Real screenshots in `docs/screenshots/`: iPhone (`1-live.png` … `9-landscape.png`), iPad
  (`ipad-*.jpg`), Android phone (`android-*.png`) and Android TV (`tv-*.jpg`).
- README feature table and privacy policy (`PRIVACY.md`).
- 26 GitHub stars (December 2026). No testimonials, press, reviews or download numbers to quote;
  do not invent any.

## Product Principles

- Follow Frigate: its names, flows and data, never a reinvented model.
- Your servers, your data: nothing goes through the developer except push, which stays encrypted.
- Native on every screen: each platform gets its own conventions, the same features everywhere.
- Honest: no claims the product cannot back up.
