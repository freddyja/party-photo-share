# Changelog - Party Photo Share HTTPS relay v001 (branch https-relay-v001, Dec 16 2026)

Added
- web/party-photo-share/relay/: upload, state, list, photo, zip, cleanup, status endpoints + relay-lib, .htaccess, data/ guard, relay-config.example.php, README.
- web/party-photo-share/g/index.html (+ .htaccess): HTTPS guest gallery with Share-sheet Save to Photos.
- app relay/RelayStore.kt, relay/RelayUploader.kt: party id, preview-then-full uploader with retry and resume.
- tools/test_relay_php.py (48 checks), tools/browser_check_v001.mjs (20 checks, screenshots), tools/secrets_scan_v001.py.
- deploy/deploy_and_verify_relay_v001.sh + deploy/RELAY-UPDATE-CHECKLIST-v001.md.

Changed
- PhotoShareService: starts/stops the uploader; redirect publishes the HTTPS gallery URL when the relay is live, falls back to the local URL when update.php returns 422.
- QrScreen/AppRoot/AppViewModel: QR uses the HTTPS gallery URL when live; status line for the secure gallery.
- guest_gallery.html v002: iPhone press-and-hold save hint + step through selection; Android per-photo JPG downloads.
- tools/gallery_dom_harness.js + test_guest_gallery.py: iPhone and Android harness modes; navigator.share rule now per page (banned on the local HTTP page, required on the HTTPS gallery).
- App version 0.3.0 (versionCode 3).

Unchanged on purpose: server index.php, update.php, lib.php, config.php.
