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

function start(deps) {
  const { app, BrowserWindow, dialog, ipcMain } = deps.electron;
  const codeDir = deps.codeDir;
  let mainWindow = null;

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
  }

  createWindow();
  app.on('window-all-closed', () => app.quit());
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });

  // ---- 実行中のコードの版（画面表示用） ----
  ipcMain.handle('get-version', async () => deps.appVersion);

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

  // ---- フォルダのスキャン ----
  async function collectAudioFiles(root, out) {
    let entries;
    try {
      entries = await fs.promises.readdir(root, { withFileTypes: true });
    } catch (e) {
      return;
    }
    for (const entry of entries) {
      const full = path.join(root, entry.name);
      if (entry.isDirectory()) {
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
    if (t.includes('�')) return fallback; // 置換文字 = 文字化け
    if (/^トラック\s*#?\s*\d*$/.test(t)) return fallback;
    if (/^\d+$/.test(t)) return fallback;
    return t;
  }

  async function readTrack(mm, filePath) {
    let title = null;
    let artist = null;
    let album = null;
    let trackNo = 0;
    let duration = 0;
    try {
      const meta = await mm.parseFile(filePath, { duration: false, skipCovers: true });
      const c = meta.common || {};
      title = c.title || null;
      artist = c.artist || (Array.isArray(c.artists) ? c.artists[0] : null) || null;
      album = c.album || null;
      trackNo = (c.track && c.track.no) || 0;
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
      duration: duration || 0,
    };
  }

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

module.exports = { start };
