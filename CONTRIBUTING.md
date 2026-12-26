# Contributing to Tender

Thanks for helping. Tender is two native apps in one repository: `ios/` (SwiftUI, for iPhone,
iPad and Mac) and `android/` (Kotlin and Jetpack Compose). Both follow the same rules, so a pull
request that only knows one of them usually needs another round. This page lists what reviews
most often come back on.

## Before you start

- **Start from the latest `main`**, and rebase before you open the pull request. `main` moves
  quickly; a change written against an older copy can hide or break something that was added
  since.
- **New screens or bigger UI changes: open an issue with a mockup first** (iPhone portrait and
  landscape, iPad and Mac where they differ). That saves rewriting a finished pull request.
- **Read [CLAUDE.md](CLAUDE.md) and [docs/UX.md](docs/UX.md).** CLAUDE.md is short and holds the
  project's ground rules; UX.md holds the UI rules every screen follows.

## What a change needs

- **Both apps.** A feature or fix in one app belongs in the other too, unless the platform does
  not allow it. If it really is platform-only, say why in the pull request.
  [android/docs/PORTING.md](android/docs/PORTING.md) maps the iOS code to its Android
  counterpart.
- **Follow Frigate.** Use the names, flows and API calls of Frigate's own web UI. Features only
  show on servers that have them, and only to the roles Frigate shows them to (admins, viewers).
  Older Frigate versions must keep working.
- **Text in English, with Dutch, German, Hungarian and Russian.** Strings are English in the code. The
  translations go in `ios/Frigate/Localizable.xcstrings` and in
  `android/app/src/main/res/values-nl`, `values-de`, `values-hu` and `values-ru`. German uses "du",
  Hungarian the informal "te", Russian the formal "вы"; all use Frigate's own terms in that language.
- **Only translating?** Use [Weblate](https://hosted.weblate.org/engage/tender-for-frigate/) for the
  Android app; no pull request needed. A new language also has to be switched on in
  `android/app/build.gradle.kts` and `android/app/src/main/res/xml/locales_config.xml`; the
  maintainer does that when enough of it is translated.
- **docs/UX.md.** It covers, among others: a spinner in the control that waits on the server,
  problems at the top of their screen, a Cancel button in every delete confirmation, switches for
  on/off settings, and nothing that flickers or jumps.
- **One subject per pull request.** If it depends on another pull request, or touches the same
  files as one, say so and in which order they go in.
- **Leave build and release files alone** (Xcode project settings, Gradle files, signing,
  `ios/scripts`), unless the change is about them. Ask in an issue first.

## Building and testing

See [Run](README.md#run) in the README.

- **iOS:** test in the iOS Simulator on an iPhone. Check iPad and "My Mac (Mac Catalyst)" when
  the layout differs there, including narrow windows (Split View, Stage Manager, a small Mac
  window).
- **Android:** test in an emulator, or on a device.
- **Against a real Frigate server.** The current release (0.18) at least; also 0.19 when the
  change touches something 0.19 changed.

In the pull request, say what you tested (devices, Frigate version) and what you did not.

## Using an AI coding agent

Most of this app is written with Claude Code, and contributions made the same way are welcome.
CLAUDE.md is picked up by the agent on its own. Two habits catch most of what reviews find:

- Let a separate session, or `/code-review`, review the change against the latest `main` before
  you open the pull request.
- Have the agent run the change in the Simulator and the emulator, and report what it could not
  test.

## License

By contributing you agree that your contribution is licensed under the
[GNU General Public License v3.0](LICENSE), like the rest of Tender.
