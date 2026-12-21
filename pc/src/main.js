// きなこプレイヤーPC — 安定ローダー（このファイルは自動更新の対象外・不変）
//
// 役割:
//  1. 実行するアプリコードの版を選ぶ
//       userData/code/<version>/  … 自動更新でダウンロードしたコード
//       <同梱>/app/               … インストーラー同梱コード（v0.1.2）
//     状態は userData/update-state.json
//       { currentVersion, previousVersion, pendingVersion, bootAttempts, failedVersion }
//     failedVersion は試し起動に失敗して捨てた版。同じ版を再ダウンロードしないための記録。
//     pendingVersion がある起動は「試し起動」: bootAttempts を増やしてから起動し、
//     アプリが markBootSuccess() を呼んだら pending -> current に昇格する。
//     成功しないまま次の起動で bootAttempts が 1 を超えたら、その版を捨てて
//     currentVersion にロールバックする。
//  2. 起動の約5秒後に1回だけ更新を確認する（メインプロセスのみ）。
//       https://raw.githubusercontent.com/memotan/kinako-player/main/pc/latest.json
//     ペイロードは base64 テキスト（.b64）で配り、デコード後の sha256 を検証してから
//     userData/code/<version>/ に置く。検証が全部通った時だけ pendingVersion を立て、
//     再起動するかダイアログで聞く。「あとで」でも次回起動時に自動で適用される。
//     ペイロードの path "app/renderer/app.js" は code/<version>/renderer/app.js になる
//     （先頭の app/ を剥がしてミラーする）。
//  3. userData 側コードは asar 内 node_modules を require できないので、
//     music-metadata と electron モジュールはローダーが読み込んで deps で渡す。
//
// テスト用: 環境変数 KINAKO_UPDATE_BASE で取得先ベースURLを差し替えられる。
// パス検証（pc/payload/ 配下のみ、.. 禁止など）は差し替え時も同じに効く。
'use strict';
const electron = require('electron');
const { app, dialog } = electron;
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const http = require('http');
const https = require('https');

const BUNDLED_VERSION = app.getVersion(); // package.json の version（同梱コードの版）
const DEFAULT_UPDATE_BASE = 'https://raw.githubusercontent.com/memotan/kinako-player/main/';
const UPDATE_BASE = process.env.KINAKO_UPDATE_BASE || DEFAULT_UPDATE_BASE;
const MANIFEST_PATH = 'pc/latest.json';
const MAX_MANIFEST_BYTES = 1024 * 1024;
const MAX_FILE_B64_BYTES = 8 * 1024 * 1024;
const MAX_FILES = 100;
const REQUIRED_FILES = ['main-app.js', 'preload.js', path.join('renderer', 'index.html')];

let userDataDir = null;
let state = null; // update-state.json の中身
let runningVersion = BUNDLED_VERSION;
let runningIsPendingTrial = false;
let bootSuccessMarked = false;

function log(msg) {
  const line = new Date().toISOString() + ' ' + msg + '\n';
  try { fs.appendFileSync(path.join(userDataDir, 'update.log'), line); } catch (e) { /* 無視 */ }
  console.log('[kinako-update] ' + msg);
}

function stateFile() { return path.join(userDataDir, 'update-state.json'); }
function codeRoot() { return path.join(userDataDir, 'code'); }
function codeDirFor(version) { return path.join(codeRoot(), version); }

function isValidVersion(v) {
  return typeof v === 'string' && /^\d+\.\d+\.\d+$/.test(v);
}
function cmpVersion(a, b) {
  const pa = a.split('.').map(Number);
  const pb = b.split('.').map(Number);
  for (let i = 0; i < 3; i++) {
    if (pa[i] !== pb[i]) return pa[i] < pb[i] ? -1 : 1;
  }
  return 0;
}

