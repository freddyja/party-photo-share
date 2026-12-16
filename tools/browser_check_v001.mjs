// Party Photo Share HTTPS gallery v001 - headless Chrome check at 390 px with screenshots.
// Local:  PHP=/path/php node tools/browser_check_v001.mjs local <outDir>
// Live:   PPS_TOKEN_FILE=/path/token node tools/browser_check_v001.mjs live <outDir> [https://computingmadeeasy.org/party-photo-share/]
// Needs: playwright-core (NODE_PATH), /usr/bin/google-chrome, python3 + Pillow (test images).
import { chromium } from 'playwright-core';
import { spawn, execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import net from 'node:net';

const here = path.dirname(new URL(import.meta.url).pathname);
const repo = path.resolve(here, '..');
const mode = process.argv[2] || 'local';
const out = path.resolve(process.argv[3] || 'screens');
fs.mkdirSync(out, { recursive: true });
const results = [];
const check = (name, ok, detail) => { results.push([name, !!ok]); console.log((ok ? 'PASS' : 'FAIL') + '  [browser] ' + name + (!ok && detail ? '  -- ' + detail : '')); };
const sleep = ms => new Promise(r => setTimeout(r, ms));
const freePort = () => new Promise(r => { const s = net.createServer(); s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => r(p)); }); });

function makeJpeg(w, h, rgb) {
  return execFileSync('python3', ['-c', 'import io,sys;from PIL import Image,ImageDraw;i=Image.new("RGB",(' + w + ',' + h + '),(' + rgb.join(',') + '));d=ImageDraw.Draw(i);d.ellipse((' + (w / 4) + ',' + (h / 4) + ',' + (w * 3 / 4) + ',' + (h * 3 / 4) + '),fill=(255,255,255));b=io.BytesIO();i.save(b,"JPEG",quality=85);sys.stdout.buffer.write(b.getvalue())']);
}

let base, token, procs = [], tmp = null;
if (mode === 'local') {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'pps-browser-'));
  fs.cpSync(path.join(repo, 'web'), path.join(tmp, 'web'), { recursive: true });
  token = crypto.randomBytes(24).toString('hex');
  fs.writeFileSync(path.join(tmp, 'web/party-photo-share/config.php'), "<?php return ['sync_token' => '" + token + "'];\n");
  const port = await freePort();
  procs.push(spawn(process.env.PHP || 'php', ['-S', '127.0.0.1:' + port, '-t', path.join(tmp, 'web')], { stdio: 'ignore' }));
  base = 'http://127.0.0.1:' + port + '/party-photo-share/';
  await sleep(800);
} else {
  base = process.argv[4] || 'https://computingmadeeasy.org/party-photo-share/';
  token = fs.readFileSync(process.env.PPS_TOKEN_FILE, 'utf8').trim();
}
const party = crypto.randomBytes(16).toString('hex');
const H = { 'X-Sync-Token': token };
async function upload(id, v, bytes, name) {
  const r = await fetch(base + 'relay/upload.php?p=' + party + '&f=btest&id=' + id + '&v=' + v, { method: 'POST', headers: { ...H, 'Content-Type': 'image/jpeg', 'X-Photo-Name': encodeURIComponent(name), 'X-Folder-Name': encodeURIComponent('Relay Test Party'), 'X-Taken-At': String(Date.now() + Number(id)) }, body: bytes });
  return r.status;
}
const colors = [[63, 81, 181], [30, 142, 62], [217, 48, 37], [242, 153, 0], [0, 131, 143], [123, 31, 162]];
let ok = true;
for (let i = 0; i < 5; i++) {
  const id = String(9001 + i);
  ok = (await upload(id, 'preview', makeJpeg(320, 240, colors[i]), 'IMG_' + id + '.jpg')) === 200 && ok;
  ok = (await upload(id, 'full', makeJpeg(1600, 1200, colors[i]), 'IMG_' + id + '.jpg')) === 200 && ok;
}
check('upload over ' + (base.startsWith('https') ? 'HTTPS' : 'HTTP (local)') + ': 5 previews + 5 full photos accepted', ok);
const list = await (await fetch(base + 'relay/list.php?p=' + party)).json();
check('list.php shows all 5 uploaded photos with full size', list.count === 5 && list.photos.every(p => p.hasFull), JSON.stringify(list).slice(0, 200));
const gallery = base + 'g/?p=' + party;
console.log('Gallery URL: ' + gallery);

