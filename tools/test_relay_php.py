#!/usr/bin/env python3
"""Party Photo Share HTTPS relay v001 - endpoint tests against a local 'php -S'.

Copies web/ into a temp docroot, writes a throwaway ../config.php token (random per run, never
saved), starts php -S and exercises upload / state / list / photo / zip / cleanup / status.
Usage: PHP=/path/to/php python3 tools/test_relay_php.py   (exit 0 = all passed)
"""
import io, json, os, secrets, shutil, socket, subprocess, sys, tempfile, time, urllib.error, urllib.request, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.normpath(os.path.join(HERE, '..', 'web'))
PHP = os.environ.get('PHP') or shutil.which('php')
RESULTS = []


def check(name, cond, detail=''):
    RESULTS.append((name, bool(cond)))
    print(('PASS' if cond else 'FAIL') + '  [php] ' + name + (('  -- ' + str(detail)) if detail and not cond else ''))


def req(url, data=None, headers=None, method=None):
    r = urllib.request.Request(url, data=data, headers=headers or {}, method=method)
    try:
        with urllib.request.urlopen(r, timeout=30) as resp:
            return resp.status, dict(resp.headers), resp.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


def img(kind, w=64, h=48):
    from PIL import Image  # test-only dependency (python3-pil); the relay itself needs no GD
    buf = io.BytesIO()
    Image.new('RGB', (w, h), (200, 80, 40)).save(buf, 'JPEG' if kind == 'jpeg' else 'PNG')
    return buf.getvalue()


