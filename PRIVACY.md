# Privacy Policy

_Last updated: 4 December 2026_

Tender for Frigate ("Tender", "the app", on iOS and Android) is a client for Frigate NVR, self-hosted camera
software. This policy explains what happens with your data when you use the app.

## Summary

Tender does not collect or share personal data. There are no accounts, no analytics, no
advertising and no tracking. The app connects directly to your own Frigate servers. The only
server of the developer is the push relay, and it is used only when you turn on push
notifications. It keeps what it needs to deliver them, and it cannot read your notifications
(see "Push notifications" below).

## What the app stores on your device

- The Frigate servers you add: name, address and (optional) username. Passwords are stored in
  the iOS Keychain, or on Android encrypted with a key in the Android Keystore.
- A client certificate, if you add one to a server: on iOS the certificate file and its password
  in the iOS Keychain, on this device only; on Android only the name of a certificate installed
  in the Android key store.
- App settings, such as your selected server and display preferences.
- If you turn on push notifications: the key that decrypts them, in the iOS Keychain or the
  Android Keystore, and the relay registration for each server.

This data stays on your device and is removed when you delete the app.

## Network connections

The app only connects to the Frigate servers that you add yourself, to show live video,
recordings, events and snapshots. These connections go directly from your device to your own
server; they do not pass through any server of the developer.

With push notifications on, the app also connects to the developer's push relay to register
your device (see below).

When you look for servers on your local network, the app probes addresses on that network to
find Frigate. This information is not sent anywhere.

## Push notifications

Push notifications are off until you turn them on for a server. Frigate sends its notifications
as Web Push, which phones cannot receive directly. Tender's relay passes them on to Apple's push
service (iOS and iPadOS) or Google's Firebase Cloud Messaging (Android).

- When you turn notifications on, the app registers with the relay. The relay stores a random
  registration id and the device's push token from Apple or Google. It also stores whether the
  token is for Apple's test or production service, the public key of your Frigate server, a
  hash of a secret that only the app holds, and the date. It does not store your name, account
  details, or the address of your Frigate server.
- Your Frigate server encrypts every notification with a key that only your device holds. The
  relay passes the encrypted message on to Apple or Google without being able to read it, and
  does not store it. Your device decrypts the notification and fetches its thumbnail directly
  from your Frigate server.
- Only the Frigate server you registered with can send to your device. Its notifications are
  signed with that server's key, and the relay checks the signature. That signature carries the
  email address set in Frigate's notification settings; the relay does not store it.
- Turning notifications off for a server deletes its registration from the relay. A
  registration is also deleted when Apple or Google report that the token is no longer valid,
  for example after you delete the app.
- The relay runs on Cloudflare. Like any web service, Cloudflare handles connection data such
  as IP addresses. The relay's own log lines (registration id, result, message size) are kept
  for a few days and are used only to fix problems.
- Apple and Google deliver the notifications under their own privacy policies.

## Photos

When you save a snapshot or video clip, the app asks permission to add it to your photo
library (on Android: your gallery or Downloads). It never reads your photo library.

## Microphone

For two-way talk the app asks for the microphone. Your voice goes only to the camera on your own
Frigate server, and only while talk is switched on. Nothing is recorded or stored by the app.

## Children

The app is not directed at children and collects no personal data from anyone.

## Changes

If this policy changes, the new version will be published at this address.

## Contact

Questions about privacy: open an issue at
https://github.com/sweebee/tender/issues or email wiebenieuwenhuis@gmail.com.
