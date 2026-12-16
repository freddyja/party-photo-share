#!/usr/bin/env python3
"""Party Photo Share v002 - local verification for the guest gallery pages.

Serves the exact app/src/main/assets/guest_gallery.html with a mock of the phone's
API (same routes and JSON shape as PhotoShareServer.kt) on localhost, then checks:
  * GET / serves valid HTML whose inline JS passes 'node --check'
  * /api/photos returns live updates (new photo, removal, folder switch)
  * /api/photo/{id}?download=1 sends Content-Disposition: attachment
  * /api/download-zip?ids=... returns a valid ZIP with ONLY the selected photos
  * a DOM harness (tools/gallery_dom_harness.js) drives the real page script:
    auto-refresh insert + New badge + banner, tap-to-select, download routing,
    preview, Clear, manual Refresh, and folder-switch reset.
Usage: python3 tools/test_guest_gallery.py   (exit code 0 = all passed)
"""
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.request
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
GALLERY = os.path.normpath(os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'guest_gallery.html'))
HARNESS = os.path.join(HERE, 'gallery_dom_harness.js')
RELAY_GALLERY = os.path.normpath(os.path.join(HERE, '..', 'web', 'party-photo-share', 'g', 'index.html'))


class MockPhone:
    """Two MediaStore-like folders; one is the active shared folder."""

    def __init__(self):
        self.lock = threading.Lock()
        self.next_id = 1001
        self.folders = {'bucket-birthday': {'name': 'Birthday Party 2026', 'photos': []},
                        'bucket-camera': {'name': 'Camera', 'photos': []}}
        self.active = 'bucket-birthday'
        for _ in range(6):
            self.add('bucket-birthday')
        for _ in range(4):
            self.add('bucket-camera')
        self.add('bucket-birthday', name='IMG_1001.jpg')  # duplicate display name -> unique zip entry

    def add(self, bucket=None, name=None):
        with self.lock:
            pid = self.next_id
            self.next_id += 1
            data = b'\xff\xd8\xff\xe0' + ('MOCKJPEG-%d' % pid).encode() + b'\xff\xd9'
            self.folders[bucket or self.active]['photos'].insert(
                0, {'id': pid, 'name': name or 'IMG_%d.jpg' % pid, 'dateAdded': int(time.time() * 1000), 'data': data})
            return pid

    def remove(self, pid):
        with self.lock:
            f = self.folders[self.active]
            f['photos'] = [p for p in f['photos'] if p['id'] != pid]

    def switch(self):
        with self.lock:
            self.active = 'bucket-camera' if self.active == 'bucket-birthday' else 'bucket-birthday'
            return self.active

    def find(self, pid):
        with self.lock:  # only photos in the ACTIVE folder are served, like findPhotoInBucket()
            for p in self.folders[self.active]['photos']:
                if p['id'] == pid:
                    return p
        return None

    def listing(self):
        with self.lock:
            f = self.folders[self.active]
            return {'folderId': self.active, 'folderName': f['name'], 'count': len(f['photos']),
                    'updatedAt': int(time.time() * 1000),
                    'photos': [{'id': p['id'], 'name': p['name'], 'dateAdded': p['dateAdded'],
                                'thumbUrl': '/api/thumb/%d' % p['id'], 'fullUrl': '/api/photo/%d' % p['id']}
                               for p in f['photos']]}


PHONE = MockPhone()


