// きなこプレイヤーPC — アプリ本体（自動更新の対象）
// ローダー（../main.js）が start(deps) を呼ぶ。
// deps: { electron, loadMusicMetadata, markBootSuccess, appVersion, codeDir }
// このファイルは userData/code/<version>/ から実行されることがあるため、
// asar 内 node_modules を直接 require / import しないこと。
'use strict';
const fs = require('fs');
const path = require('path');
const { pathToFileURL } = require('url');

const AUDIO_EXTS = new Set(['.mp3', '.flac', '.m4a', '.wav', '.ogg', '.opus', '.aac']);

// スキャンから除外するフォルダ名（完全一致のみ）。
// 音楽整理で元の .aac を退避する「元のaac」フォルダを再スキャンで
// 拾い直さないため（v0.1.3）。似た名前（元のaac2 / 元のAAC など）は除外しない。
const EXCLUDED_DIR_NAMES = new Set(['元のaac']);

// root 以下を再帰的に走査して音声ファイルを集める。
// 「元のaac」という名前のフォルダは、どの深さにあっても中に入らない。
// root 自体がその名前の場合も集めない。
async function collectAudioFiles(root, out) {
  if (EXCLUDED_DIR_NAMES.has(path.basename(root))) return;
  let entries;
  try {
    entries = await fs.promises.readdir(root, { withFileTypes: true });
  } catch (e) {
    return;
  }
  for (const entry of entries) {
    const full = path.join(root, entry.name);
    if (entry.isDirectory()) {
      if (EXCLUDED_DIR_NAMES.has(entry.name)) continue;
      await collectAudioFiles(full, out);
    } else if (entry.isFile() && AUDIO_EXTS.has(path.extname(entry.name).toLowerCase())) {
      out.push(full);
    }
  }
}

