#!/usr/bin/env python3
"""Party Photo Share secrets scan v001. Scans the given paths (files, dirs, .zip) for:
  * the literal values of sensitive env vars present in this shell (names only are printed)
  * the redirect sync token file contents (PPS_TOKEN_FILE, optional)
  * common key / token patterns
Prints names and file paths only, never values. Exit 0 = clean."""
import os, re, sys, zipfile
NAMES = ['CME_IONOS_SFTP_PASSWORD', 'CME_WP_PASSWORD', 'GGL_WP_PASSWORD', 'GGL_WP_APP_PASSWORD', 'GGL_DASHBOARD_PASSWORD',
         'GGL_IONOS_MAIL_PASSWORD', 'BLAND_API_KEY', 'BLAND_RECAP_WEBHOOK_KEY', 'BLAND_RECAP_WEBHOOK_URL', 'BOOTH_OWNER_KEY',
         'CLOUDFLARE_API_TOKEN', 'DEEPL_AUTH_KEY', 'GEMINI_API_KEY', 'MODEL_API_KEY', 'HOME_FINANCE_XLSX_PASSWORD']
secrets = {n: os.environ[n].encode() for n in NAMES if len(os.environ.get(n, '')) >= 8}
tf = os.environ.get('PPS_TOKEN_FILE')
if tf and os.path.isfile(tf):
    t = open(tf, 'rb').read().strip()
    if len(t) >= 16:
        secrets['PARTY_PHOTO_SHARE_SYNC_TOKEN'] = t
# The public Android package / GitHub handle. A vault value that is merely a substring of it cannot be
# leaked by this repo (it is already public in every file since v001); it is reported as a weak-secret note.
PUBLIC = b'com.freddyja.partyphotoshare freddyja/party-photo-share'
weak = sorted(n for n, v in secrets.items() if v in PUBLIC)
for n in weak:
    secrets.pop(n)
PATTERNS = {
    'private key block': rb'-----BEGIN [A-Z ]*PRIVATE KEY-----',
    'AWS access key': rb'AKIA[0-9A-Z]{16}',
    'GitHub token': rb'gh[pousr]_[A-Za-z0-9]{30,}',
    'Slack token': rb'xox[abpr]-[A-Za-z0-9-]{10,}',
    'Google API key': rb'AIza[0-9A-Za-z_-]{35}',
    'real sync_token value': rb"'sync_token'\s*=>\s*'(?!CHANGE_ME)[A-Za-z0-9]{24,}'",
}
SKIP_DIRS = {'.git', 'node_modules', 'build', '.gradle'}
hits, scanned = [], 0
def scan(name, data):
    global scanned
    scanned += 1
    for n, v in secrets.items():
        if v in data:
            hits.append((name, 'value of ' + n))
    for label, rx in PATTERNS.items():
        if re.search(rx, data):
            hits.append((name, label))
for root in sys.argv[1:]:
    paths = []
    if os.path.isdir(root):
        for d, ds, fs in os.walk(root):
            ds[:] = [x for x in ds if x not in SKIP_DIRS]
            paths += [os.path.join(d, f) for f in fs]
    else:
        paths = [root]
    for p in paths:
        if p.endswith('.zip'):
            with zipfile.ZipFile(p) as z:
                for zi in z.infolist():
                    if not zi.is_dir():
                        scan(p + '!' + zi.filename, z.read(zi))
        elif p.endswith('.apk'):
            scan(p, open(p, 'rb').read())
        else:
            try:
                scan(p, open(p, 'rb').read())
            except OSError:
                pass
for n in weak:
    print('NOTE  %s is a substring of the public package name; skipped (weak secret, rotate it)' % n)
for h in hits:
    print('HIT  %s  (%s)' % h)
print('SECRETS_SCAN: %d files scanned, %d env secrets + token checked, %d hits' % (scanned, len(secrets), len(hits)))
sys.exit(1 if hits else 0)
