#!/usr/bin/env python3
"""Uploads the release bundle to a Google Play test track, as testflight.sh does for iOS.

Usage: scripts/play-upload.py [--build] [--track alpha|internal] "<what to test>"

--build      first builds the signed bundle with scripts/bundle-release.sh
--track      alpha (default): the closed test "Gesloten test - Alpha", whose testers are a
             Google Group; Google reviews the build before testers get it.
             internal: internal testing, no review, for a short list of Google accounts.

The text becomes the release notes ("What's new") in English, at most 500 characters, and should
only name Android changes. Production is not reachable from this script: promote a tested release
in Play Console.

Uses a Google Cloud service account with the Google Play Android Developer API, whose JSON key is
in ~/.play/tender-play.json (or $PLAY_KEY), and which has "Release to testing tracks" for Tender in
Play Console (Users and permissions). See docs/android-testing.md.
"""
import base64, json, os, subprocess, sys, tempfile, time, urllib.error, urllib.parse, urllib.request

PACKAGE = "nl.wiebenieuwenhuis.tender"
TRACKS = ("alpha", "internal")
KEY = os.environ.get("PLAY_KEY", os.path.expanduser("~/.play/tender-play.json"))
HERE = os.path.dirname(os.path.abspath(__file__))
AAB = os.path.join(HERE, "..", "app", "build", "outputs", "bundle", "release", "app-release.aab")
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PACKAGE}"


def b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def token() -> str:
    key = json.load(open(KEY))
    now = int(time.time())
    header = b64(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
    claims = b64(json.dumps({"iss": key["client_email"], "scope": "https://www.googleapis.com/auth/androidpublisher",
                             "aud": key["token_uri"], "iat": now, "exp": now + 3000}).encode())
    # openssl signs from a file; keep the private key in a file only this user can read, and only briefly.
    with tempfile.NamedTemporaryFile("w", suffix=".pem", delete=True) as pem:
        os.chmod(pem.name, 0o600)
        pem.write(key["private_key"]); pem.flush()
        signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", pem.name],
                                   input=f"{header}.{claims}".encode(), capture_output=True, check=True).stdout
    assertion = f"{header}.{claims}.{b64(signature)}"
    body = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                                   "assertion": assertion}).encode()
    with urllib.request.urlopen(urllib.request.Request(key["token_uri"], data=body)) as res:
        return json.load(res)["access_token"]


def call(method: str, url: str, access: str, body=None, data: bytes = None, content_type="application/json"):
    payload = data if data is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(url, data=payload, method=method,
                                 headers={"Authorization": f"Bearer {access}", "Content-Type": content_type})
    try:
        with urllib.request.urlopen(req, timeout=600) as res:
            text = res.read()
            return json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        sys.exit(f"{method} {url.split(PACKAGE)[-1]} failed ({e.code}): {e.read().decode()[:800]}")


def main():
    args = sys.argv[1:]
    track = "alpha"
    if "--track" in args:
        i = args.index("--track"); track = args[i + 1]; del args[i:i + 2]
    build = "--build" in args
    args = [a for a in args if a != "--build"]
    if track not in TRACKS:
        sys.exit(f"--track must be one of {', '.join(TRACKS)}; production goes through Play Console.")
    if len(args) != 1 or not args[0].strip():
        sys.exit(__doc__)
    notes = args[0].strip()
    if len(notes) > 500:
        sys.exit(f"The notes are {len(notes)} characters; Play allows 500.")
    if not os.path.exists(KEY):
        sys.exit(f"No service account key at {KEY}. See docs/android-testing.md.")
    if build:
        subprocess.run([os.path.join(HERE, "bundle-release.sh")], check=True)

    access = token()
    edit = call("POST", f"{API}/edits", access, body={})["id"]
    with open(AAB, "rb") as f:
        bundle = call("POST", f"{UPLOAD}/edits/{edit}/bundles?uploadType=media", access,
                      data=f.read(), content_type="application/octet-stream")
    code = bundle["versionCode"]
    print(f"Uploaded bundle, version code {code}")
    call("PUT", f"{API}/edits/{edit}/tracks/{track}", access, body={
        "track": track,
        "releases": [{"versionCodes": [str(code)], "status": "completed",
                      "releaseNotes": [{"language": "en-US", "text": notes}]}]})
    call("POST", f"{API}/edits/{edit}:commit", access)
    where = "internal testing" if track == "internal" else "the closed test (Alpha), sent for review"
    print(f"Version code {code} is on {where}.")


if __name__ == "__main__":
    main()