function loadState() {
  const fallback = {
    currentVersion: BUNDLED_VERSION,
    previousVersion: null,
    pendingVersion: null,
    bootAttempts: 0,
    failedVersion: null,
  };
  try {
    const raw = JSON.parse(fs.readFileSync(stateFile(), 'utf8'));
    return {
      currentVersion: isValidVersion(raw.currentVersion) ? raw.currentVersion : BUNDLED_VERSION,
      previousVersion: isValidVersion(raw.previousVersion) ? raw.previousVersion : null,
      pendingVersion: isValidVersion(raw.pendingVersion) ? raw.pendingVersion : null,
      bootAttempts: Number.isInteger(raw.bootAttempts) && raw.bootAttempts >= 0 ? raw.bootAttempts : 0,
      failedVersion: isValidVersion(raw.failedVersion) ? raw.failedVersion : null,
    };
  } catch (e) {
    return fallback;
  }
}
function saveState() {
  try {
    fs.mkdirSync(userDataDir, { recursive: true });
    fs.writeFileSync(stateFile(), JSON.stringify(state, null, 2), 'utf8');
  } catch (e) {
    console.error('[kinako-update] 状態を保存できなかった: ' + e.message);
  }
}

function codeDirUsable(dir) {
  return REQUIRED_FILES.every((rel) => {
    try { return fs.statSync(path.join(dir, rel)).isFile(); } catch (e) { return false; }
  });
}

// 実行するコードを選ぶ。戻り値 {version, dir, isPendingTrial}
function chooseCode() {
  if (state.pendingVersion) {
    const pendingDir = codeDirFor(state.pendingVersion);
    if (!codeDirUsable(pendingDir)) {
      log('pending v' + state.pendingVersion + ' のコードが見つからないので破棄する');
      state.pendingVersion = null;
      state.bootAttempts = 0;
      saveState();
    } else if (state.bootAttempts >= 1) {
      // 前回の試し起動で成功が記録されなかった → ロールバック
      log('v' + state.pendingVersion + ' は試し起動に失敗したので破棄し、v' +
        state.currentVersion + ' に戻す');
      try { fs.rmSync(pendingDir, { recursive: true, force: true }); } catch (e) { /* 無視 */ }
      state.failedVersion = state.pendingVersion;
      state.pendingVersion = null;
      state.bootAttempts = 0;
      saveState();
    } else {
      state.bootAttempts += 1;
      saveState();
      log('v' + state.pendingVersion + ' を試し起動する（試行 ' + state.bootAttempts + ' 回目）');
      return { version: state.pendingVersion, dir: pendingDir, isPendingTrial: true };
    }
  }
  const currentDir = codeDirFor(state.currentVersion);
  if (state.currentVersion !== BUNDLED_VERSION && codeDirUsable(currentDir)) {
    return { version: state.currentVersion, dir: currentDir, isPendingTrial: false };
  }
  if (state.currentVersion !== BUNDLED_VERSION) {
    log('current v' + state.currentVersion + ' のコードがないので同梱 v' + BUNDLED_VERSION + ' で起動する');
  }
  return { version: BUNDLED_VERSION, dir: path.join(__dirname, 'app'), isPendingTrial: false };
}

function cleanupOldCodeDirs() {
  const keep = new Set([state.currentVersion, state.previousVersion, state.pendingVersion].filter(Boolean));
  let entries = [];
  try { entries = fs.readdirSync(codeRoot()); } catch (e) { return; }
  for (const name of entries) {
    if (!keep.has(name)) {
      try { fs.rmSync(path.join(codeRoot(), name), { recursive: true, force: true }); } catch (e) { /* 無視 */ }
    }
  }
}

function markBootSuccess() {
  if (bootSuccessMarked) return;
  bootSuccessMarked = true;
  if (runningIsPendingTrial && state.pendingVersion === runningVersion) {
    if (state.currentVersion !== runningVersion) {
      state.previousVersion = state.currentVersion;
    }
    state.currentVersion = runningVersion;
    state.pendingVersion = null;
    log('v' + runningVersion + ' の起動成功を確認し、正式版にした');
  }
  state.bootAttempts = 0;
  saveState();
  cleanupOldCodeDirs();
  scheduleUpdateCheck();
}

// ---- 更新チェック ----

