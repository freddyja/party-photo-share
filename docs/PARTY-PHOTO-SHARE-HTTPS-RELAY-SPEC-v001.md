# Party Photo Share HTTPS relay + secure gallery spec v001 (Dec 16 2026)

Approved by Freddy on a live call, Dec 16 2026 3:57 PM ET. Updated 4:09 PM ET: no press-and-hold hint on the HTTPS gallery; Share sheet is the iPhone path; Android multi-select = separate JPGs; entry URL should be /party-photo-share/.

## Goal
Guests save party photos straight to Photos (camera roll) on iPhone and Android. That needs HTTPS (Web Share API with files), so photos are relayed to computingmadeeasy.org, which already has SSL.

## Flow
1. Host taps Start Sharing. The app makes a party id (32 hex, random, reused up to 12 h) and opens the party on the relay (state.php, X-Sync-Token = the existing redirect token).
2. RelayUploader pushes every photo of the shared folder: 640 px JPEG previews first (newest first), then full-size originals (JPEG/PNG/WebP as-is, others re-encoded to JPEG 92). Per-photo exponential backoff, 6 attempts; 15 s backoff when offline; resumes from the relay's "have" list.
3. When the relay is live, the QR code points to https://computingmadeeasy.org/party-photo-share/g/?p=<party>. The app also tries to publish that URL through update.php; the live update.php only accepts http://<LAN IP>:<port>/ (returns 422 invalid_target, verified Dec 16 4:11 PM ET), so the app falls back to publishing the local URL there.
4. No internet: QR and redirect stay on the local http://<phone-ip>:8080/ gallery (offline fallback).

## Server (new paths only; index.php / update.php / config.php / lib.php untouched)
| Endpoint | Method | Purpose |
|---|---|---|
| relay/upload.php?p=&f=&id=&v=preview\|full | POST raw image, token | store preview (JPEG ≤1.5 MB) / full (JPEG/PNG/WebP ≤25 MB) |
| relay/state.php | POST JSON, token | open (create/switch folder, returns have), end, remove (hide) |
| relay/list.php?p= | GET | live JSON, same shape as the phone's /api/photos (+ended, hasFull, downloadUrl) |
| relay/photo.php?p=&f=&id=&v=[&dl=1] | GET/HEAD | inline image, real MIME, ETag/304, nosniff; dl=1 = attachment |
| relay/zip.php?p=&ids= | GET | desktop ZIP (stored, streamed, ≤200 photos) |
| relay/cleanup.php | CLI or POST token | delete party folders idle > retention_days (default 7) or one named party |
| relay/status.php | GET | health JSON, no secrets |
| g/index.html | GET | HTTPS guest gallery |

Security: token reused from ../config.php with hash_equals; 10 bad tokens / 10 min per IP = 429 lockout; ids validated by strict regex (no traversal); magic-byte + getimagesize validation; Content-Type must be image/* or octet-stream; size caps; 3000 photos per party; rate limits (list 240/min, photo 3000/min, upload 1200/10 min, zip 30/10 min per IP); storage in relay/data/ denied by .htaccess, no listing, noindex everywhere; CSP on the gallery. Party id (128-bit) is the gallery's access key.

Cleanup schedule: lightweight trigger. list.php, upload.php and state.php run cleanup at most once every 6 h (flock + stamp file). Optional IONOS cron: php relay/cleanup.php --days=7. Cleanup deletes only data/parties/<32 hex> folders, never follows symlinks, checks realpath.

## HTTPS gallery
Same look as guest_gallery.html (live 4 s refresh, New badges, banner, selection, viewer, folder-switch reset).
Save: iPhone/Android with Share → "Save to Photos" (navigator.share({files}) after canShare; full files prefetched on select/preview; if the browser needs a fresh tap after download, it says "tap Save to Photos again"). Android without Share → one JPG download per photo. Old iOS without file share → opens full size. Desktop → single file, ZIP for 2+.

## Local gallery (offline fallback, v002)
iPhone: Save to Photos opens the full photo with "Press and hold, then tap Save to Photos", stepping through the selected photos. Android: each JPG downloads separately (no ZIP). Desktop: unchanged (ZIP for 2+).