def unique_name(name, used):
    if name.lower() not in used:
        used.add(name.lower())
        return name
    base, dot, ext = name.rpartition('.')
    if not dot:
        base, ext = name, ''
    i = 2
    while True:
        cand = '%s (%d)%s' % (base, i, ('.' + ext) if ext else '')
        if cand.lower() not in used:
            used.add(cand.lower())
            return cand
        i += 1


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, status, ctype, body, extra=None):
        self.send_response(status)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def send_json(self, obj, status=200):
        self.send(status, 'application/json; charset=utf-8', json.dumps(obj).encode())

    def photo_id(self, prefix):
        try:
            return int(self.path_only[len(prefix):].strip('/'))
        except ValueError:
            return None

    def do_GET(self):
        u = urlparse(self.path)
        self.path_only = u.path
        q = parse_qs(u.query)
        p = u.path
        if p in ('/', '/index.html'):
            with open(GALLERY, 'rb') as fh:
                self.send(200, 'text/html; charset=utf-8', fh.read())
        elif p == '/api/photos':
            self.send_json(PHONE.listing())
        elif p.startswith('/api/thumb/') or p.startswith('/api/photo/'):
            photo = PHONE.find(self.photo_id('/api/thumb/' if p.startswith('/api/thumb/') else '/api/photo/') or -1)
            if not photo:
                return self.send(404, 'text/plain', b'Photo not found')
            extra = {}
            if p.startswith('/api/photo/'):
                kind = 'attachment' if q.get('download') == ['1'] else 'inline'
                extra['Content-Disposition'] = '%s; filename="%s"; filename*=UTF-8\'\'%s' % (kind, photo['name'], quote(photo['name']))
            self.send(200, 'image/jpeg', photo['data'], extra)
        elif p == '/api/download-zip':
            ids = []
            for part in ','.join(q.get('ids', [''])).split(','):
                part = part.strip()
                if part.isdigit() and int(part) not in ids:
                    ids.append(int(part))
            photos = [ph for ph in (PHONE.find(i) for i in ids[:1000]) if ph]
            if not ids:
                return self.send(400, 'text/plain', b'No photos selected')
            if not photos:
                return self.send(404, 'text/plain', b'None of the selected photos were found')
            buf = io.BytesIO()
            used = set()
            with zipfile.ZipFile(buf, 'w', zipfile.ZIP_STORED) as zf:
                for ph in photos:
                    zf.writestr(unique_name(ph['name'], used), ph['data'])
            self.send(200, 'application/zip', buf.getvalue(),
                      {'Content-Disposition': 'attachment; filename="party-%d-photos.zip"' % len(photos)})
        elif p == '/__test/add':
            self.send_json({'id': PHONE.add()})
        elif p == '/__test/remove':
            PHONE.remove(int(q['id'][0]))
            self.send_json({'ok': True})
        elif p == '/__test/switch-folder':
            self.send_json({'folderId': PHONE.switch()})
        else:
            self.send(404, 'text/plain', b'Not found')


def get(url):
    try:
        with urllib.request.urlopen(url, timeout=10) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


RESULTS = []


def check(name, cond, detail=''):
    RESULTS.append((name, bool(cond)))
    print(('PASS' if cond else 'FAIL') + '  ' + name + (('  -- ' + str(detail)) if detail else ''))


