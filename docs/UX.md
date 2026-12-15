# UX rules

Rules for every screen in Tender, on iPhone, iPad and Mac, and in the Android app (adapted to
Material 3 where the platform differs). They come from feedback on earlier builds; when a new
screen breaks one, it is a bug.

## Follow Frigate

- When Frigate's web UI does something a certain way, the app does it the same way: the same
  names (Live, Review, Explore), the same flows, the same capitalisation of labels.
- Features that do not work reliably are left out, not shipped half-working (as with 4× playback).
- Hide what does not apply: no plate search without plates, no talk or PTZ on a camera that is
  offline, no user management when Frigate runs without authentication.
- Roles as in Frigate: what its web UI shows only to admins (switching cameras and masks,
  deleting reviews, renaming and deleting exports, cases) the app hides from viewers, or shows
  disabled where they still need to see the state. Use `ServerConnection.isAdmin`.

## Waiting on the server

- Every change that waits for Frigate shows a spinner in the control that started it (the
  button, row, chip or tile) and disables that control until Frigate answers. A spinner somewhere
  else on screen is not enough. Only when the control is gone (a long-press menu) does the
  progress pill at the top show it.
- What changed shows at once and stays: a deleted item disappears and does not come back on
  the next refresh; badges and counters change together with the list.
- Problems show at the top of the screen they belong to (for example a banner in Live), only
  while something is wrong. No messages in a corner; nothing when all is well.
- A list that fails to load says so, with Try again. A failure never looks like an empty result
  ("No activity today"), and a slow answer is retried instead of leaving a spinner turning.
- Numbers that keep changing (MB/s, timers) use monospaced digits, so the text does not jump.

## Dialogs and sheets

- A delete or remove confirmation always has a Cancel button next to the red action. Use
  `.alert` with `Button("Cancel", role: .cancel)`, as the rest of the app does.
- Destructive items in menus (Delete, Undo, Remove) have a red icon and red text
  (`DestructiveMenuLabel`).
- Every sheet can be closed: Cancel works, and other buttons that finish the task close it too.
- On the Mac a sheet is as large as its content (`fittedSheet`), not a stretched iOS dialog.
  Asking for one line of text uses `textPrompt`, which draws a small sheet on the Mac.
- No stray padding or empty space under a sheet's content.

## Forms

- On the Mac, Tab and Shift-Tab move to the next and previous field
  (`TabBetweenFields.swift`). Return confirms, Esc cancels.
- The field being typed in shows an accent edge and label (`FocusRow`).
- On/off settings are switches, never radio buttons or checkboxes, with the label on the left
  and the switch on the right (`RowSwitchStyle`).
  In a sheet the Mac does not inherit the app-wide style and draws checkboxes: give the sheet
  `.toggleStyle(RowSwitchStyle())` itself. Rows, fields and cards in a sheet fill its width
  (`.frame(maxWidth: .infinity)`); on the Mac they otherwise shrink to their content.
- A choice from a short list is a row with an up/down chevron that opens a menu. On the Mac
  the menu holds plain buttons with a checkmark; a `Picker` inside a `Menu` becomes a submenu
  there.
- Password fields can show the password.
- Input is forgiving: a server address without `http://` or a port still works, and a wrong
  address fails quickly instead of hanging.
- Passwords in addresses and logs are hidden (`••••`), also while editing; the original comes
  back when the hidden part is left as it is.

## Buttons and consistency

- The same kind of action looks the same everywhere: the same style, height and corner radius.
  Buttons side by side are equally wide and equally tall.
- Pushed screens use `ScreenTitle(showsBack: true)`, so the back button looks and sits the same
  on every screen. Video screens with their own bar use `BackButtonLabel`, the same arrow. On iOS 26 and later
  the back button and the top bar's icon buttons (`HeaderIconLabel`) are round glass buttons, like
  the system's Done and Cancel. Text buttons in a top bar (Mark all reviewed, Select, Save) are
  glass capsules (`HeaderTextLabel`).
- Bar buttons have white text. Only the button that completes a sheet or screen (Done, Save, Add)
  is filled with the accent colour: `confirmingBarButton()` in a toolbar, `HeaderTextLabel(prominent:)`
  in a custom bar. Cancel and Close use `plainBarButton()`.