function fetchText(url, maxBytes) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch (e) { reject(new Error('URLが不正: ' + url)); return; }
    const lib = u.protocol === 'https:' ? https : (u.protocol === 'http:' ? http : null);
    if (!lib) { reject(new Error('対応していないプロトコル: ' + u.protocol)); return; }
    const req = lib.get(u, { headers: { 'User-Agent': 'kinako-player-pc/' + runningVersion } }, (res) => {
      if (res.statusCode !== 200) {
        res.resume();
        reject(new Error('HTTP ' + res.statusCode + ' : ' + url));
        return;
      }
      const chunks = [];
      let total = 0;
      res.on('data', (c) => {
        total += c.length;
        if (total > maxBytes) {
          req.destroy(new Error('大きすぎる: ' + url));
          return;
        }
        chunks.push(c);
      });
      res.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    });
    req.setTimeout(30000, () => req.destroy(new Error('タイムアウト: ' + url)));
    req.on('error', reject);
  });
}

// マニフェスト内の相対パス検証。取得先を差し替えたテスト時も同じ検証を通す。
function isSafeRelativePath(p) {
  if (typeof p !== 'string' || p.length === 0 || p.length > 300) return false;
  if (p.startsWith('/') || p.includes('\\') || p.includes('\0')) return false;
  if (!/^[A-Za-z0-9._/-]+$/.test(p)) return false;
  return p.split('/').every((seg) => seg !== '' && seg !== '.' && seg !== '..');
}

async function checkForUpdate() {
  const base = UPDATE_BASE.endsWith('/') ? UPDATE_BASE : UPDATE_BASE + '/';
  if (!process.env.KINAKO_UPDATE_BASE) {
    // 本番は raw.githubusercontent.com/memotan/kinako-player だけから取る
    const u = new URL(base);
    if (u.protocol !== 'https:' || u.hostname !== 'raw.githubusercontent.com' ||
        !u.pathname.startsWith('/memotan/kinako-player/')) {
      log('更新取得先が許可範囲外なので中止する');
      return;
    }
  }
  log('更新を確認する（実行中 v' + runningVersion + '）');
  const manifestText = await fetchText(base + MANIFEST_PATH, MAX_MANIFEST_BYTES);
  const manifest = JSON.parse(manifestText);
  const version = manifest.version;
  if (!isValidVersion(version)) throw new Error('マニフェストの version が不正');
  if (cmpVersion(version, runningVersion) <= 0) {
    log('新しい版はない（最新 v' + version + '）');
    return;
  }
  if (state.failedVersion === version) {
    log('v' + version + ' は以前試し起動に失敗した版なので取り直さない');
    return;
  }
  if (state.pendingVersion === version) {
    log('v' + version + ' はすでにダウンロード済みで次回起動待ち');
    return;
  }
  const files = manifest.files;
  if (!Array.isArray(files) || files.length === 0 || files.length > MAX_FILES) {
    throw new Error('マニフェストの files が不正');
  }
  // 先に全ファイルのパスを検証する
  const plan = files.map((f) => {
    if (!f || !isSafeRelativePath(f.path) || !f.path.startsWith('app/')) {
      throw new Error('不正なファイルパス: ' + (f && f.path));
    }
    if (!isSafeRelativePath(f.b64) || !f.b64.startsWith('pc/payload/')) {
      throw new Error('不正なペイロードパス: ' + (f && f.b64));
    }
    if (typeof f.sha256 !== 'string' || !/^[0-9a-f]{64}$/.test(f.sha256)) {
      throw new Error('不正な sha256: ' + f.path);
    }
    return { rel: f.path.slice('app/'.length), b64: f.b64, sha256: f.sha256 };
  });
  for (const req of REQUIRED_FILES) {
    const relPosix = req.split(path.sep).join('/');
    if (!plan.some((p) => p.rel === relPosix)) {
      throw new Error('必須ファイルがマニフェストにない: ' + relPosix);
    }
  }

  const tmpDir = path.join(codeRoot(), '.tmp-' + version + '-' + process.pid);
  fs.rmSync(tmpDir, { recursive: true, force: true });
  fs.mkdirSync(tmpDir, { recursive: true });
  try {
    for (const item of plan) {
      const b64Text = await fetchText(base + item.b64, MAX_FILE_B64_BYTES);
      const decoded = Buffer.from(b64Text.replace(/\s+/g, ''), 'base64');
      const actual = crypto.createHash('sha256').update(decoded).digest('hex');
      if (actual !== item.sha256) {
        throw new Error('sha256 が合わない: ' + item.rel);
      }
      const dest = path.join(tmpDir, ...item.rel.split('/'));
      fs.mkdirSync(path.dirname(dest), { recursive: true });
      fs.writeFileSync(dest, decoded);
    }
    if (!codeDirUsable(tmpDir)) throw new Error('ダウンロードしたコードが不完全');
    const finalDir = codeDirFor(version);
    fs.rmSync(finalDir, { recursive: true, force: true });
    fs.renameSync(tmpDir, finalDir);
  } catch (e) {
    try { fs.rmSync(tmpDir, { recursive: true, force: true }); } catch (err) { /* 無視 */ }
    throw e;
  }

  state.pendingVersion = version;
  state.bootAttempts = 0;
  saveState();
  log('v' + version + ' をダウンロードして検証した。次回起動で適用する');

  const notes = typeof manifest.notes === 'string' && manifest.notes.trim()
    ? '\n\n' + manifest.notes.trim().slice(0, 500)
    : '';
  const result = await dialog.showMessageBox({
    type: 'info',
    title: 'きなこプレイヤーPC',
    message: '新しいバージョン v' + version + ' があります。再起動して更新しますか？' + notes,
    buttons: ['再起動して更新', 'あとで'],
    defaultId: 0,
    cancelId: 1,
  });
  if (result.response === 0) {
    log('ユーザーが再起動して更新を選んだ');
    app.relaunch();
    app.exit(0);
  } else {
    log('ユーザーが「あとで」を選んだ。次回起動で適用する');
  }
}

