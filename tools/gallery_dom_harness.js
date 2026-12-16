// Party Photo Share v002 - DOM behaviour harness for guest_gallery.html (no browser needed).
// Usage: node gallery_dom_harness.js <baseUrl> <path-to-guest_gallery.html> [desktop|iphone|android]
'use strict';
const fs = require('fs');
const vm = require('vm');
const base = process.argv[2];
const html = fs.readFileSync(process.argv[3], 'utf8');
const script = html.match(/<script>([\s\S]*?)<\/script>/)[1];
const downloads = [];
const MODE = process.argv[4] || 'desktop';
const UAS = { desktop: 'Mozilla/5.0 (X11; Linux x86_64) Chrome/131', iphone: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 Version/18.1 Mobile/15E148 Safari/604.1', android: 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36' };
let failures = 0;
function check(name, cond, detail) {
  if (!cond) failures++;
  console.log((cond ? 'PASS' : 'FAIL') + '  [dom] ' + name + (detail ? '  -- ' + detail : ''));
}
class ClassList {
  constructor() { this.set = new Set(); }
  add(...c) { c.forEach(x => this.set.add(x)); }
  remove(...c) { c.forEach(x => this.set.delete(x)); }
  contains(c) { return this.set.has(c); }
  toggle(c, force) { const on = force === undefined ? !this.set.has(c) : !!force; if (on) this.set.add(c); else this.set.delete(c); return on; }
}
class El {
  constructor(tag) { this.tagName = String(tag).toUpperCase(); this.children = []; this.parentNode = null; this.attrs = {}; this.dataset = {}; this.listeners = {}; this._text = ''; this.innerHTML = ''; this.style = {}; this.hidden = false; this.classList = new ClassList(); this.isFragment = false; }
  get className() { return Array.from(this.classList.set).join(' '); }
  set className(v) { this.classList.set = new Set(String(v).split(/\s+/).filter(Boolean)); }
  get textContent() { return this._text + this.children.map(c => c.textContent).join(''); }
  set textContent(v) { this._text = String(v); this.children = []; }
  get firstChild() { return this.children[0] || null; }
  appendChild(c) { return this.insertBefore(c, null); }
  insertBefore(c, ref) {
    const kids = c.isFragment ? c.children.splice(0) : [c];
    let idx = ref ? this.children.indexOf(ref) : this.children.length;
    if (idx < 0) idx = this.children.length;
    kids.forEach(k => { if (k.parentNode) k.parentNode.removeChild(k); k.parentNode = this; this.children.splice(idx++, 0, k); });
    return c;
  }
  removeChild(c) { const i = this.children.indexOf(c); if (i >= 0) this.children.splice(i, 1); c.parentNode = null; return c; }
  remove() { if (this.parentNode) this.parentNode.removeChild(this); }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  getAttribute(k) { return k in this.attrs ? this.attrs[k] : null; }
  removeAttribute(k) { delete this.attrs[k]; if (k === 'src') this.src = ''; }
  addEventListener(t, f) { (this.listeners[t] = this.listeners[t] || []).push(f); }
  matches(sel) { return sel.split('.').filter(Boolean).every(c => this.classList.contains(c)); }
  closest(sel) { let cur = this; while (cur) { if (cur.matches(sel)) return cur; cur = cur.parentNode; } return null; }
  querySelectorAll(sel) { const out = []; const walk = n => n.children.forEach(c => { if (c.matches(sel)) out.push(c); walk(c); }); walk(this); return out; }
  dispatch(type) { const ev = { type, target: this, preventDefault() {} }; let cur = this; while (cur) { (cur.listeners[type] || []).forEach(f => f(ev)); cur = cur.parentNode; } }
  click() { if (this.tagName === 'A') downloads.push(this.href); else this.dispatch('click'); }
}
const byId = {};
const body = new El('body');
const document = {
  body, title: '', hidden: false, listeners: {},
  getElementById(id) { if (!byId[id]) { byId[id] = new El(id === 'grid' ? 'div' : 'el'); byId[id].id = id; } return byId[id]; },
  createElement(t) { return new El(t); },
  createDocumentFragment() { const f = new El('#fragment'); f.isFragment = true; return f; },
  addEventListener(t, f) { (this.listeners[t] = this.listeners[t] || []).push(f); },
};
const historyObj = { state: null, pushState(s) { this.state = s; }, back() { this.state = null; (sandbox.listeners.popstate || []).forEach(f => f({})); } };
const sandbox = {
  document, history: historyObj, console, listeners: {},
  setTimeout, clearTimeout, Promise, Map, Set, Array, Math, String,
  fetch: (url, opts) => fetch(base + url, opts),
  navigator: { userAgent: UAS[MODE] || UAS.desktop, platform: 'Linux', maxTouchPoints: MODE === 'desktop' ? 0 : 5 },
  scrollTo() {}, addEventListener(t, f) { (this.listeners[t] = this.listeners[t] || []).push(f); },
};
sandbox.window = sandbox;
const sleep = ms => new Promise(r => setTimeout(r, ms));
const $ = id => document.getElementById(id);
const tileIds = () => $('grid').children.map(t => t.dataset.id);
const hasBadge = t => t.children.some(c => c.classList.contains('badge-new'));
async function getJson(p) { return (await fetch(base + p)).json(); }

