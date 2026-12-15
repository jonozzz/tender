# Tender for Frigate

Two native apps for Frigate NVR in one repo:

- `ios/`: SwiftUI app for iOS, iPadOS and Mac Catalyst (`ios/Frigate.xcodeproj`, scheme `Frigate`).
  Strings in English, with Dutch, German, Hungarian and Russian translations in `ios/Frigate/Localizable.xcstrings`. Release scripts in
  `ios/scripts/`.
- `android/`: Kotlin and Jetpack Compose port of the iOS app; see
  [android/docs/PORTING.md](android/docs/PORTING.md). Strings in `res/values`, Dutch in
  `res/values-nl`, German in `res/values-de`, Hungarian in `res/values-hu`, Russian in `res/values-ru`.

Keep the apps at the same level: a feature or fix in one belongs in the other too, unless the
platform does not allow it.

- Before building or changing UI, read [docs/UX.md](docs/UX.md) and follow it (on Android,
  adapted to Material 3).
- Follow Frigate's web UI (source in `../frigate`) for names, flows and API use.
- `scripts/lucide-icons.py` writes the camera group icons for both apps.
- Work for a GitHub issue names it in the commit message, e.g. "Keyboard shortcuts in playback
  (#19)", so the commit shows up on the issue. No "Fixes #19" or "Closes #19": the issue stays
  open until the user closes it.
- Every new string gets its Dutch, German, Hungarian and Russian translation in both apps. German uses "du"
  and Frigate's own German terms (Live, Überprüfen, Erkunden, Alarme, Erkennungen). Hungarian
  uses the informal "te" and Frigate's own Hungarian terms (Élő, Áttekintés, Felfedezés,
  Riasztások, Észlelések). Russian uses the formal "вы" and the terms of the Russian Android
  strings (Эфир, Обзор, Поиск, Тревоги, Обнаружения), with plurals in one, few, many and other.
