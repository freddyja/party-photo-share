# Party Photo Share relay update checklist v001

Use with deploy/deploy_and_verify_relay_v001.sh. Every step must pass before the next one.

1. Read the newest MEMORY_*.md (Drive Memory Layer). Stop if anything conflicts.
2. Work in a new copy and branch (never edit the research clone). Bump versions: file headers, app versionCode/versionName.
3. Never overwrite on IONOS. A changed relay ships as NEW folders (relay-v002/, g-v002/) and the app's relay base points at them.
   index.php, update.php, config.php, lib.php in /party-photo-share/ are never replaced.
4. Run locally:
   - python3 tools/test_guest_gallery.py (local gallery + HTTPS gallery static/DOM checks)
   - PHP=... python3 tools/test_relay_php.py (endpoint tests on php -S)
   - NODE_PATH=... PHP=... node tools/browser_check_v001.mjs local <dir> (390 px screenshots)
   - PPS_TOKEN_FILE=... python3 tools/secrets_scan_v001.py web app/src tools <zips> <apk> (0 hits)
5. Build the APK (gradle assembleDebug, JDK 17, SDK 34) or let GitHub Actions build it after Claude Bridge pushes.
6. Deploy: deploy/deploy_and_verify_relay_v001.sh. It lists the remote folder first and aborts if relay/ exists.
   If box SFTP fails (box egress closes port 22), stop and report.
7. Verify live: status.php configured=true, g/ 200, data/ and relay-lib.php 403/404, live round trip + cleanup of the test party.
8. Entry URL: /party-photo-share/ only forwards to http://<LAN IP>/ targets (update.php v001 returns 422 for https).
   Forwarding it to the HTTPS gallery needs a NEW server-side redirect version approved by Freddy; the app already
   tries the HTTPS URL first and falls back to the local URL on 422.
9. Deliverables (versioned) to /home/box/shared/docu-cabinet/party-photo-share/ and Drive App Designer > Files (new files only).
10. Push via Claude Bridge only after Freddy's go; send Docu Cabinet a copy notice for every new file.