async function platformFlow(grid) {
  const t0 = grid.children[0], t2 = grid.children[2];
  t0.click(); t2.click();
  if (MODE === 'iphone') {
    check('iphone: button says Save to Photos', $('downloadLabel').textContent === 'Save to Photos', $('downloadLabel').textContent);
    $('downloadBtn').click();
    check('iphone: Save opens the full photo instead of downloading', $('viewer').classList.contains('show') && $('vImg').src === '/api/photo/' + t0.dataset.id && downloads.length === 0, $('vImg').src);
    check('iphone: shows "Press and hold, then tap Save to Photos" hint', !$('vHint').hidden && $('vHint').textContent.indexOf('Press and hold, then tap Save to Photos') === 0, $('vHint').textContent);
    check('iphone: viewer shows 1 of 2', $('vName').textContent.endsWith('1 of 2'), $('vName').textContent);
    $('vNext').click();
    check('iphone: next steps through the selected photos only', $('vImg').src === '/api/photo/' + t2.dataset.id && $('vName').textContent.endsWith('2 of 2'));
    $('vNext').click();
    check('iphone: stops at the last selected photo', $('vImg').src === '/api/photo/' + t2.dataset.id);
    $('vDownload').click();
    check('iphone: viewer Save to Photos never triggers a Files download or ZIP', downloads.length === 0 && $('vDownload').textContent === 'Save to Photos');
    $('vClose').click();
    check('iphone: closing hides the hint', !$('viewer').classList.contains('show') && $('vHint').hidden);
  } else {
    check('android: button says Download 2 Photos', $('downloadLabel').textContent === 'Download 2 Photos', $('downloadLabel').textContent);
    $('downloadBtn').click();
    await sleep(1600);
    check('android: each JPG downloads separately (no ZIP)', downloads.length === 2 && downloads[0] === '/api/photo/' + t0.dataset.id + '?download=1' && downloads[1] === '/api/photo/' + t2.dataset.id + '?download=1', downloads.join(' '));
    check('android: never requests a ZIP', downloads.every(u => u.indexOf('download-zip') < 0));
    const expand = t2.children.find(c => c.classList.contains('expand'));
    expand.click();
    $('vDownload').click();
    await sleep(200);
    check('android: viewer Download saves that one JPG', downloads.length === 3 && downloads[2] === '/api/photo/' + t2.dataset.id + '?download=1', downloads[2]);
    check('android: no press-and-hold hint on Android', $('vHint').hidden !== false);
  }
  console.log('DOM_HARNESS_' + (failures ? 'FAILED ' + failures : 'OK'));
  process.exit(failures ? 1 : 0);
}