let updateCheckScheduled = false;
function scheduleUpdateCheck() {
  if (updateCheckScheduled) return;
  updateCheckScheduled = true;
  setTimeout(() => {
    checkForUpdate().catch((e) => {
      // 失敗してもアプリはそのまま使い続けられる。ダイアログは出さない。
      log('更新チェック失敗: ' + e.message);
    });
  }, 5000);
}

// ---- 起動 ----

let mmPromise = null;
function loadMusicMetadata() {
  if (!mmPromise) mmPromise = import('music-metadata');
  return mmPromise;
}

function startApp(choice) {
  runningVersion = choice.version;
  runningIsPendingTrial = choice.isPendingTrial;
  const mainAppPath = path.join(choice.dir, 'main-app.js');
  log('v' + choice.version + ' を起動する: ' + mainAppPath);
  delete require.cache[require.resolve(mainAppPath)];
  const mod = require(mainAppPath);
  if (!mod || typeof mod.start !== 'function') {
    throw new Error('main-app.js に start() がない');
  }
  mod.start({
    electron,
    loadMusicMetadata,
    markBootSuccess,
    appVersion: choice.version,
    codeDir: choice.dir,
  });
}

function boot() {
  userDataDir = app.getPath('userData');
  state = loadState();
  const choice = chooseCode();
  try {
    startApp(choice);
  } catch (e) {
    log('起動に失敗した: ' + (e && e.stack ? e.stack : e));
    if (choice.isPendingTrial) {
      // bootAttempts は記録済み。再起動すれば chooseCode がロールバックする。
      log('試し起動の失敗。再起動して前の版に戻す');
      app.relaunch();
      app.exit(0);
      return;
    }
    const bundledDir = path.join(__dirname, 'app');
    if (choice.dir !== bundledDir) {
      // ダウンロード済みコードが壊れている場合は同梱コードで開く
      log('同梱コード v' + BUNDLED_VERSION + ' で開き直す');
      state.currentVersion = BUNDLED_VERSION;
      saveState();
      try {
        startApp({ version: BUNDLED_VERSION, dir: bundledDir, isPendingTrial: false });
        return;
      } catch (e2) {
        log('同梱コードでも起動できなかった: ' + (e2 && e2.stack ? e2.stack : e2));
      }
    }
    dialog.showErrorBox('きなこプレイヤーPC', '起動できませんでした。\n' + e.message);
    app.exit(1);
  }
}

app.whenReady().then(boot);
