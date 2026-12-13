# Party Photo Share (v002 - app 0.2.0)

Freddy's personal Android party photo-sharing app. The phone runs a small local web server
that shares one gallery folder over the current Wi-Fi or the phone's own hotspot. Guests scan
a QR code, see photos appear live, tap the ones they want, and download only those.

Personal app: English only, no language picker, share, install or auto-update buttons.

## Build
- Android Studio (Koala or newer): Open this folder, let Gradle sync, Run on the phone.
- Command line (JDK 17 + Android SDK): ./gradlew assembleDebug
- GitHub Actions: every push runs .github/workflows/build-apk.yml and uploads the debug APK
  as the "party-photo-share-debug-apk" artifact.

## Verify the guest page without a phone
python3 tools/test_guest_gallery.py   (needs Python 3; uses Node for JS checks if installed)


## v002: permanent redirect QR (unlisted)
- The full-screen QR now encodes https://computingmadeeasy.org/party-photo-share/ and never changes.
- While sharing, the app POSTs http://<phone-ip>:8080/ + folder name to update.php on start, on folder
  switch, and when the phone's IP changes (ConnectivityManager callback + 2s check). Stop Sharing clears it.
- Home > gear icon: set permanent link, update endpoint and the sync token (entered once, stored only on the phone).
- QR screen: sync pill ("Redirect synced - ip:8080" / "Sync pending / offline") and a "Use Local IP QR" offline fallback.
- The web side lives in redirect-web-v001 (separate package). Intentionally unlisted: no App Center entry, noindex.
