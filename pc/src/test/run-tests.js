// きなこプレイヤーPC 統合テスト（Linux Electron + Xvfb + CDP）
// 使い方: node test/run-tests.js
//  - 回帰: 行レイアウト / アーティスト・アルバム単クリック / 戻る / 曲ダブルクリック再生
//  - v0.1.3: 「元のaac」フォルダのスキャン除外 / Disc フォルダごとのアルバム分け表示
//  - 更新: ローカルHTTPで v0.1.9 ペイロードを配り、再起動後に適用・昇格を確認
//  - ロールバック: 起動で例外を投げる v0.1.10 を配り、前の版に戻ることを確認
//  - 破損: sha256 不一致ペイロードが拒否されることを確認
'use strict';
const fs = require('fs');
const path = require('path');
const http = require('http');
const { spawn, execFileSync } = require('child_process');

const ROOT = path.join(__dirname, '..');
const ELECTRON = path.join(ROOT, 'node_modules', 'electron', 'dist', 'electron');
const WORK = fs.mkdtempSync('/tmp/kinako-pc-test-');
const results = [];
function check(name, ok, detail) {
  results.push({ name, ok, detail: detail || '' });
  console.log((ok ? 'PASS' : 'FAIL') + ' ' + name + (detail ? ' — ' + detail : ''));
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---------- フィクスチャ音楽（WAV）と状態 ----------
function writeWav(file, freq, secs) {
  const rate = 22050, n = rate * (secs || 3);
  const buf = Buffer.alloc(44 + n * 2);
  buf.write('RIFF', 0); buf.writeUInt32LE(36 + n * 2, 4); buf.write('WAVEfmt ', 8);
  buf.writeUInt32LE(16, 16); buf.writeUInt16LE(1, 20); buf.writeUInt16LE(1, 22);
  buf.writeUInt32LE(rate, 24); buf.writeUInt32LE(rate * 2, 28);
  buf.writeUInt16LE(2, 32); buf.writeUInt16LE(16, 34);
  buf.write('data', 36); buf.writeUInt32LE(n * 2, 40);
  for (let i = 0; i < n; i++) {
    buf.writeInt16LE(Math.round(Math.sin(2 * Math.PI * freq * i / rate) * 8000), 44 + i * 2);
  }
  fs.writeFileSync(file, buf);
}
const musicDir = path.join(WORK, 'music');
fs.mkdirSync(musicDir, { recursive: true });
const trackDefs = [
  ['song1.wav', 'テスト曲1', 'アーティストA', 'アルバムX', 440],
  ['song2.wav', 'テスト曲2', 'アーティストA', 'アルバムX', 550],
  ['song3.wav', 'テスト曲3', 'アーティストB', 'アルバムY', 660],
  ['song4.wav', 'テスト曲4', 'アーティストB', 'アルバムY', 770],
];
const tracks = trackDefs.map(([file, title, artist, album, freq], i) => {
  const p = path.join(musicDir, file);
  const secs = i === 0 ? 30 : 3; // 1曲目は5秒送り・戻しの確認用に長くする
  writeWav(p, freq, secs);
  return {
    path: p, fileUrl: 'file://' + p, title, artist, album,
    trackNo: (i % 2) + 1, duration: secs,
  };
});
// Disc 分け / スキャン除外フィクスチャ
const discMusicDir = path.join(WORK, 'disc-music');
for (const rel of [
  'JOY2/Disc1/d1a.wav', 'JOY2/Disc1/d1b.wav', 'JOY2/Disc2/d2.wav',
  'JOY2/Bonus Disc/bonus.wav', 'Normal/normal.wav',
  'Normal/元のaac/old.wav', 'Deep/Nest/元のaac/old2.wav',
]) {
  const full = path.join(discMusicDir, rel);
  fs.mkdirSync(path.dirname(full), { recursive: true });
  writeWav(full, 440);
}
function seedState(userData) {
  fs.mkdirSync(userData, { recursive: true });
  fs.writeFileSync(path.join(userData, 'kinako-data.json'), JSON.stringify({
    folder: musicDir, tracks, playlists: [], ratings: {},
    sortMode: 'album', shuffle: false, repeat: 0, volume: 80,
    lastPath: null, lastPos: 0,
  }));
}

// ---------- ペイロード用フィクスチャリポジトリ ----------
function makeRepo(name, version, mutate) {
  const appCopy = path.join(WORK, name + '-app');
  fs.cpSync(path.join(ROOT, 'app'), appCopy, { recursive: true });
  if (mutate) mutate(appCopy);
  const repo = path.join(WORK, name + '-repo');
  execFileSync('node', [path.join(ROOT, 'tools', 'make-payload.js'),
    version, repo, 'テスト用 v' + version, appCopy], { stdio: 'pipe' });
  return repo;
}
const repoBundled = makeRepo('bundled', '0.1.4', null);
const repoNext = makeRepo('next', '0.1.9', (appCopy) => {
  const idx = path.join(appCopy, 'renderer', 'index.html');
  fs.writeFileSync(idx, fs.readFileSync(idx, 'utf8')
    .replace('<title>きなこプレイヤーPC</title>', '<title>きなこプレイヤーPC [v0.1.9-test-marker]</title>'));
});
const repoBroken = makeRepo('broken', '0.1.10', (appCopy) => {
  fs.writeFileSync(path.join(appCopy, 'main-app.js'),
    "'use strict';\nmodule.exports = { start() { throw new Error('テスト用: 起動失敗'); } };\n");
});
const repoCorrupt = makeRepo('corrupt', '0.1.9', null);
{
  const mf = path.join(repoCorrupt, 'pc', 'latest.json');
  const manifest = JSON.parse(fs.readFileSync(mf, 'utf8'));
  manifest.files[0].sha256 = '0'.repeat(64);
  fs.writeFileSync(mf, JSON.stringify(manifest, null, 2));
}

// ---------- 静的HTTPサーバー（root を差し替え可能） ----------
let serveRoot = repoBundled;
const server = http.createServer((req, res) => {
  const rel = decodeURIComponent(req.url.split('?')[0]).replace(/^\/+/, '');
  const file = path.join(serveRoot, rel);
  if (!file.startsWith(serveRoot) || !fs.existsSync(file) || !fs.statSync(file).isFile()) {
    res.writeHead(404); res.end('not found'); return;
  }
  res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' });
  fs.createReadStream(file).pipe(res);
});

// ---------- Electron 起動 + CDP ----------
let portSeq = 19330;
async function launch(userData) {
  const port = portSeq++;
  const proc = spawn(ELECTRON, [
    ROOT, '--no-sandbox', '--disable-gpu',
    '--autoplay-policy=no-user-gesture-required',
    '--remote-debugging-port=' + port,
    '--user-data-dir=' + userData,
  ], {
    env: {
      ...process.env,
      DISPLAY: process.env.DISPLAY,
      KINAKO_UPDATE_BASE: 'http://127.0.0.1:' + server.address().port + '/',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let out = '';
  proc.stdout.on('data', (d) => { out += d; });
  proc.stderr.on('data', (d) => { out += d; });
  const handle = { proc, port, log: () => out };
  handle.page = await waitForPage(port, 30000);
  return handle;
}
async function waitForPage(port, timeoutMs) {
  const deadline = Date.now() + timeoutMs;
  let lastErr = null;
  while (Date.now() < deadline) {
    try {
      const list = await (await fetch('http://127.0.0.1:' + port + '/json/list')).json();
      const page = list.find((t) => t.type === 'page' && t.webSocketDebuggerUrl);
      if (page) return connectCdp(page.webSocketDebuggerUrl);
    } catch (e) { lastErr = e; }
    await sleep(400);
  }
  throw new Error('CDPページが現れない (port ' + port + '): ' + lastErr);
}
function connectCdp(wsUrl) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(wsUrl);
    let id = 0;
    const pending = new Map();
    ws.onmessage = (ev) => {
      const msg = JSON.parse(ev.data);
      if (msg.id && pending.has(msg.id)) {
        const { resolve: res, reject: rej } = pending.get(msg.id);
        pending.delete(msg.id);
        if (msg.error) rej(new Error(JSON.stringify(msg.error)));
        else res(msg.result);
      }
    };
    ws.onerror = (e) => reject(new Error('CDP WS error'));
    ws.onopen = () => {
      const send = (method, params) => new Promise((res, rej) => {
        const mid = ++id;
        pending.set(mid, { resolve: res, reject: rej });
        ws.send(JSON.stringify({ id: mid, method, params: params || {} }));
      });
      resolve({
        ws,
        async eval(expr) {
          const r = await send('Runtime.evaluate', {
            expression: expr, returnByValue: true, awaitPromise: true,
          });
          if (r.exceptionDetails) {
            throw new Error('eval失敗: ' + expr + ' -> ' +
              (r.exceptionDetails.exception && r.exceptionDetails.exception.description));
          }
          return r.result.value;
        },
        async waitFor(expr, timeoutMs, label) {
          const deadline = Date.now() + (timeoutMs || 15000);
          while (Date.now() < deadline) {
            try { if (await this.eval(expr)) return true; } catch (e) { /* 遷移中 */ }
            await sleep(300);
          }
          throw new Error('waitFor timeout: ' + (label || expr));
        },
      });
    };
  });
}
async function stop(handle) {
  try { handle.page.ws.close(); } catch (e) { /* 無視 */ }
  if (handle.proc.exitCode === null) {
    handle.proc.kill('SIGKILL');
    await Promise.race([
      new Promise((r) => handle.proc.once('exit', r)), sleep(5000),
    ]);
  }
  await sleep(500);
}
function readUpdateState(userData) {
  try {
    return JSON.parse(fs.readFileSync(path.join(userData, 'update-state.json'), 'utf8'));
  } catch (e) { return null; }
}
async function waitForState(userData, pred, timeoutMs, label) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const s = readUpdateState(userData);
    if (s && pred(s)) return s;
    await sleep(400);
  }
  throw new Error('update-state timeout: ' + label + ' last=' +
    JSON.stringify(readUpdateState(userData)));
}