- Prefer an icon over a word where the icon is clear (sorting, objects in a picture). Object
  icons sit at the top left of a picture, everywhere.
- Text in bars, buttons and chips never wraps: short labels, `lineLimit(1)`, `fixedSize()`.
  Check it at iPhone width in Dutch, German, Hungarian and Russian, which are longer than English.
- Spacing is the same everywhere: the same space above a title, between sections and around
  cards. Videos and pictures have rounded corners, like cards.
- Lists that scroll sideways run to the edge of the screen, not to the edge of the padding.
- With more than one server, everything that belongs to a server says which one.
- A switched-off state (a camera, detection, recording) is clearly visible, not only in a menu.

## iPhone, iPad and Mac

- iPhone: no sidebar. Side lists (such as the events next to a video) open as an overlay from
  a button, not by default.
- iPad and Mac: use the room. Use grids and side panels instead of one stretched column, and
  give every page the same maximum readable width (`readableWidth`).
- Mac: controls are large enough to click. Video controls appear when the pointer moves over
  the video (on touch: when you tap it). Full screen fills the screen, not only the
  window. Timelines scroll with two fingers on the trackpad or with a mouse wheel; scrolling
  across a timeline, or with ⌘ or Ctrl held (Frigate's Ctrl-scroll), changes its scale. A mouse
  wheel over a video zooms it around the pointer, as in Frigate; on a trackpad you pinch to zoom
  and swipe with two fingers to pan.
- Keyboard (Mac, iPad and Android with a keyboard): Esc goes back on every screen, as Back
  does: it closes a sheet, menu or dialog, leaves full screen or a panel, or else goes to the
  screen before. On a first screen it does nothing (on Android it does not leave the app).
  On a camera's live view the left and right arrows open the previous and next camera in Live's
  order (the group shown there), in place of the current one, so Back still returns to Live.
  In playback (recordings, an event, an export) the keys follow Frigate's player: left and right
  go back and forward 10 seconds, down and up 1 second, Space plays and pauses, M turns the sound
  off and on. There the arrows
  never switch cameras. On iOS these keys are listed in the View menu (Mac menu bar, the iPad's
  Command-hold list). Keys only act on the screen in front, not on one under a pushed screen or
  a sheet, and never while text is being typed in a field.
- What should stay put stays put: when a list under a video scrolls, the video does not move.
- A menu or panel the user opened does not hide by itself.
- Nothing flickers: no menus that redraw while a video plays, no header that flashes when you
  switch pages.
- Full screen on an iPhone in portrait turns to landscape; leaving full screen returns to portrait.

## Video

- Playback starts by itself; a paused video looks paused, not stuck or loading.
- Tapping a moment or object in a timeline jumps exactly there, and scrubbing shows the same
  moment the video then plays.
- Choices about the video itself sit at its top right, the same place on every screen: the
  stream in live view, the quality in playback. Picture in picture sits at the bottom right, clear
  of the playback controls. A choice that is a different thing gets its own icon (layers for the
  stream, HQ for the quality, as in Frigate).
- Recordings play without sound until the sound button next to the speed turns it on, as in
  Frigate's player. The choice holds for every recording after it (playback, events, exports);
  live view keeps its own.
- Music or a podcast from another app keeps playing while the app shows video without sound
  (tiles, recent alerts, muted cameras and recordings). Only turning a camera's or recording's
  sound on pauses it; turning the sound off or leaving the camera lets it carry on.
- Video and everything drawn on it (chips, buttons, overlays, full-screen players) stays dark in
  the light look too: `.onPicture()` on iOS. Every other colour comes from the theme, with a light
  and a dark value; the app starts dark.

## Text

- Every string is written in English in the code and translated into Dutch, German, Hungarian and
  Russian (`Localizable.xcstrings`; `res/values-nl`, `res/values-de`, `res/values-hu` and
  `res/values-ru`). Use Frigate's words for Frigate's features; German uses "du", Hungarian the
  informal "te", Russian the formal "вы".

## Before building something new

- Show mockups first for new screens and bigger changes, for iPhone (portrait and landscape),
  iPad and Mac where they differ.
- Test in the iOS Simulator and check the screen on iPhone width, iPad and Mac.