def main():
    server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    base = 'http://127.0.0.1:%d' % server.server_address[1]
    print('Mock phone server: ' + base)
    node = shutil.which('node')

    # 1. Page
    status, headers, body = get(base + '/')
    html = body.decode('utf-8')
    check('GET / -> 200 text/html', status == 200 and 'text/html' in headers.get('Content-Type', ''))
    check('HTML is a complete document', html.lstrip().lower().startswith('<!doctype html>') and html.rstrip().endswith('</html>'))
    scripts = re.findall(r'<script>(.*?)<\/script>', html, re.S)
    check('one inline script', len(scripts) == 1)
    used_ids = set(re.findall(r"\$\('([^']+)'\)", scripts[0]))
    html_ids = set(re.findall(r'id="([^"]+)"', html))
    check('every element id used by JS exists', used_ids and not (used_ids - html_ids), sorted(used_ids - html_ids))
    for needle, label in [('POLL_MS = 4000', 'auto-refresh polls every 4 s'),
                          ("fetch('/api/photos'", 'polls /api/photos'),
                          ('id="refreshBtn"', 'manual Refresh button in header'),
                          ('Download Selected', 'Download Selected button'),
                          ('/api/download-zip?ids=', 'ZIP route for 2+ photos'),
                          ("added · Live", 'new-photos banner text'),
                          ("'New'", 'New badge'),
                          ('data.folderId', 'folder-change detection')]:
        check('page has ' + label, needle in html)
    # v002 design: the local page is plain HTTP, where the Share sheet does not exist, so it must not
    # depend on navigator.share. The HTTPS gallery (web/party-photo-share/g/) is where Share is required.
    check('local HTTP page does not rely on navigator.share (HTTPS-only API)', 'navigator.share' not in html)
    check('local page: iPhone press-and-hold hint', 'Press and hold, then tap Save to Photos' in html)
    check('local page: Android downloads each JPG (downloadEach)', 'function downloadEach' in html and 'isAndroid' in html)
    for bad in ['beforeinstallprompt', 'lang=', 'Install app', 'Check for updates', 'Español', 'Português']:
        if bad == 'lang=':
            check('English only (single lang attr)', html.count('lang=') == 1 and 'lang="en"' in html)
        else:
            check('no GGL-only widget: ' + bad, bad not in html)
    if node:
        with tempfile.NamedTemporaryFile('w', suffix='.js', delete=False) as tf:
            tf.write(scripts[0])
        proc = subprocess.run([node, '--check', tf.name], capture_output=True, text=True)
        os.unlink(tf.name)
        check('node --check: zero JS syntax errors', proc.returncode == 0, proc.stderr.strip()[:300])
    else:
        check('node --check skipped (node not installed)', True)

    # 2. Live API
    d1 = json.loads(get(base + '/api/photos')[2])
    shape_ok = {'folderId', 'folderName', 'count', 'updatedAt', 'photos'} <= set(d1) and all(
        {'id', 'name', 'dateAdded', 'thumbUrl', 'fullUrl'} <= set(p) for p in d1['photos'])
    check('/api/photos JSON shape', shape_ok)
    time.sleep(0.01)
    new_id = json.loads(get(base + '/__test/add')[2])['id']
    d2 = json.loads(get(base + '/api/photos')[2])
    check('/api/photos shows a newly added photo live (top of list)',
          d2['count'] == d1['count'] + 1 and d2['photos'][0]['id'] == new_id and d2['updatedAt'] >= d1['updatedAt'])
    known = {p['id'] for p in d1['photos']}
    check('client-side diff finds exactly the new photo', [p['id'] for p in d2['photos'] if p['id'] not in known] == [new_id])
    s, h, b = get(base + '/api/thumb/%d' % new_id)
    check('/api/thumb/{id} -> image/jpeg', s == 200 and h.get('Content-Type') == 'image/jpeg')

    # 3. Downloads
    s, h, b = get(base + '/api/photo/%d?download=1' % new_id)
    check('/api/photo/{id}?download=1 -> attachment', s == 200 and h.get('Content-Disposition', '').startswith('attachment'))
    s, h, b = get(base + '/api/photo/%d' % new_id)
    check('/api/photo/{id} without download -> inline', h.get('Content-Disposition', '').startswith('inline'))
    photos = d2['photos']
    pick = [photos[0], photos[2], photos[4]]
    s, h, b = get(base + '/api/download-zip?ids=' + ','.join(str(p['id']) for p in pick))
    try:
        zf = zipfile.ZipFile(io.BytesIO(b))
        names = zf.namelist()
        valid = zf.testzip() is None
    except zipfile.BadZipFile as e:
        names, valid = [], False
    check('/api/download-zip -> valid ZIP (application/zip, attachment)',
          s == 200 and valid and h.get('Content-Type') == 'application/zip' and h.get('Content-Disposition', '').startswith('attachment'))
    check('ZIP contains ONLY the 3 selected photos', sorted(names) == sorted(p['name'] for p in pick), names)
    by_name = {p['name']: PHONE.find(p['id'])['data'] for p in pick}
    check('ZIP entry bytes match the originals', all(zf.read(n) == by_name[n] for n in names) if names else False)
    dup = [p for p in photos if p['name'] == 'IMG_1001.jpg']
    s, h, b = get(base + '/api/download-zip?ids=' + ','.join(str(p['id']) for p in dup))
    check('duplicate file names get unique ZIP entries', sorted(zipfile.ZipFile(io.BytesIO(b)).namelist()) == ['IMG_1001 (2).jpg', 'IMG_1001.jpg'])
    check('/api/download-zip?ids=abc -> 400', get(base + '/api/download-zip?ids=abc')[0] == 400)
    other_folder_id = PHONE.folders['bucket-camera']['photos'][0]['id']
    check('photos outside the shared folder are refused (404)', get(base + '/api/photo/%d' % other_folder_id)[0] == 404)

    # 4. DOM behaviour of the real page script
    if node:
        proc = subprocess.run([node, HARNESS, base, GALLERY], capture_output=True, text=True, timeout=120)
        print(proc.stdout.rstrip())
        if proc.stderr.strip():
            print(proc.stderr.strip()[:1000])
        check('DOM harness (auto-refresh, selection, downloads, folder switch)', proc.returncode == 0 and 'DOM_HARNESS_OK' in proc.stdout)
        for mode in ('iphone', 'android'):
            proc = subprocess.run([node, HARNESS, base, GALLERY, mode], capture_output=True, text=True, timeout=120)
            print(proc.stdout.rstrip())
            check('DOM harness ' + mode + ' save path', proc.returncode == 0 and 'DOM_HARNESS_OK' in proc.stdout)

    # 5. HTTPS relay gallery (static checks; live behaviour is covered by tools/test_relay_php.py + browser check)
    rg = open(RELAY_GALLERY, encoding='utf-8').read()
    rscripts = re.findall(r'<script>(.*?)<\/script>', rg, re.S)
    check('relay gallery: one inline script', len(rscripts) == 1)
    r_used = set(re.findall(r"\$\('([^']+)'\)", rscripts[0])) if rscripts else set()
    r_ids = set(re.findall(r'id="([^"]+)"', rg))
    check('relay gallery: every element id used by JS exists', r_used and not (r_used - r_ids), sorted(r_used - r_ids))
    for needle, label in [('nav.share(', 'Save to Photos via Web Share (navigator.share)'),
                          ('nav.canShare(', 'canShare file check'),
                          ("'list.php?p='", 'polls relay list.php'),
                          ("'zip.php?p='", 'desktop ZIP via relay'),
                          ('downloadUrl', 'per-photo Android download fallback'),
                          ('POLL_MS = 4000', 'live refresh every 4 s'),
                          ('noindex', 'noindex meta')]:
        check('relay gallery has ' + label, needle in rg)
    check('relay gallery: no press-and-hold hint (iPhone uses the Share sheet)', 'Press and hold' not in rg)
    check('relay gallery: Android multi-select downloads each JPG', "mode === 'each'" in rg and 'i * 700' in rg)
    check('relay gallery: English only (single lang attr)', rg.count('lang=') == 1 and 'lang="en"' in rg)
    check('relay gallery: no http:// subresources (mixed content)', not re.search(r'(src|href)="http://', rg))
    if node and rscripts:
        with tempfile.NamedTemporaryFile('w', suffix='.js', delete=False) as tf:
            tf.write(rscripts[0])
        proc = subprocess.run([node, '--check', tf.name], capture_output=True, text=True)
        os.unlink(tf.name)
        check('relay gallery: node --check zero JS syntax errors', proc.returncode == 0, proc.stderr.strip()[:300])
    server.shutdown()

    passed = sum(1 for _, ok in RESULTS if ok)
    print('\nSUMMARY: %d/%d checks passed' % (passed, len(RESULTS)))
    return 0 if passed == len(RESULTS) else 1


if __name__ == '__main__':
    sys.exit(main())