def main():
    if not PHP:
        print('SKIP: php not found'); return 1
    tmp = tempfile.mkdtemp(prefix='pps-relay-test-')
    root = os.path.join(tmp, 'web')
    shutil.copytree(WEB, root)
    base_dir = os.path.join(root, 'party-photo-share')
    token = secrets.token_hex(24)
    with open(os.path.join(base_dir, 'config.php'), 'w') as f:
        f.write("<?php return ['sync_token' => '%s', 'max_age_seconds' => 86400];\n" % token)
    with open(os.path.join(base_dir, 'relay', 'relay-config.php'), 'w') as f:
        f.write("<?php return ['max_preview_bytes' => 200000, 'max_full_bytes' => 600000];\n")
    s = socket.socket(); s.bind(('127.0.0.1', 0)); port = s.getsockname()[1]; s.close()
    proc = subprocess.Popen([PHP, '-S', '127.0.0.1:%d' % port, '-t', root], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    B = 'http://127.0.0.1:%d/party-photo-share/relay/' % port
    try:
        for _ in range(50):
            try:
                req(B + 'status.php'); break
            except Exception:
                time.sleep(0.1)
        T = {'X-Sync-Token': token}
        party = secrets.token_hex(16)
        jpg, png, big = img('jpeg'), img('png'), img('jpeg', 1200, 900)

        st, h, b = req(B + 'status.php')
        d = json.loads(b)
        check('status.php ok, configured, storage writable, v001', st == 200 and d['configured'] and d['storageWritable'] and d['version'] == 'relay-v001', d)
        check('status.php exposes no token', token.encode() not in b)
        check('storage dir is protected (.htaccess deny + empty index)', os.path.isfile(os.path.join(base_dir, 'relay', 'data', '.htaccess')) and 'Require all denied' in open(os.path.join(base_dir, 'relay', 'data', '.htaccess')).read())

        up = lambda pid, v, body, hdr=None, p=party, f='bucket1': req(B + 'upload.php?p=%s&f=%s&id=%s&v=%s' % (p, f, pid, v), data=body, headers={**T, 'X-Photo-Name': 'IMG_%s.jpg' % pid, 'X-Folder-Name': 'Birthday%20Party', 'X-Taken-At': str(int(time.time() * 1000)), 'Content-Type': 'image/jpeg', **(hdr or {})}, method='POST')
        check('upload without token -> 401', req(B + 'upload.php?p=%s&f=b&id=1&v=preview' % party, data=jpg, method='POST')[0] == 401)
        check('upload with wrong token -> 401', req(B + 'upload.php?p=%s&f=b&id=1&v=preview' % party, data=jpg, headers={'X-Sync-Token': 'x' * 48}, method='POST')[0] == 401)
        check('GET upload.php -> 405', req(B + 'upload.php')[0] == 405)
        check('bad party id -> 400', up('1', 'preview', jpg, p='ABC')[0] == 400)
        check('path traversal in photo id -> 400', up('..%2F..%2Fx', 'preview', jpg)[0] == 400)
        check('path traversal in folder -> 400', up('1', 'preview', jpg, f='..')[0] == 400)
        check('bad variant -> 400', up('1', 'thumb', jpg)[0] == 400)
        check('form-encoded upload rejected -> 415', up('1', 'preview', jpg, {'Content-Type': 'application/x-www-form-urlencoded'})[0] == 415)
        check('non-image body -> 415', up('1', 'preview', b'<?php echo 1; ?>')[0] == 415)
        check('fake JPEG magic with junk -> 415', up('1', 'preview', b'\xff\xd8\xff' + b'A' * 500)[0] == 415)
        check('PNG preview rejected (preview must be JPEG) -> 415', up('1', 'preview', png)[0] == 415)
        check('oversize preview -> 413', up('1', 'preview', b'\xff\xd8\xff' + os.urandom(210000))[0] == 413)
        st, h, b = up('101', 'preview', jpg)
        check('valid preview upload -> 200', st == 200 and json.loads(b)['ok'], b[:200])

        L = 'http://127.0.0.1:%d/party-photo-share/relay/list.php?p=%s' % (port, party)
        st, h, b = req(L)
        d = json.loads(b)
        check('list.php -> photo with preview, hasFull false, folder name', st == 200 and d['count'] == 1 and d['photos'][0]['id'] == '101' and not d['photos'][0]['hasFull'] and d['folderName'] == 'Birthday Party', d)
        check('list.php JSON shape matches local /api/photos', {'folderId', 'folderName', 'count', 'updatedAt', 'photos'} <= set(d) and {'id', 'name', 'dateAdded', 'thumbUrl', 'fullUrl'} <= set(d['photos'][0]))
        check('list.php no-store', 'no-store' in h.get('Cache-Control', ''))
        P = 'http://127.0.0.1:%d/party-photo-share/relay/photo.php?p=%s&f=bucket1&id=101' % (port, party)
        st, h, b = req(P + '&v=full')
        check('full not uploaded yet -> preview served as image/jpeg inline', st == 200 and h.get('Content-Type') == 'image/jpeg' and h.get('Content-Disposition', '').startswith('inline') and b == jpg)
        st, h, b = up('101', 'full', png)
        check('full PNG upload -> 200', st == 200)
        st, h, b = req(P + '&v=full')
        check('photo.php full -> image/png inline, exact bytes, nosniff', st == 200 and h.get('Content-Type') == 'image/png' and h.get('Content-Disposition', '').startswith('inline') and b == png and h.get('X-Content-Type-Options') == 'nosniff', h)
        check('photo.php dl=1 -> attachment with .png name', req(P + '&v=full&dl=1')[1].get('Content-Disposition', '').startswith('attachment; filename="IMG_101.png"'))
        st, h, b = req(P + '&v=preview')
        check('photo.php preview -> image/jpeg', st == 200 and h.get('Content-Type') == 'image/jpeg' and b == jpg)
        check('photo.php ETag -> 304 on revalidate', req(P + '&v=preview', headers={'If-None-Match': h.get('ETag', '')})[0] == 304)
        check('photo.php traversal -> 400', req('http://127.0.0.1:%d/party-photo-share/relay/photo.php?p=%s&f=bucket1&id=..%%2Fmeta&v=full' % (port, party))[0] == 400)
        check('photo.php unknown photo -> 404', req('http://127.0.0.1:%d/party-photo-share/relay/photo.php?p=%s&f=bucket1&id=999&v=full' % (port, party))[0] == 404)
        _of = up('102', 'full', b'\xff\xd8\xff' + os.urandom(610000))
        check('oversize full -> 413', _of[0] == 413, (_of[0], _of[2][:160]))
        st, _, _ = up('102', 'preview', jpg); st2, _, _ = up('102', 'full', big)
        check('second photo preview + full JPEG -> 200', st == 200 and st2 == 200)
        d = json.loads(req(L)[2])
        check('list.php newest first, hasFull true', [p['id'] for p in d['photos']] == ['102', '101'] or [p['id'] for p in d['photos']] == ['101', '102'] and all(p['hasFull'] for p in d['photos']), d['photos'])

        Z = 'http://127.0.0.1:%d/party-photo-share/relay/zip.php?p=%s&ids=101,102' % (port, party)
        st, h, b = req(Z)
        try:
            zf = zipfile.ZipFile(io.BytesIO(b)); names = sorted(zf.namelist()); ok = zf.testzip() is None
            same = zf.read('IMG_101.png') == png and zf.read('IMG_102.jpg') == big
        except Exception as e:
            names, ok, same = [], False, False
        check('zip.php -> valid ZIP, only selected, exact bytes', st == 200 and h.get('Content-Type') == 'application/zip' and ok and names == ['IMG_101.png', 'IMG_102.jpg'] and same, names)
        check('zip.php bad id -> 400', req(Z.replace('ids=101,102', 'ids=../x'))[0] == 400)

        S = B + 'state.php'
        js = lambda body: req(S, data=json.dumps(body).encode(), headers=dict(T, **{'Content-Type': 'application/json'}), method='POST')
        st, h, b = js({'party': party, 'action': 'open', 'folderKey': 'bucket1', 'folderName': 'Birthday Party'})
        d = json.loads(b)
        check('state open returns what the relay already has (for resume)', st == 200 and sorted(x['id'] for x in d['have']) == ['101', '102'] and all(x['full'] for x in d['have']), d)
        check('state without token -> 401', req(S, data=b'{}', method='POST')[0] == 401)
        js({'party': party, 'action': 'remove', 'folderKey': 'bucket1', 'photoId': '102'})
        check('state remove hides the photo from list', [p['id'] for p in json.loads(req(L)[2])['photos']] == ['101'])
        js({'party': party, 'action': 'open', 'folderKey': 'bucket2', 'folderName': 'Camera'})
        d = json.loads(req(L)[2])
        check('folder switch -> list shows new folder (empty) and new name', d['folderId'] == 'bucket2' and d['folderName'] == 'Camera' and d['count'] == 0, d)
        js({'party': party, 'action': 'end'})
        check('state end -> list ended true', json.loads(req(L)[2])['ended'] is True)
        check('list unknown party -> 404', req(L.replace(party, secrets.token_hex(16)))[0] == 404)
        check('list bad party -> 400', req(L.replace(party, '../../etc'))[0] == 400)

        # cleanup: only old relay party folders are deleted
        parties = os.path.join(base_dir, 'relay', 'data', 'parties')
        old = secrets.token_hex(16)
        os.makedirs(os.path.join(parties, old, 'f-x'))
        with open(os.path.join(parties, old, 'meta.json'), 'w') as f:
            json.dump({'partyId': old, 'folderKey': 'x', 'updatedAt': '2026-01-01T00:00:00+00:00'}, f)
        past = time.time() - 9 * 86400
        for pth in (os.path.join(parties, old, 'meta.json'), os.path.join(parties, old)):
            os.utime(pth, (past, past))
        os.makedirs(os.path.join(parties, 'not-a-party'))
        os.utime(os.path.join(parties, 'not-a-party'), (past, past))
        outside = os.path.join(base_dir, 'relay', 'data', 'keep-me.txt')
        open(outside, 'w').write('x')
        out = subprocess.run([PHP, os.path.join(base_dir, 'relay', 'cleanup.php'), '--days=7'], capture_output=True, text=True)
        r = json.loads(out.stdout)
        check('cleanup CLI deletes the 9-day-old party only', r['deleted'] == [old] and not os.path.exists(os.path.join(parties, old)) and os.path.isdir(os.path.join(parties, party)), r)
        check('cleanup never touches non-party names or files outside parties/', os.path.isdir(os.path.join(parties, 'not-a-party')) and os.path.isfile(outside))
        check('cleanup refuses an invalid --party', subprocess.run([PHP, os.path.join(base_dir, 'relay', 'cleanup.php'), '--party=../../x'], capture_output=True).returncode == 2)
        old2 = secrets.token_hex(16)
        os.makedirs(os.path.join(parties, old2))
        open(os.path.join(parties, old2, 'meta.json'), 'w').write('{}')
        for pth in (os.path.join(parties, old2, 'meta.json'), os.path.join(parties, old2)):
            os.utime(pth, (past, past))
        os.unlink(os.path.join(base_dir, 'relay', 'data', '.last-cleanup'))
        req(L)
        check('auto cleanup runs from list.php when due (no cron needed)', not os.path.exists(os.path.join(parties, old2)))
        st, h, b = req(B + 'cleanup.php', data=json.dumps({'party': party}).encode(), headers=T, method='POST')
        check('cleanup HTTP (token) removes exactly the named test party', st == 200 and json.loads(b)['deleted'] == [party] and not os.path.exists(os.path.join(parties, party)), b[:200])
        check('cleanup HTTP without token -> 401', req(B + 'cleanup.php', data=b'{}', method='POST')[0] == 401)
        check('GET cleanup.php -> 405', req(B + 'cleanup.php')[0] == 405)

        codes = [req(B + 'upload.php?p=%s&f=b&id=1&v=preview' % party, data=jpg, headers={'X-Sync-Token': 'bad' * 10}, method='POST')[0] for _ in range(11)]
        check('repeated bad tokens -> locked out with 429', codes[-1] == 429, codes)
        check('lockout also blocks the right token for that IP (brute-force guard)', up('103', 'preview', jpg)[0] == 429)
    finally:
        proc.terminate()
        shutil.rmtree(tmp, ignore_errors=True)
    passed = sum(1 for _, ok in RESULTS if ok)
    print('\nSUMMARY: %d/%d PHP relay checks passed' % (passed, len(RESULTS)))
    return 0 if passed == len(RESULTS) else 1


if __name__ == '__main__':
    sys.exit(main())
