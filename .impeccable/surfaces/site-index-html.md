---
version: 1
slug: "site-index-html"
primary_target: "site/index.html"
related_targets: []
---

# Landing page (site/index.html)

Scope: the public landing page on GitHub Pages. Mode: Persuade.
Audience: Frigate NVR users (install the app) and developers (find the source on GitHub).
Action: App Store and Google Play first; TestFlight and the APK on GitHub releases second; GitHub repo for contributors.
Proof: real screenshots from docs/screenshots (no people, no host names), the README feature table, PRIVACY.md.
Constraints: English only; no mention of the AI agent; no price, download numbers or testimonials; always state independence from Frigate; static HTML/CSS, no build step.

## Direction contract

THESIS: Frigate, native on every screen. The category standard played straight: a clean dark app page whose screenshots do the persuading. It refuses gradient glow, glass and stock icon-card grids.

OWN-WORLD: near-black ground (#0b0d10) with one lifted surface tone, cool off-white text, secondary text tinted from the ground; one accent, the blue of the icon's iris, for primary actions and links; brass from the porthole only in the icon itself. Figtree for everything. Hairline dividers, 12px radii, real device screenshots in thin bezels.

STORY: The visitor sees in one screen that this is a native Frigate app for every device, with the store buttons right there; scrolling shows each part working on real screens (live, review and motion, playback, explore, notifications, Android TV), then the full feature list, why their data stays theirs, and that it is open source.

FIRST VIEWPORT: Header with icon, name, Features, Android TV, Privacy, GitHub. Left: the headline at ~64px, one paragraph, App Store and Google Play buttons, a small line with TestFlight, APK and "not affiliated". Right: the Android TV camera wall screenshot with an iPhone Live screenshot overlapping its lower left. A platform strip below the fold line.

FORM: category standard (canon), seed:2fed59f103384a2f. Craft bar: Home Assistant's and Immich's sites.

Signature interaction: the hero devices settle in once on load (fade and short rise, already visible without JS); feature screenshots switch between iPhone, Android and TV per section where we have them.

FINISH: unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance
