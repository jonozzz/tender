# Android test builds

The Android counterpart of TestFlight: a closed test track in Google Play that testers join
through a Google Group, and a script that uploads a build to it.

- **Closed test "Alpha"** (Play Console > Test and release > Closed testing). Its testers are a
  Google Group: anyone who joins the group can opt in with the test link and then gets test
  builds through the Play Store, with updates like any app. Google reviews each test build
  first, usually within hours.
- **Internal testing**, for a short list of Google accounts (at most 100). No review, so a build
  is there within minutes. Handy for trying a build on your own devices first.

**Joining as a tester:** join the Google Group
[tender-for-frigate-testers](https://groups.google.com/g/tender-for-frigate-testers) with the
Google account used in the Play Store, then open
<https://play.google.com/apps/testing/nl.wiebenieuwenhuis.tender> and choose *Become a tester*.
Feedback goes to the GitHub issues.

Testers keep the normal app: a test build replaces the store version on their device. After
leaving the test (from the test link) they keep the test build until a store version with a
higher version code comes out.

## Uploading a build

```bash
android/scripts/play-upload.py --build "What to test, Android changes only"
```

`--build` first makes the signed bundle (`scripts/bundle-release.sh`). `--track internal` sends
it to internal testing instead of Alpha. The text becomes the release notes, at most 500
characters. The script never touches production: promote a tested release in Play Console
(Test and release > the track > Promote release).

The version code is the commit count (`git rev-list --count HEAD`), so every upload needs a new
commit; a version code Play has seen once cannot be uploaded again.

## Setting it up once

Done for Tender on 9 December 2026; kept here for reference.

**1. The testers' Google Group.** At groups.google.com, create a group (for instance
"Tender testers") with *Who can join* set to *Anyone on the web can ask* or *Anyone can join*,
and *Who can view members* set to *Group owners*.

**2. The Alpha track.** Play Console > Tender > Closed testing > Alpha > Manage track > Testers:
choose Google Groups and add the group's address, add a feedback email or URL, and save. The
*Join on the web* link on that page is the link to share with testers.

**3. A service account for the script.** In the Google Cloud console:

1. Pick or create a project, and enable the *Google Play Android Developer API* in it.
2. IAM & Admin > Service accounts > Create service account (no project roles needed).
3. In the service account: Keys > Add key > JSON. Save the file as `~/.play/tender-play.json`
   and keep it out of the repository (`chmod 600`).

**4. Give the service account access to Tender.** Play Console > Users and permissions > Invite
new users: the service account's email address, under App permissions only Tender, with
*Release apps to testing tracks* (and the view permissions it adds). Leave production releases
off, so the key cannot publish to everyone.

**5. Try it** with `--track internal` after adding yourself as an internal tester.