function cleanTitle(rawTitle, filePath) {
  const fallback = path.basename(filePath, path.extname(filePath));
  if (!rawTitle) return fallback;
  const t = String(rawTitle).trim();
  if (!t) return fallback;
  if (t.includes('\ufffd')) return fallback; // 置換文字 = 文字化け
  if (/^トラック\s*#?\s*\d*$/.test(t)) return fallback;
  if (/^\d+$/.test(t)) return fallback;
  return t;
}

async function readTrack(mm, filePath) {
  let title = null;
  let artist = null;
  let album = null;
  let trackNo = 0;
  let discNo = 0;
  let discOf = 0;
  let duration = 0;
  try {
    const meta = await mm.parseFile(filePath, { duration: false, skipCovers: true });
    const c = meta.common || {};
    title = c.title || null;
    artist = c.artist || (Array.isArray(c.artists) ? c.artists[0] : null) || null;
    album = c.album || null;
    trackNo = (c.track && c.track.no) || 0;
    // Disc 分け用（music-metadata では common.disk.no / disk.of）
    discNo = (c.disk && c.disk.no) || 0;
    discOf = (c.disk && c.disk.of) || 0;
    duration = (meta.format && meta.format.duration) || 0;
  } catch (e) {
    // タグが読めなくてもファイル名で表示して再生はできるようにする
  }
  return {
    path: filePath,
    fileUrl: pathToFileURL(filePath).href,
    title: cleanTitle(title, filePath),
    artist: artist && String(artist).trim() ? String(artist).trim() : '不明なアーティスト',
    album: album && String(album).trim() ? String(album).trim() : '不明なアルバム',
    trackNo: trackNo || 0,
    discNo: discNo || 0,
    discOf: discOf || 0,
    duration: duration || 0,
  };
}

function start(deps) {
  const { app, BrowserWindow, dialog, ipcMain, globalShortcut } = deps.electron;
  const codeDir = deps.codeDir;
  let mainWindow = null;

  // ---- ミニモード（v0.1.4）: 小さい常時最前面ウィンドウ ----
  // v0.1.6: 高さ150だと再生バーが窓の外に隠れたため190にし、最小高さも同じにした
  const MINI_SIZE = { width: 340, height: 190 };
  const MINI_MIN = { width: 280, height: 190 };
  const NORMAL_MIN = { width: 760, height: 520 };
  let miniMode = false;
  let normalBounds = null; // ミニ化直前の通常ウィンドウの位置と大きさ

  function stateFilePath() {
    return path.join(app.getPath('userData'), 'kinako-data.json');
  }

  function createWindow() {
    mainWindow = new BrowserWindow({
      width: 1080,
      height: 760,
      minWidth: 760,
      minHeight: 520,
      backgroundColor: '#10142a',
      title: 'きなこプレイヤーPC',
      autoHideMenuBar: true,
      webPreferences: {
        preload: path.join(codeDir, 'preload.js'),
        contextIsolation: true,
        nodeIntegration: false,
      },
    });
    // ウィンドウが開いて画面が読み込めたら「起動成功」をローダーに伝える。
    // 試し起動中なら、この時点で新しい版が正式版になる。
    mainWindow.webContents.once('did-finish-load', () => {
      deps.markBootSuccess();
    });
    mainWindow.loadFile(path.join(codeDir, 'renderer', 'index.html'));
    // ミニ中にドラッグで動かしたら位置をレンダラーへ知らせる（次回の復元用）
    mainWindow.on('moved', () => {
      if (!miniMode || mainWindow.isDestroyed()) return;
      const b = mainWindow.getBounds();
      if (!mainWindow.webContents.isDestroyed()) {
        mainWindow.webContents.send('mini-moved', { x: b.x, y: b.y });
      }
    });
  }

  createWindow();

  // ---- 全体ショートカット（v0.1.8）----
  // MuseScore など他のアプリが前面でも 5秒送り・戻しができる。
  // 本人が MuseScore のショートカット一覧を確認して選んだ F4 / F5 だけを登録する。
  const HOTKEYS = [
    ['F4', 'back5'],
    ['F5', 'fwd5'],
  ];
  const hotkeyFailed = [];
  if (globalShortcut) {
    for (const [accel, action] of HOTKEYS) {
      let ok = false;
      try {
        ok = globalShortcut.register(accel, () => {
          if (mainWindow && !mainWindow.isDestroyed() &&
              !mainWindow.webContents.isDestroyed()) {
            mainWindow.webContents.send('global-hotkey', action);
          }
        });
      } catch (e) { ok = false; }
      if (!ok) hotkeyFailed.push(accel);
    }
  } else {
    hotkeyFailed.push(...HOTKEYS.map(([a]) => a));
  }
  ipcMain.handle('get-hotkey-status', async () => ({ failed: hotkeyFailed }));
  app.on('will-quit', () => {
    try { if (globalShortcut) globalShortcut.unregisterAll(); } catch (e) { /* 無視 */ }
  });

  app.on('window-all-closed', () => app.quit());
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });

  // ---- 実行中のコードの版（画面表示用） ----
  ipcMain.handle('get-version', async () => deps.appVersion);

  // ---- ミニモード切り替え ----
  // 同じウィンドウ・同じレンダラーのまま大きさと最前面だけを変えるので、
  // 再生は途切れない。戻すときはミニ化直前の位置と大きさに復元する。
  ipcMain.handle('set-mini-mode', async (_event, enabled, savedPos) => {
    if (!mainWindow || mainWindow.isDestroyed()) return null;
    if (enabled && !miniMode) {
      normalBounds = mainWindow.getBounds();
      const pos = (savedPos && typeof savedPos.x === 'number' && typeof savedPos.y === 'number')
        ? savedPos : { x: normalBounds.x, y: normalBounds.y };
      miniMode = true;
      mainWindow.setMinimumSize(MINI_MIN.width, MINI_MIN.height);
      mainWindow.setAlwaysOnTop(true);
      mainWindow.setBounds({ x: Math.round(pos.x), y: Math.round(pos.y),
        width: MINI_SIZE.width, height: MINI_SIZE.height });
      const b = mainWindow.getBounds();
      return { mini: true, miniPos: { x: b.x, y: b.y },
        alwaysOnTop: mainWindow.isAlwaysOnTop(), bounds: b };
    }
    if (!enabled && miniMode) {
      const b = mainWindow.getBounds();
      const miniPos = { x: b.x, y: b.y };
      miniMode = false;
      mainWindow.setAlwaysOnTop(false);
      mainWindow.setMinimumSize(NORMAL_MIN.width, NORMAL_MIN.height);
      if (normalBounds) mainWindow.setBounds(normalBounds);
      return { mini: false, miniPos,
        alwaysOnTop: mainWindow.isAlwaysOnTop(), bounds: mainWindow.getBounds() };
    }
    const b = mainWindow.getBounds();
    return { mini: miniMode, miniPos: { x: b.x, y: b.y },
      alwaysOnTop: mainWindow.isAlwaysOnTop(), bounds: b };
  });

  // ---- 状態の保存 / 読み込み (%AppData%\きなこプレイヤーPC\kinako-data.json) ----
  ipcMain.handle('load-state', async () => {
    try {
      const raw = await fs.promises.readFile(stateFilePath(), 'utf8');
      return JSON.parse(raw);
    } catch (e) {
      return null;
    }
  });

  ipcMain.handle('save-state', async (_event, state) => {
    try {
      await fs.promises.mkdir(path.dirname(stateFilePath()), { recursive: true });
      await fs.promises.writeFile(stateFilePath(), JSON.stringify(state), 'utf8');
      return true;
    } catch (e) {
      return false;
    }
  });

  ipcMain.handle('pick-folder', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: '音楽フォルダを選ぶ',
      properties: ['openDirectory'],
    });
    if (result.canceled || result.filePaths.length === 0) return null;
    return result.filePaths[0];
  });

  // ---- フォルダのスキャン（collectAudioFiles / readTrack はモジュールスコープ） ----
  ipcMain.handle('scan-folder', async (event, folder) => {
    const files = [];
    await collectAudioFiles(folder, files);
    files.sort((a, b) => a.localeCompare(b, 'ja'));
    const mm = await deps.loadMusicMetadata();
    const tracks = new Array(files.length);
    let done = 0;
    let next = 0;
    const CONCURRENCY = 6;
    async function worker() {
      while (next < files.length) {
        const i = next++;
        tracks[i] = await readTrack(mm, files[i]);
        done++;
        if (done % 50 === 0 || done === files.length) {
          if (!event.sender.isDestroyed()) {
            event.sender.send('scan-progress', { done, total: files.length });
          }
        }
      }
    }
    await Promise.all(Array.from({ length: Math.min(CONCURRENCY, files.length || 1) }, worker));
    return tracks;
  });
}

module.exports = { start, _test: { collectAudioFiles, readTrack, cleanTitle, EXCLUDED_DIR_NAMES } };