const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox'] });
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1';
const ANDROID = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36';
const phone = ua => ({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, userAgent: ua, acceptDownloads: true });
try {
  // 1. iPhone with Share sheet (navigator.share recorded)
  let ctx = await browser.newContext(phone(IPHONE));
  await ctx.addInitScript(() => {
    window.__shares = [];
    navigator.canShare = d => !!(d && d.files && d.files.length && d.files.every(f => f instanceof File));
    navigator.share = d => { window.__shares.push(d.files.map(f => f.name + ':' + f.type + ':' + f.size)); return Promise.resolve(); };
  });
  let page = await ctx.newPage();
  await page.goto(gallery, { waitUntil: 'networkidle' });
  await page.waitForSelector('.tile img');
  const loaded = await page.$$eval('.tile img', imgs => imgs.filter(i => i.complete && i.naturalWidth > 0).length);
  check('gallery view renders the 5 uploaded thumbnails (headless Chrome, 390 px)', loaded === 5, 'loaded ' + loaded);
  check('title shows the party folder name', (await page.textContent('#title')) === 'Relay Test Party');
  check('secure badge says Save to Photos is on', (await page.textContent('#secure')).includes('Save to Photos on'));
  await page.screenshot({ path: path.join(out, '01-iphone-gallery-390-v001.png') });
  const tiles = await page.$$('.tile');
  await tiles[0].click(); await tiles[1].click();
  check('iPhone: action bar button says Save to Photos', (await page.textContent('#downloadLabel')) === 'Save to Photos');
  await sleep(1500); // prefetch of selected full-size files
  await page.screenshot({ path: path.join(out, '02-iphone-selected-390-v001.png') });
  await page.click('#downloadBtn');
  await sleep(800);
  let shares = await page.evaluate(() => window.__shares);
  if (!shares.length) { await page.click('#downloadBtn'); await sleep(800); shares = await page.evaluate(() => window.__shares); }
  check('iPhone: Save to Photos opens the Share sheet with both full-size JPEG files', shares.length >= 1 && shares[0].length === 2 && shares[0].every(s => /:image\/jpeg:\d{5,}$/.test(s)), JSON.stringify(shares));
  check('iPhone: no press-and-hold hint on the HTTPS gallery', !(await page.content()).includes('Press and hold'));
  await page.click('#clearBtn');
  await (await page.$$('.tile .expand'))[2].click();
  await page.waitForFunction(() => { const i = document.getElementById('vImg'); return i.complete && i.naturalWidth >= 1600; }, null, { timeout: 15000 }).catch(() => {});
  const nat = await page.$eval('#vImg', i => i.naturalWidth);
  check('viewer shows the full-size photo (1600 px) inline', nat === 1600, 'naturalWidth ' + nat);
  check('viewer button says Save to Photos', (await page.textContent('#vDownload')) === 'Save to Photos');
  await page.screenshot({ path: path.join(out, '03-iphone-viewer-390-v001.png') });
  await page.click('#vDownload'); await sleep(800);
  shares = await page.evaluate(() => window.__shares);
  check('viewer Save to Photos shares that one photo', shares.length >= 2 && shares[shares.length - 1].length === 1, JSON.stringify(shares));
  await page.click('#vClose');
  // live refresh
  const newId = '9010';
  await upload(newId, 'preview', makeJpeg(320, 240, colors[5]), 'IMG_9010.jpg');
  await page.waitForSelector('.tile[data-id="9010"]', { timeout: 9000 }).catch(() => {});
  const first = await page.$eval('.tile', t => t.dataset.id + '|' + !!t.querySelector('.badge-new'));
  check('live refresh: a new upload appears at the top with a New badge (no reload)', first === '9010|true', first);
  await page.screenshot({ path: path.join(out, '04-iphone-live-new-photo-390-v001.png') });
  await ctx.close();

  // 2. Android Chrome without Share: separate JPG downloads
  ctx = await browser.newContext(phone(ANDROID));
  await ctx.addInitScript(() => { delete Navigator.prototype.share; delete Navigator.prototype.canShare; });
  page = await ctx.newPage();
  const dls = [];
  page.on('download', d => dls.push(d.suggestedFilename()));
  await page.goto(gallery, { waitUntil: 'networkidle' });
  await page.waitForSelector('.tile img');
  const at = await page.$$('.tile');
  await at[1].click(); await at[2].click();
  check('Android fallback: button says Download 2 Photos', (await page.textContent('#downloadLabel')) === 'Download 2 Photos');
  await page.screenshot({ path: path.join(out, '05-android-no-share-390-v001.png') });
  await page.click('#downloadBtn');
  await sleep(3500);
  check('Android fallback: 2 separate JPG downloads, no ZIP', dls.length === 2 && dls.every(n => /\.jpg$/.test(n)), dls.join(','));
  await ctx.close();

  // 3. Android with Share
  ctx = await browser.newContext(phone(ANDROID));
  await ctx.addInitScript(() => { window.__shares = []; navigator.canShare = d => !!(d && d.files); navigator.share = d => { window.__shares.push(d.files.length); return Promise.resolve(); }; });
  page = await ctx.newPage();
  await page.goto(gallery, { waitUntil: 'networkidle' });
  await page.waitForSelector('.tile img');
  await (await page.$$('.tile'))[0].click();
  await sleep(1200);
  await page.click('#downloadBtn'); await sleep(800);
  let s2 = await page.evaluate(() => window.__shares);
  if (!s2.length) { await page.click('#downloadBtn'); await sleep(800); s2 = await page.evaluate(() => window.__shares); }
  check('Android with Share: Save to Photos uses the Share sheet', s2.length >= 1 && s2[0] === 1, JSON.stringify(s2));
  await ctx.close();

  // 4. Desktop: ZIP for 2+
  ctx = await browser.newContext({ viewport: { width: 1280, height: 800 }, acceptDownloads: true });
  page = await ctx.newPage();
  const zips = [];
  page.on('download', d => zips.push(d.suggestedFilename()));
  await page.goto(gallery, { waitUntil: 'networkidle' });
  await page.waitForSelector('.tile img');
  const dt = await page.$$('.tile');
  await dt[0].click(); await dt[1].click();
  check('Desktop: button says Download ZIP', (await page.textContent('#downloadLabel')) === 'Download ZIP');
  await page.click('#downloadBtn'); await sleep(3000);
  check('Desktop: 2 photos download as one ZIP', zips.length === 1 && /\.zip$/.test(zips[0]), zips.join(','));
  await page.screenshot({ path: path.join(out, '06-desktop-1280-v001.png') });
  await ctx.close();

  // 5. Missing party code
  ctx = await browser.newContext(phone(IPHONE));
  page = await ctx.newPage();
  await page.goto(base + 'g/', { waitUntil: 'networkidle' });
  check('gallery without a party code shows a friendly message', (await page.textContent('#empty')).includes('missing its party code'));
  await page.screenshot({ path: path.join(out, '07-no-party-code-390-v001.png') });
  await ctx.close();
} finally {
  await browser.close();
  // clean the throwaway test party with the cleanup endpoint
  const r = await fetch(base + 'relay/cleanup.php', { method: 'POST', headers: { ...H, 'Content-Type': 'application/json' }, body: JSON.stringify({ party }) });
  const j = await r.json().catch(() => ({}));
  check('test party removed by cleanup.php', r.status === 200 && Array.isArray(j.deleted) && j.deleted[0] === party, JSON.stringify(j));
  const gone = await fetch(base + 'relay/list.php?p=' + party);
  check('test party gone afterwards (list.php -> 404)', gone.status === 404, String(gone.status));
  procs.forEach(p => p.kill());
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true });
}
const passed = results.filter(r => r[1]).length;
console.log('\nSUMMARY: ' + passed + '/' + results.length + ' browser checks passed');
process.exit(passed === results.length ? 0 : 1);