(async () => {
  const initial = await getJson('/api/photos');
  vm.runInNewContext(script, sandbox, { filename: 'guest_gallery.inline.js' });
  await sleep(800);
  const grid = $('grid');
  check('initial load renders every photo', grid.children.length === initial.count, grid.children.length + ' tiles / ' + initial.count);
  check('title shows folder name', $('title').textContent === initial.folderName);
  check('no New badges on first load', grid.children.every(t => !hasBadge(t)));
  check('live pill online', !$('live').classList.contains('offline') && $('liveText').textContent === 'Live · Auto-refresh on');
  if (MODE !== 'desktop') { await platformFlow(grid); return; }

  const a = await getJson('/__test/add');
  const b = await getJson('/__test/add');
  await sleep(4700); // one 4 s poll cycle, no reload
  check('auto-refresh inserted 2 new photos without reload', grid.children.length === initial.count + 2, grid.children.length + ' tiles');
  check('newest photos are at the top in order', tileIds()[0] === String(b.id) && tileIds()[1] === String(a.id), tileIds().slice(0, 3).join(','));
  check('new tiles carry the New badge', hasBadge(grid.children[0]) && hasBadge(grid.children[1]) && !hasBadge(grid.children[2]));
  check('banner shows "2 new photos added · Live"', $('banner').classList.contains('show') && $('bannerText').textContent === '2 new photos added · Live', $('bannerText').textContent);
  check('header shows new count', $('newCount').textContent === ' · 2 new', $('newCount').textContent);
  $('banner').click();
  check('tapping banner hides it', !$('banner').classList.contains('show'));

  const t0 = grid.children[0], t2 = grid.children[2];
  t0.click();
  check('tap selects photo (ring + check state)', t0.classList.contains('selected') && t0.getAttribute('aria-pressed') === 'true');
  check('action bar shows "1 selected"', $('actionbar').classList.contains('show') && $('selCount').textContent === '1 selected');
  $('downloadBtn').click();
  check('1 selected -> direct photo download', downloads[0] === '/api/photo/' + t0.dataset.id + '?download=1', downloads[0]);
  t2.click();
  check('action bar shows "2 selected"', $('selCount').textContent === '2 selected');
  $('downloadBtn').click();
  check('2+ selected -> ZIP of only those ids', downloads[1] === '/api/download-zip?ids=' + t0.dataset.id + ',' + t2.dataset.id, downloads[1]);
  t2.click();
  check('tap again deselects', !t2.classList.contains('selected') && $('selCount').textContent === '1 selected');

  const expand = t2.children.find(c => c.classList.contains('expand'));
  expand.click();
  check('expand icon opens full-size preview (does not select)', $('viewer').classList.contains('show') && $('vImg').src === '/api/photo/' + t2.dataset.id && !t2.classList.contains('selected'));
  $('vSelect').click();
  check('select from preview', t2.classList.contains('selected') && $('vSelect').textContent === '✓ Selected');
  $('vClose').click();
  check('close preview', !$('viewer').classList.contains('show'));
  $('clearBtn').click();
  check('Clear empties selection and hides bar', $('selCount').textContent === '0 selected' && !$('actionbar').classList.contains('show'));

  await getJson('/__test/remove?id=' + a.id);
  $('refreshBtn').click();
  await sleep(700);
  check('manual Refresh syncs removals', !tileIds().includes(String(a.id)) && grid.children.length === initial.count + 1);

  t0.click();
  await getJson('/__test/switch-folder');
  const switched = await getJson('/api/photos');
  await sleep(4700);
  check('folder switch resets grid to the new folder', grid.children.length === switched.count && tileIds()[0] === String(switched.photos[0].id), grid.children.length + ' / ' + switched.count);
  check('folder switch updates title', $('title').textContent === switched.folderName, $('title').textContent);
  check('folder switch clears selection, New badges and banner', $('selCount').textContent === '0 selected' && grid.children.every(t => !hasBadge(t)) && !$('banner').classList.contains('show'));
  const c = await getJson('/__test/add');
  await sleep(4700);
  check('live updates continue in the new folder', tileIds()[0] === String(c.id) && hasBadge(grid.children[0]));

  console.log('DOM_HARNESS_' + (failures ? 'FAILED ' + failures : 'OK'));
  process.exit(failures ? 1 : 0);
})().catch(e => { console.log('FAIL  [dom] harness crashed: ' + (e && e.stack)); process.exit(1); });
