# Changelog - Party Photo Share HTTPS relay deploy + redirect v002 (Dec 16 2026)

Freddy approved at 4:21 PM ET (chat tap): deploy from FreddyWorkPC; replace the live /party-photo-share/ redirect so it forwards to the secure gallery, with backups.

Deployed to IONOS computingmadeeasy.org /party-photo-share/ via psftp on FreddyWorkPC:
- Added relay/ (upload, state, list, photo, zip, cleanup, status, relay-lib, .htaccess, data/ guard) and g/ (HTTPS gallery).
- Added lib-v002.php: v001 helpers plus pps_parse_target_v002 / pps_read_target_v002. Accepts the local http://<LAN IP>:<port>/ target or exactly https://computingmadeeasy.org/party-photo-share/g/?p=<32 hex>.
- Replaced index.php with redirect v002 (same info page when idle; 302 to the stored target otherwise).
- Replaced update.php with redirect v002 (same token check, same JSON, accepts both target kinds).
- Backups kept on the server: index-backup-20261216.php, update-backup-20261216.php. Box copies also include lib-backup-20261216.php. lib.php v001 is unchanged on the server.
- The backup files are .php, so requesting them runs them (the old info page / 405) instead of showing source.

Added tools/test_redirect_v002.py (9 checks).
