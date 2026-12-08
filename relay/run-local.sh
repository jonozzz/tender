#!/bin/bash
# Runs the relay on this Mac with a temporary public https address (Cloudflare quick tunnel),
# for testing. Frigate only sends to a public https address on port 443.
#
#   APNS_KEY_ID=XXXXXXXXXX ./relay/run-local.sh
#
# The key is read from ~/.appstoreconnect/private_keys/AuthKey_<id>.p8 unless APNS_KEY_PATH is set.
# For a debug build, point the app's relay address (PushManager) at the https://….trycloudflare.com
# address it prints.
set -euo pipefail
cd "$(dirname "$0")"
: "${APNS_KEY_ID:?Set APNS_KEY_ID to the id of the APNs key}"
export APNS_KEY_ID
export APNS_KEY_PATH="${APNS_KEY_PATH:-$HOME/.appstoreconnect/private_keys/AuthKey_$APNS_KEY_ID.p8}"
export PORT="${PORT:-8790}"
command -v cloudflared >/dev/null || { echo "Needs cloudflared: brew install cloudflared"; exit 1; }

node server.mjs &
RELAY=$!
trap 'kill 0' EXIT
cloudflared tunnel --no-autoupdate --url "http://127.0.0.1:$PORT" 2>&1 | grep --line-buffered -oE "https://[a-z0-9-]+\.trycloudflare\.com" | sed -u "s/^/Relay address: /" &
wait $RELAY