async function main() {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  console.log('workdir: ' + WORK + ' server port: ' + server.address().port);

  // ===== A. 回帰テスト（更新なし: latest=0.1.8） =====
  serveRoot = repoBundled;
  const udA = path.join(WORK, 'ud-a');
  seedState(udA);
  let h = await launch(udA);
  await h.page.waitFor("document.getElementById('version').textContent === 'v0.1.8'", 15000, 'version label');
  check('A1 版表示が v0.1.8', true);
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length >= 4", 15000, 'rows');
  const tops = await h.page.eval(
    "Array.from(document.querySelectorAll('#listSpacer .row')).map(el => Math.round(el.getBoundingClientRect().top))");
  const distinct = new Set(tops).size === tops.length &&
    tops.every((t, i) => i === 0 || t > tops[i - 1]);
  check('A2 行の縦位置が全部 distinct で単調増加', distinct, 'tops=' + JSON.stringify(tops));

  await h.page.eval("document.querySelector('[data-tab=\"artists\"]').click()");
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length === 2", 10000, 'artist rows');
  const artistName = await h.page.eval(
    "document.querySelector('#listSpacer .row .rowTitle').textContent");
  await h.page.eval("document.querySelector('#listSpacer .row').click()");
  await h.page.waitFor("!document.getElementById('detailBar').classList.contains('hidden')", 10000, 'detail open');
  const detailTitle = await h.page.eval("document.getElementById('detailTitle').textContent");
  const detailRows = await h.page.eval("document.querySelectorAll('#listSpacer .row').length");
  check('A3 アーティスト単クリックで詳細が開く',
    detailTitle === artistName && detailRows === 2,
    'artist=' + artistName + ' detail=' + detailTitle + ' rows=' + detailRows);
  await h.page.eval("document.getElementById('backBtn').click()");
  await h.page.waitFor("document.getElementById('detailBar').classList.contains('hidden')", 10000, 'back');
  check('A4 戻るボタンで一覧に戻る', true);

  await h.page.eval("document.querySelector('[data-tab=\"albums\"]').click()");
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length === 2", 10000, 'album rows');
  await h.page.eval("document.querySelector('#listSpacer .row').click()");
  await h.page.waitFor("!document.getElementById('detailBar').classList.contains('hidden')", 10000, 'album detail');
  const albumRows = await h.page.eval("document.querySelectorAll('#listSpacer .row').length");
  check('A5 アルバム単クリックで詳細が開く', albumRows === 2, 'rows=' + albumRows);
  await h.page.eval("document.getElementById('backBtn').click()");
  await h.page.eval("document.querySelector('[data-tab=\"songs\"]').click()");
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length >= 4", 10000, 'song rows');
  const firstTitle = await h.page.eval(
    "document.querySelector('#listSpacer .row .rowTitle').textContent");
  await h.page.eval("document.querySelector('#listSpacer .row').click()");
  await sleep(150);
  await h.page.eval("document.querySelector('#listSpacer .row').click()");
  await h.page.waitFor("!document.getElementById('audio').paused", 10000, 'playing');
  const npTitle = await h.page.eval("document.getElementById('npTitle').textContent");
  check('A6 曲ダブルクリックで再生される', npTitle === firstTitle,
    'npTitle=' + npTitle + ' expected=' + firstTitle);

  // v0.1.8: 5秒送り・戻しボタンと左右矢印キー
  await h.page.eval("(() => { const a = document.getElementById('audio');" +
    " a.pause(); a.currentTime = 10; })()");
  await h.page.waitFor("Math.abs(document.getElementById('audio').currentTime - 10) < 0.5",
    10000, 'seek to 10');
  await h.page.eval("document.getElementById('back5Btn').click()");
  await sleep(400);
  const tBack = await h.page.eval("document.getElementById('audio').currentTime");
  check('A6h 5秒戻すボタンで約5秒戻る', Math.abs(tBack - 5) < 0.6, 't=' + tBack);
  await h.page.eval("document.getElementById('fwd5Btn').click()");
  await sleep(400);
  const tFwd = await h.page.eval("document.getElementById('audio').currentTime");
  check('A6i 5秒送るボタンで約5秒進む', Math.abs(tFwd - 10) < 0.6, 't=' + tFwd);
  await h.page.eval("document.dispatchEvent(new KeyboardEvent('keydown'," +
    " { key: 'ArrowRight', bubbles: true }))");
  await sleep(400);
  const tKeyR = await h.page.eval("document.getElementById('audio').currentTime");
  await h.page.eval("document.dispatchEvent(new KeyboardEvent('keydown'," +
    " { key: 'ArrowLeft', bubbles: true }))");
  await sleep(400);
  const tKeyL = await h.page.eval("document.getElementById('audio').currentTime");
  check('A6j 左右矢印キーで5秒送り・戻しができる',
    Math.abs(tKeyR - 15) < 0.6 && Math.abs(tKeyL - 10) < 0.6,
    'right=' + tKeyR + ' left=' + tKeyL);
  // v0.1.8: 全体ショートカット（F4/F5）が登録できている
  const hk = await h.page.eval('window.kinako.getHotkeyStatus()');
  check('A6l 全体ショートカット2件（F4/F5）が登録できている',
    hk && Array.isArray(hk.failed) && hk.failed.length === 0,
    JSON.stringify(hk));
  await h.page.eval("document.getElementById('audio').play()");
  await h.page.waitFor("!document.getElementById('audio').paused", 10000, 'resume');

  // v0.1.4〜v0.1.6: ミニモード（小さい常時最前面ウィンドウ）への切り替えと復元
  const sizeBefore = await h.page.eval('[window.innerWidth, window.innerHeight]');
  await h.page.eval("document.getElementById('miniBtn').click()");
  await h.page.waitFor("document.body.classList.contains('mini')", 10000, 'mini on');
  await sleep(600);
  const miniState = await h.page.eval(
    "({w: window.innerWidth, h: window.innerHeight," +
    " listHidden: getComputedStyle(document.querySelector('main')).display === 'none'," +
    " restoreVisible: getComputedStyle(document.getElementById('miniRestoreBtn')).display !== 'none'," +
    " title: document.getElementById('npTitle').textContent," +
    " artist: document.getElementById('npArtist').textContent," +
    " titleLeft: Math.round(document.getElementById('npTitle').getBoundingClientRect().left)," +
    " seekTop: Math.round(document.getElementById('seekRow').getBoundingClientRect().top)," +
    " seekBottom: Math.round(document.getElementById('seekRow').getBoundingClientRect().bottom)," +
    " back5Visible: document.getElementById('back5Btn').getBoundingClientRect().width > 0," +
    " fwd5Visible: document.getElementById('fwd5Btn').getBoundingClientRect().width > 0," +
    " controlsRight: Math.round(document.getElementById('npControls').getBoundingClientRect().right)})");
  check('A6b ミニ化で窓が小さくなり一覧が消えて戻すボタンが出る',
    miniState.w <= 360 && miniState.h <= 210 && miniState.listHidden &&
    miniState.restoreVisible && miniState.title.length > 0,
    JSON.stringify(miniState) + ' before=' + JSON.stringify(sizeBefore));
  check('A6g ミニの初期高さで再生バーが窓の中に見える',
    miniState.seekTop >= 0 && miniState.seekBottom <= miniState.h,
    JSON.stringify(miniState));
  check('A6k ミニでも5秒送り・戻しボタンが見えて窓からはみ出さない',
    miniState.back5Visible && miniState.fwd5Visible &&
    miniState.controlsRight <= miniState.w,
    JSON.stringify(miniState));
  check('A6f ミニではアーティスト名だけで左余白がある',
    miniState.artist === 'アーティストA' && miniState.titleLeft >= 14,
    JSON.stringify(miniState));
  const miniIpc = await h.page.eval('window.kinako.setMiniMode(true, null)');
  check('A6e ミニ中は常時最前面フラグが立っている',
    miniIpc && miniIpc.mini === true && miniIpc.alwaysOnTop === true,
    JSON.stringify(miniIpc));
  await h.page.eval("document.getElementById('miniRestoreBtn').click()");
  await h.page.waitFor("!document.body.classList.contains('mini')", 10000, 'mini off');
  await sleep(600);
  const sizeAfter = await h.page.eval('[window.innerWidth, window.innerHeight]');
  check('A6c 戻すと元の大きさに戻る',
    Math.abs(sizeAfter[0] - sizeBefore[0]) <= 2 &&
    Math.abs(sizeAfter[1] - sizeBefore[1]) <= 2,
    'before=' + JSON.stringify(sizeBefore) + ' after=' + JSON.stringify(sizeAfter));
  // ミニ位置が状態ファイルに保存される
  await sleep(1200);
  const savedState = JSON.parse(fs.readFileSync(
    path.join(udA, 'kinako-data.json'), 'utf8'));
  check('A6d ミニウィンドウ位置が保存される',
    !!(savedState.miniPos && typeof savedState.miniPos.x === 'number'),
    'miniPos=' + JSON.stringify(savedState.miniPos));

  // v0.1.3: 実スキャンで「元のaac」除外と Disc 分け表示を確認
  await h.page.eval('scanFolder(' + JSON.stringify(discMusicDir) + ')');
  await h.page.waitFor(
    "document.getElementById('folderLabel').textContent.includes('5曲')",
    15000, 'disc scan done');
  check('A7 スキャンで「元のaac」配下2曲が除外され5曲になる', true);
  await h.page.eval("document.querySelector('[data-tab=\"albums\"]').click()");
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length === 4",
    10000, 'disc album rows');
  const albumTitles = await h.page.eval(
    "Array.from(document.querySelectorAll('#listSpacer .row .rowTitle')).map(el => el.textContent)");
  check('A8 アルバムが Disc ごとに分かれて Disc 順に並ぶ（Bonus Disc が最後）',
    JSON.stringify(albumTitles) === JSON.stringify([
      '不明なアルバム', '不明なアルバム Disc1',
      '不明なアルバム Disc2', '不明なアルバム Bonus Disc']),
    'titles=' + JSON.stringify(albumTitles));
  await h.page.eval("document.querySelectorAll('#listSpacer .row')[1].click()");
  await h.page.waitFor("!document.getElementById('detailBar').classList.contains('hidden')",
    10000, 'disc detail');
  const discDetailTitle = await h.page.eval("document.getElementById('detailTitle').textContent");
  const discDetailRows = await h.page.eval("document.querySelectorAll('#listSpacer .row').length");
  check('A9 Disc1 の詳細には Disc1 の2曲だけが入る',
    discDetailTitle === '不明なアルバム Disc1' && discDetailRows === 2,
    'title=' + discDetailTitle + ' rows=' + discDetailRows);
  await h.page.eval("document.getElementById('backBtn').click()");
  await h.page.eval("(() => { const el = document.getElementById('search');" +
    " el.value = 'bonus disc'; el.dispatchEvent(new Event('input', { bubbles: true })); })()");
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length === 1",
    10000, 'bonus search');
  const searchTitle = await h.page.eval(
    "document.querySelector('#listSpacer .row .rowTitle').textContent");
  check('A10 検索「bonus disc」で Bonus Disc アルバムが当たる',
    searchTitle === '不明なアルバム Bonus Disc', 'title=' + searchTitle);
  await h.page.eval("(() => { const el = document.getElementById('search');" +
    " el.value = ''; el.dispatchEvent(new Event('input', { bubbles: true })); })()");
  await h.page.eval("document.querySelector('[data-tab=\"artists\"]').click()");
  await h.page.waitFor("document.querySelectorAll('#listSpacer .row').length === 1",
    10000, 'artist row after disc scan');
  const artistSub = await h.page.eval(
    "document.querySelector('#listSpacer .row .rowSub').textContent");
  check('A11 アーティスト一覧のアルバム数も Disc 分け後の4になる',
    artistSub.includes('4アルバム'), 'sub=' + artistSub);
  await stop(h);

  // ===== B. 更新シミュレーション v0.1.8 -> v0.1.9 =====
  serveRoot = repoNext;
  const udB = path.join(WORK, 'ud-b');
  seedState(udB);
  h = await launch(udB);
  await h.page.waitFor("document.getElementById('version').textContent === 'v0.1.8'", 15000, 'v0.1.3 boot');
  const stB1 = await waitForState(udB, (s) => s.pendingVersion === '0.1.9', 30000, 'pending 0.1.9');
  check('B1 v0.1.9 をダウンロードし pending になった', true, JSON.stringify(stB1));
  check('B2 code/0.1.9 にコードが展開された',
    fs.existsSync(path.join(udB, 'code', '0.1.9', 'main-app.js')) &&
    fs.existsSync(path.join(udB, 'code', '0.1.9', 'renderer', 'index.html')));
  await stop(h); // ダイアログで「あとで」を選んだ相当（次回起動で適用）
  h = await launch(udB);
  await h.page.waitFor("document.getElementById('version').textContent === 'v0.1.9'", 15000, 'v0.1.9 boot');
  const titleB = await h.page.eval('document.title');
  check('B3 再起動後に v0.1.9 コードが実行されている',
    titleB.includes('v0.1.9-test-marker'), 'title=' + titleB);
  const stB2 = await waitForState(udB,
    (s) => s.currentVersion === '0.1.9' && !s.pendingVersion, 15000, 'promoted');
  check('B4 起動成功で current に昇格した',
    stB2.previousVersion === '0.1.8', JSON.stringify(stB2));

  // ===== C. ロールバック v0.1.10（起動で例外） =====
  serveRoot = repoBroken;
  // h は v0.1.9 で起動中。更新チェックは起動時1回だけなので再起動して取りに行く
  await stop(h);
  h = await launch(udB);
  await h.page.waitFor("document.getElementById('version').textContent === 'v0.1.9'", 15000, 'v0.1.9 again');
  await waitForState(udB, (s) => s.pendingVersion === '0.1.10', 30000, 'pending 0.1.10');
  check('C1 壊れた v0.1.10 もダウンロード自体は pending になる', true);
  await stop(h);
  h = await launch(udB); // 試し起動 -> 例外 -> ローダーが再起動 -> ロールバック
  await h.page.waitFor("document.getElementById('version').textContent === 'v0.1.9'", 30000, 'rollback boot');
  const stC = await waitForState(udB,
    (s) => s.currentVersion === '0.1.9' && !s.pendingVersion &&
      s.failedVersion === '0.1.10', 15000, 'rollback state');
  check('C2 試し起動失敗で v0.1.9 にロールバックし画面が開いた',
    stC.currentVersion === '0.1.9' && !stC.pendingVersion &&
    stC.failedVersion === '0.1.10' &&
    !fs.existsSync(path.join(udB, 'code', '0.1.10')),
    JSON.stringify(stC));
  await sleep(8000); // 更新チェック（5秒後）が走っても取り直さないこと
  const stC2 = readUpdateState(udB);
  check('C3 失敗した版は再ダウンロードされない', !stC2.pendingVersion, JSON.stringify(stC2));
  await stop(h);

  // ===== D. 破損ペイロード（sha256 不一致） =====
  serveRoot = repoCorrupt;
  const udD = path.join(WORK, 'ud-d');
  seedState(udD);
  h = await launch(udD);
  await h.page.waitFor("document.getElementById('version').textContent === 'v0.1.8'", 15000, 'v0.1.3 boot D');
  await sleep(9000); // チェック+ダウンロード試行が終わるまで
  const stD = readUpdateState(udD);
  const logD = fs.readFileSync(path.join(udD, 'update.log'), 'utf8');
  check('D1 sha256 不一致は拒否され pending が立たない',
    (!stD || !stD.pendingVersion) &&
    !fs.existsSync(path.join(udD, 'code', '0.1.9')) &&
    logD.includes('sha256 が合わない'),
    'state=' + JSON.stringify(stD));
  const verD = await h.page.eval("document.getElementById('version').textContent");
  check('D2 拒否後もアプリは v0.1.8 で動き続ける', verD === 'v0.1.8', 'version=' + verD);
  await stop(h);

  server.close();
  const failed = results.filter((r) => !r.ok);
  console.log('\n' + (results.length - failed.length) + '/' + results.length + ' passed. workdir=' + WORK);
  process.exit(failed.length ? 1 : 0);
}

main().catch((e) => {
  console.error('TEST ERROR: ' + (e && e.stack ? e.stack : e));
  process.exit(2);
});
