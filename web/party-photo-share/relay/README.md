# Party Photo Share HTTPS relay v001

New paths only, added beside the existing redirect (index.php / update.php are untouched):

- relay/upload.php   POST raw JPEG/PNG/WebP from the party phone (X-Sync-Token = the redirect token in ../config.php)
- relay/state.php    POST JSON open / end / remove for a party (token)
- relay/list.php     GET ?p=<party> live JSON for the gallery
- relay/photo.php    GET ?p=&f=&id=&v=preview|full[&dl=1] inline image, real MIME type
- relay/zip.php      GET ?p=&ids= desktop ZIP
- relay/cleanup.php  CLI or POST (token): deletes party folders idle > retention_days (default 7)
- relay/status.php   GET health JSON, no secrets
- g/index.html       HTTPS guest gallery: https://computingmadeeasy.org/party-photo-share/g/?p=<party>

Storage: relay/data/ (denied by .htaccess, no listing). Cleanup runs automatically at most every 6 h
from list/upload/state requests; it can also be run from an IONOS cron: php relay/cleanup.php
