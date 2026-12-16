#!/usr/bin/env python3
"""Party Photo Share redirect v002 - local tests on php -S (throwaway random token).
Usage: PHP=/path/php python3 tools/test_redirect_v002.py <dir containing party-photo-share/>"""
import json, os, secrets, shutil, socket, subprocess, sys, tempfile, time, urllib.error, urllib.request

PHP = os.environ.get('PHP') or shutil.which('php')
SRC = sys.argv[1]
RES = []
def check(n, ok, d=''):
    RES.append(ok); print(('PASS' if ok else 'FAIL') + '  [redirect] ' + n + (('  -- ' + str(d)) if d and not ok else ''))

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k): return None
op = urllib.request.build_opener(NoRedirect)
def req(url, data=None, headers=None, method=None):
    try:
        r = op.open(urllib.request.Request(url, data=data, headers=headers or {}, method=method), timeout=20)
        return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()

tmp = tempfile.mkdtemp(); root = os.path.join(tmp, 'w'); shutil.copytree(SRC, root)
d = os.path.join(root, 'party-photo-share'); tok = secrets.token_hex(24)
open(os.path.join(d, 'config.php'), 'w').write("<?php return ['sync_token' => '%s', 'max_age_seconds' => 86400];\n" % tok)
s = socket.socket(); s.bind(('127.0.0.1', 0)); port = s.getsockname()[1]; s.close()
p = subprocess.Popen([PHP, '-S', '127.0.0.1:%d' % port, '-t', root], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
B = 'http://127.0.0.1:%d/party-photo-share/' % port
try:
    for _ in range(50):
        try: req(B); break
        except Exception: time.sleep(0.1)
    def upd(target, token=tok):
        return req(B + 'update.php', data=json.dumps({'target': target, 'folderName': 'Test'}).encode(), headers={'Content-Type': 'application/json', 'X-Sync-Token': token}, method='POST')
    party = secrets.token_hex(16)
    G = 'https://computingmadeeasy.org/party-photo-share/g/?p=' + party
    st, h, b = req(B)
    check('idle: index shows info page (200, no redirect)', st == 200 and b"isn't live" in b)
    check('update without token -> 401', upd(G, 'wrong')[0] == 401)
    check('HTTPS gallery target accepted -> 200', upd(G)[0] == 200)
    st, h, b = req(B)
    check('index 302 -> HTTPS gallery for the published party', st == 302 and h.get('Location') == G, (st, h.get('Location')))
    check('local LAN target still accepted', upd('http://192.168.1.20:8080/')[0] == 200)
    st, h, b = req(B)
    check('index 302 -> local LAN URL', st == 302 and h.get('Location') == 'http://192.168.1.20:8080/')
    bad = ['https://evil.example/party-photo-share/g/?p=' + party, 'https://computingmadeeasy.org.evil.example/party-photo-share/g/?p=' + party,
           'https://computingmadeeasy.org/party-photo-share/g/?p=' + party + '&x=1', 'https://computingmadeeasy.org/party-photo-share/g/?p=' + party.upper(),
           'https://computingmadeeasy.org/party-photo-share/g/?p=abc', 'http://computingmadeeasy.org/party-photo-share/g/?p=' + party,
           'https://computingmadeeasy.org/party-photo-share/../', '//evil.example/', 'javascript:alert(1)', 'http://8.8.8.8:8080/',
           'https://computingmadeeasy.org/party-photo-share/g/?p=' + party + '#x', 'https://user@computingmadeeasy.org/party-photo-share/g/?p=' + party]
    codes = [upd(t)[0] for t in bad]
    check('open-redirect attempts rejected (422): other hosts, extra query, bad code, http scheme, public IP', all(c == 422 for c in codes), list(zip(bad, codes)))
    st, h, b = req(B)
    check('rejected updates leave the previous target intact', h.get('Location') == 'http://192.168.1.20:8080/')
    req(B + 'update.php', data=b'{"clear":true}', headers={'X-Sync-Token': tok}, method='POST')
    st, h, b = req(B)
    check('clear -> idle info page again', st == 200 and b"isn't live" in b)
finally:
    p.terminate(); shutil.rmtree(tmp, ignore_errors=True)
print('\nSUMMARY: %d/%d redirect v002 checks passed' % (sum(RES), len(RES)))
sys.exit(0 if all(RES) else 1)
