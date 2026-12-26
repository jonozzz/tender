# UX rules

Rules for every screen in Tender, on iPhone, iPad and Mac, and in the Android app (adapted to
Material 3 where the platform differs). They come from feedback on earlier builds; when a new
screen breaks one, it is a bug.

## Follow Frigate

- When Frigate's web UI does something a certain way, the app does it the same way: the same
  names (Live, Review, Explore), the same flows, the same capitalisation of labels.
- Cameras and zones go by the friendly name from Frigate's config, written as the user wrote it
  (no lowercasing); without one, the name tidied up. Zones that share a name in a filter get their
  camera behind it: "Front door (Doorbell)".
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
- A phone shows review items as a list; a button beside the title switches to pictures two per row,
  and the choice is remembered. Filters and what a tap does stay the same. Where a text button no
  longer fits beside the title it becomes an icon.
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
  never switch cameras. While PTZ is open on a camera's live view the keys follow Frigate's web
  view: the arrows pan and tilt, + and - zoom (with Shift they focus), 1 to 9 go to the presets,
  and Esc closes PTZ. On iOS these keys are listed in the View menu (Mac menu bar, the iPad's
  Command-hold list). Keys only act on the screen in front, not on one under a pushed screen or
  a sheet, and never while text is being typed in a field.
- What should stay put stays put: when a list under a video scrolls, the video does not move.
- A menu or panel the user opened does not hide by itself.
- Nothing flickers: no menus that redraw while a video plays, no header that flashes when you
  switch pages. A menu never reads the player's clock in its body (it is then rebuilt on every
  frame and shakes); wrap it in `Stable` with a key that changes only when its items change.
- Nothing jumps: a row or bar does not appear and disappear with what plays (an event starting
  or ending). What is only there sometimes sits on the picture, such as Playback's event seek line.
- Content that scrolls runs to the bottom of the screen, under the floating tab bar, and on
  iOS 26 shrinks the tab bar while scrolling down, also in custom timelines that scroll by drag.
  It comes back at the top of the list or on a tap, as the system does it; a scroll up halfway
  does not bring it back.
- Full screen on a phone in portrait turns to landscape; leaving full screen returns to portrait.
  A picture taller than wide (a doorbell) fills the upright screen instead and the phone is not
  turned. Turning the phone by hand still works, and going on to a wide camera turns the screen.

## Arranging by hand

- Dragging has its own mode with its own title, a line that says what to do, and Done (`ArrangeGrid`,
  Live's cameras). Everything that is not being arranged leaves the screen, and nothing plays.
- What is dragged stays under the finger and floats above the rest; a dashed place shows where it
  lands, and the others make room at once. It lands nearest to where it is, without gaps where
  that is possible.
- A finger holds for a moment before it picks something up, so a swipe still scrolls; the pointer
  picks it up at once. Held near an edge, the page scrolls along.
- No banner or bar may appear while something is being dragged: it moves the grid under the finger.
- An arrangement changes nothing in Frigate and needs no admin rights: it is kept on the device.
  Reset (with a confirmation) is only there when something was arranged. Saving a new order in
  Frigate itself goes before an older one on the device.
- Dragging is never the only way: VoiceOver and TalkBack get the same moves and sizes as actions.

## Video

- Playback starts by itself; a paused video looks paused, not stuck or loading.
- Tapping a moment or object in a timeline jumps exactly there, and scrubbing shows the same
  moment the video then plays.
- On a timeline every object in an event has its own icon where it came into view, also when
  Frigate joined several into one event; the tinted band shows the whole event. Icons that would
  overlap are left out until zoomed in. Time labels less than a minute apart show seconds.
- Choices about the video itself (the stream in live view, the quality in playback) sit in the
  same place on every screen: in full screen at the top right of the picture, otherwise in the
  controls row's ⋯ menu. A choice that is a different thing gets its own icon (layers for the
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

## Video controls

Every video screen (Live, Playback, an event, an export, motion review) uses the same controls,
so a change to one is checked on all of them.

- Outside full screen the buttons sit in one compact row under the video, never on the picture.
  Icons only, no labels under them (the name goes in the accessibility label and the Mac's
  tooltip). Playback order: sound, back 10 s, play/pause (the one filled accent circle),
  forward 10 s, speed, ⋯. The row is the same height on every screen.
- On the picture stay only what describes it: the time chip and the object icons at the top left.
- PTZ never covers the middle of the picture: on a phone held upright it opens under the video,
  everywhere else (landscape, full screen, tablets, the Mac) in the picture's bottom left corner.
  Pan and tilt is one round pad: hold it, and slide around it to change direction. Letting go,
  closing PTZ or leaving the app always stops the camera.
- A seek line that is always there (an event, an export) is a row in the controls card, above the
  buttons: the bar across the full width, and under it the position and the length at the right
  ("0:05 / 0:20") and, for an event, the time of day at the left. In Playback the event's seek line comes and goes with
  the event, so it is a thin line on the picture's bottom edge instead, with its knob fully visible
  above the controls row.
- The ⋯ menu stays short: Full screen, Quality, Save (a submenu with every export and save
  option) and Motion search. Long groups go in a submenu, never as a long flat list.
- Full screen looks the same on every video screen (one shared overlay): leave full screen at the
  top left, once only; the title and the video's choices along the top; at the bottom one compact
  row of the same icons on a gradient from clear to dark, with the seek line or timeline under it.
  No cards or boxes, no buttons stretched across the width, no column of buttons at the side.
  The overlay hides after 4 seconds of playback and a tap brings it back.
  On an upright phone (an upright picture) the time, chips and objects get a second line under the
  title, and Playback's other cameras a line above the buttons.
- An upright picture on a phone page gets a taller box than 16:9, but never so tall that the
  controls under it leave the screen.
- The screen stays on while a video screen is open, playing or paused. There is no setting for it.
- Check a change to the controls on iPhone portrait and landscape, iPad and Mac, on each video
  screen, before calling it done.

## Text

- Every string is written in English in the code and translated into Dutch, German, Hungarian and
  Russian (`Localizable.xcstrings`; `res/values-nl`, `res/values-de`, `res/values-hu` and
  `res/values-ru`). Use Frigate's words for Frigate's features; German uses "du", Hungarian the
  informal "te", Russian the formal "вы".

## Before building something new

- Show mockups first for new screens and bigger changes, for iPhone (portrait and landscape),
  iPad and Mac where they differ.
- Test in the iOS Simulator and check the screen on iPhone width, iPad and Mac.
