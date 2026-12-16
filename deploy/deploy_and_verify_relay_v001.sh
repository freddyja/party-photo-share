#!/bin/bash
# Party Photo Share HTTPS relay - reusable deploy-and-verify script v001.
# Adds NEW paths only (party-photo-share/relay/ and party-photo-share/g/) on IONOS computingmadeeasy.org.
# Never overwrites: aborts if relay/ is already deployed. index.php / update.php are never touched.
#
# Usage:  deploy/deploy_and_verify_relay_v001.sh [--verify-only]
# Env:    CME_IONOS_SFTP_PASSWORD (required for upload; fed through SSH_ASKPASS, never written to disk)
#         PPS_TOKEN_FILE  (default /home/box/secrets/party-photo-share-sync-token.txt) for the live round trip
#         PHP, NODE_PATH  (php binary; node_modules containing playwright-core)
set -uo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
HOST=home474603910.1and1-data.host
SFTP_USER=u73734369
REMOTE=/clickandbuilds/ComputingMadeEasy/party-photo-share
LIVE=https://computingmadeeasy.org/party-photo-share/
PPS_TOKEN_FILE="${PPS_TOKEN_FILE:-/home/box/secrets/party-photo-share-sync-token.txt}"
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
LOG="$HERE/deploy/deploy-log-$(date +%Y%m%d-%H%M%S).txt"
say() { echo "$*" | tee -a "$LOG"; }
die() { say "ABORT: $*"; exit 1; }

sftp_batch() {  # $1 = batch file
  printf '#!/bin/sh\nprintf "%%s\\n" "$CME_IONOS_SFTP_PASSWORD"\n' > "$WORK/askpass.sh"
  chmod 700 "$WORK/askpass.sh"
  SSH_ASKPASS="$WORK/askpass.sh" SSH_ASKPASS_REQUIRE=force DISPLAY=none \
    timeout 120 setsid -w sftp -o StrictHostKeyChecking=accept-new -o UserKnownHostsFile="$HERE/deploy/known_hosts" \
    -o PreferredAuthentications=password,keyboard-interactive -o PubkeyAuthentication=no -o ConnectTimeout=20 \
    -b "$1" "$SFTP_USER@$HOST"
}

if [ "${1:-}" != "--verify-only" ]; then
  say "== 1. Tests and secrets scan"
  ( cd "$HERE" && python3 tools/test_guest_gallery.py >"$WORK/t1" 2>&1 ) || { cat "$WORK/t1"; die "gallery tests failed"; }
  ( cd "$HERE" && python3 tools/test_relay_php.py >"$WORK/t2" 2>&1 ) || { cat "$WORK/t2"; die "PHP relay tests failed"; }
  ( cd "$HERE" && node tools/browser_check_v001.mjs local "$WORK/screens" >"$WORK/t3" 2>&1 ) || { cat "$WORK/t3"; die "local browser check failed"; }
  ( cd "$HERE" && PPS_TOKEN_FILE="$PPS_TOKEN_FILE" python3 tools/secrets_scan_v001.py web >"$WORK/t4" 2>&1 ) || { cat "$WORK/t4"; die "secrets scan hit"; }
  tail -q -n1 "$WORK/t1" "$WORK/t2" "$WORK/t3" "$WORK/t4" | tee -a "$LOG"

  say "== 2. List remote folder (no-overwrite guard)"
  printf 'cd %s\nls -1a\n-ls -1a relay\n' "$REMOTE" > "$WORK/ls.batch"
  sftp_batch "$WORK/ls.batch" > "$WORK/remote.txt" 2>&1 || { tee -a "$LOG" < "$WORK/remote.txt"; die "SFTP connection failed (box egress to port 22 has failed before). Nothing uploaded."; }
  cat "$WORK/remote.txt" >> "$LOG"
  grep -q 'update.php' "$WORK/remote.txt" || die "update.php not found in $REMOTE - wrong folder?"
  grep -q 'status.php' "$WORK/remote.txt" && die "relay/ already deployed. Never overwrite: ship relay-v002/ + g-v002/ for the next version."

  say "== 3. Upload new paths only"
  ( cd "$HERE/web/party-photo-share" && find relay g -type f ! -name relay-config.php | sort ) > "$WORK/files.txt"
  {
    echo "cd $REMOTE"
    echo "-mkdir relay"; echo "-mkdir relay/data"; echo "-mkdir g"
    while read -r f; do echo "put \"$HERE/web/party-photo-share/$f\" \"$f\""; done < "$WORK/files.txt"
    echo "ls -la relay"; echo "ls -la g"
  } > "$WORK/put.batch"
  sftp_batch "$WORK/put.batch" >> "$LOG" 2>&1 || die "upload failed - see $LOG"
fi

say "== 4. Live HTTPS checks"
code() { curl -s -o /dev/null -m 20 -w '%{http_code}' "$1"; }
st=$(curl -s -m 20 "${LIVE}relay/status.php"); say "status.php: $st"
echo "$st" | grep -q '"configured":true' || die "relay not configured (../config.php token missing?)"
[ "$(code "${LIVE}g/")" = 200 ] || die "gallery not 200"
for p in relay/data/ relay/relay-lib.php relay/data/parties/; do c=$(code "${LIVE}$p"); say "$p -> $c (expect 403/404)"; [[ "$c" = 403 || "$c" = 404 ]] || die "$p is reachable"; done
say "root redirect: $(curl -s -o /dev/null -m 20 -w '%{http_code} -> %{redirect_url}' "$LIVE")"

say "== 5. Live round trip in headless Chrome (upload -> list -> gallery -> cleanup)"
( cd "$HERE" && PPS_TOKEN_FILE="$PPS_TOKEN_FILE" node tools/browser_check_v001.mjs live "$HERE/deploy/live-screens" "$LIVE" ) 2>&1 | tee -a "$LOG"
rc=${PIPESTATUS[0]}
[ "$rc" = 0 ] && say "DEPLOY_VERIFY_OK  gallery: ${LIVE}g/?p=<party>" || die "live browser check failed"
