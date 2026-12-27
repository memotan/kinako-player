'use strict';
// きなこプレイヤーPC（版はローダーから受け取って表示する）
const $ = (id) => document.getElementById(id);
const audio = $('audio');
const ROW_H = 56;

let tracks = [];
let byPath = new Map();
let playlists = []; // {id, name, items:[path]}
let ratings = {};   // path -> 0..5
let folder = null;

// ---- アルバムの Disc 分け（v0.1.3、判定は disc.js） ----
// tracks が差し替わるたびに rebuildDiscIndex() で作り直す。
// 保存済みの古い tracks（discNo なし）でも、親フォルダ名から分けられる。
let discByPath = new Map();
function rebuildDiscIndex() {
  discByPath = window.KinakoDisc ? window.KinakoDisc.resolveDiscs(tracks) : new Map();
}
function discInfo(t) {
  return discByPath.get(t.path) ||
    { label: null, order: 0, baseAlbum: t.album, displayAlbum: t.album };
}
function albumDisplay(t) { return discInfo(t).displayAlbum; }
// アルバム詳細を開くためのキー。Disc が違えば別アルバムとして扱う。
function albumKey(t) {
  const d = discInfo(t);
  return d.baseAlbum + '\n' + t.artist + '\n' + (d.label || '');
}
// アルバム順の比較: 元のアルバム名 → Disc 順（Disc1→…→Bonus Disc）→ アーティスト
function cmpAlbumDisc(a, b) {
  const da = discInfo(a);
  const db = discInfo(b);
  return cmpJa(da.baseAlbum, db.baseAlbum) || (da.order - db.order) ||
    cmpJa(a.artist, b.artist);
}

let tab = 'songs';        // songs | artists | albums | playlists
let detail = null;        // {type:'artist'|'album'|'playlist', key, title}
let query = '';
let sortMode = 'album';
let rows = [];
let selected = -1;

let queue = [];           // [path]
let queueIndex = -1;
let currentPath = null;
let shuffle = false;
let repeat = 0;           // 0 off, 1 all, 2 one
let pendingResumePos = 0;
let seeking = false;
let miniMode = false;     // ミニモード中か（v0.1.4）
let miniPos = null;       // ミニウィンドウの位置（保存して次回も同じ場所に出す）
let scanning = false;

// ---------- アイコン（細い線で描く） ----------
const ICONS = {
  play: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M8 5.5v13l11-6.5z"/></svg>',
  pause: '<svg viewBox="0 0 24 24" fill="currentColor"><rect x="6" y="5" width="4" height="14" rx="1"/><rect x="14" y="5" width="4" height="14" rx="1"/></svg>',
  next: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M6 5.5v13l9-6.5z"/><rect x="16.5" y="5" width="2.6" height="14" rx="1"/></svg>',
  prev: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M18 5.5v13l-9-6.5z"/><rect x="4.9" y="5" width="2.6" height="14" rx="1"/></svg>',
  shuffle: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 7h4c6 0 8 10 14 10"/><path d="M3 17h4c2.4 0 4.1-1.6 5.7-3.6"/><path d="M14.5 7.6C16 6 17.7 7 21 7"/><path d="M17.5 3.5 21 7l-3.5 3.5"/><path d="M17.5 13.5 21 17l-3.5 3.5"/></svg>',
  repeat: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M17 3.5 20.5 7 17 10.5"/><path d="M20.5 7H8a4.5 4.5 0 0 0-4.5 4.5v1"/><path d="M7 20.5 3.5 17 7 13.5"/><path d="M3.5 17H16a4.5 4.5 0 0 0 4.5-4.5v-1"/></svg>',
  back5: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3.5 12a8.5 8.5 0 1 0 2.5-6"/><path d="M3.5 3.5v4h4"/><text x="12.5" y="15.5" font-size="8" fill="currentColor" stroke="none" text-anchor="middle" font-weight="700">5</text></svg>',
  fwd5: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M20.5 12a8.5 8.5 0 1 1-2.5-6"/><path d="M20.5 3.5v4h-4"/><text x="11.5" y="15.5" font-size="8" fill="currentColor" stroke="none" text-anchor="middle" font-weight="700">5</text></svg>',
  repeatOne: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M17 3.5 20.5 7 17 10.5"/><path d="M20.5 7H8a4.5 4.5 0 0 0-4.5 4.5v1"/><path d="M7 20.5 3.5 17 7 13.5"/><path d="M3.5 17H16a4.5 4.5 0 0 0 4.5-4.5v-1"/><text x="12" y="15.5" font-size="8" fill="currentColor" stroke="none" text-anchor="middle" font-weight="700">1</text></svg>',
};

// ---------- 小物 ----------
function esc(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[c]));
}
function fmtTime(sec) {
  if (!sec || !isFinite(sec)) return '0:00';
  sec = Math.floor(sec);
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return m + ':' + String(s).padStart(2, '0');
}
function cmpJa(a, b) { return String(a).localeCompare(String(b), 'ja'); }
let toastTimer = null;
function toast(msg) {
  const t = $('toast');
  t.textContent = msg;
  t.classList.remove('hidden');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.add('hidden'), 2400);
}
function setStatus(msg) {
  const bar = $('statusBar');
  if (!msg) { bar.classList.add('hidden'); return; }
  bar.textContent = msg;
  bar.classList.remove('hidden');
}

// ---------- 保存 ----------
let saveTimer = null;
function saveSoon() {
  clearTimeout(saveTimer);
  saveTimer = setTimeout(saveNow, 600);
}
function saveNow() {
  const state = {
    folder, tracks, playlists, ratings, sortMode, shuffle, repeat,
    volume: Math.round(audio.volume * 100),
    lastPath: currentPath,
    lastPos: currentPath ? audio.currentTime : 0,
    miniPos,
  };
  window.kinako.saveState(state);
}

// ---------- 行データ ----------
function trackMatches(t, q) {
  return t.title.toLowerCase().includes(q) ||
    t.artist.toLowerCase().includes(q) ||
    t.album.toLowerCase().includes(q) ||
    albumDisplay(t).toLowerCase().includes(q);
}
function sortSongs(list) {
  const arr = list.slice();
  const byTitle = (a, b) => cmpJa(a.title, b.title);
  if (sortMode === 'title') arr.sort(byTitle);
  else if (sortMode === 'artist') arr.sort((a, b) =>
    cmpJa(a.artist, b.artist) || cmpAlbumDisc(a, b) ||
    (a.trackNo || 999) - (b.trackNo || 999) || byTitle(a, b));
  else if (sortMode === 'rating') arr.sort((a, b) =>
    (ratings[b.path] || 0) - (ratings[a.path] || 0) || byTitle(a, b));
  else arr.sort((a, b) =>
    cmpAlbumDisc(a, b) ||
    (a.trackNo || 999) - (b.trackNo || 999) || byTitle(a, b));
  return arr;
}

function buildRows() {
  const q = query.trim().toLowerCase();
  rows = [];
  if (detail) {
    let list = [];
    if (detail.type === 'artist') {
      list = tracks.filter((t) => t.artist === detail.key);
      list.sort((a, b) => cmpAlbumDisc(a, b) ||
        (a.trackNo || 999) - (b.trackNo || 999) || cmpJa(a.title, b.title));
    } else if (detail.type === 'album') {
      list = tracks.filter((t) => albumKey(t) === detail.key);
      list.sort((a, b) => (a.trackNo || 999) - (b.trackNo || 999) || cmpJa(a.title, b.title));
    } else if (detail.type === 'playlist') {
      const pl = playlists.find((p) => p.id === detail.key);
      list = pl ? pl.items.map((p) => byPath.get(p)).filter(Boolean) : [];
    }
    if (q) list = list.filter((t) => trackMatches(t, q));
    rows = list.map((t) => ({ kind: 'track', track: t }));
    return;
  }
  if (tab === 'songs') {
    let list = tracks;
    if (q) list = list.filter((t) => trackMatches(t, q));
    rows = sortSongs(list).map((t) => ({ kind: 'track', track: t }));
  } else if (tab === 'artists') {
    const map = new Map();
    for (const t of tracks) {
      if (!map.has(t.artist)) map.set(t.artist, { name: t.artist, tracks: [], albums: new Set() });
      const g = map.get(t.artist);
      g.tracks.push(t); g.albums.add(albumKey(t));
    }
    let groups = Array.from(map.values());
    if (q) groups = groups.filter((g) =>
      g.name.toLowerCase().includes(q) || g.tracks.some((t) => trackMatches(t, q)));
    groups.sort((a, b) => cmpJa(a.name, b.name));
    rows = groups.map((g) => ({
      kind: 'artist', key: g.name, title: g.name,
      sub: g.tracks.length + '曲 ・ ' + g.albums.size + 'アルバム',
      paths: g.tracks.map((t) => t.path),
    }));
  } else if (tab === 'albums') {
    const map = new Map();
    for (const t of tracks) {
      const key = albumKey(t);
      if (!map.has(key)) {
        const d = discInfo(t);
        map.set(key, {
          key, album: d.displayAlbum, baseAlbum: d.baseAlbum,
          discOrder: d.order, artist: t.artist, tracks: [],
        });
      }
      map.get(key).tracks.push(t);
    }
    let groups = Array.from(map.values());
    if (q) groups = groups.filter((g) =>
      g.album.toLowerCase().includes(q) || g.artist.toLowerCase().includes(q) ||
      g.tracks.some((t) => trackMatches(t, q)));
    groups.sort((a, b) => cmpJa(a.baseAlbum, b.baseAlbum) ||
      (a.discOrder - b.discOrder) || cmpJa(a.artist, b.artist));
    rows = groups.map((g) => ({
      kind: 'album', key: g.key, title: g.album,
      sub: g.artist + ' ・ ' + g.tracks.length + '曲',
      paths: g.tracks.map((t) => t.path),
    }));
  } else if (tab === 'playlists') {
    let list = playlists;
    if (q) list = list.filter((p) => p.name.toLowerCase().includes(q));
    rows = list.map((p) => ({
      kind: 'playlist', key: p.id, title: p.name,
      sub: p.items.filter((path) => byPath.has(path)).length + '曲',
      playlist: p,
    }));
  }
}

// ---------- 一覧描画（仮想スクロール） ----------
function rowHtml(row, index) {
  const sel = index === selected ? ' selected' : '';
  if (row.kind === 'track') {
    const t = row.track;
    const playing = t.path === currentPath;
    const r = ratings[t.path] || 0;
    return '<div class="row' + sel + (playing ? ' playing' : '') + '" data-index="' + index + '">' +
      '<div class="rowMark">' + (playing ? '✦' : '') + '</div>' +
      '<div class="rowMain"><div class="rowTitle">' + esc(t.title) + '</div>' +
      '<div class="rowSub">' + esc(t.artist) + ' ・ ' + esc(albumDisplay(t)) + '</div></div>' +
      (r ? '<div class="rowStars">' + '★'.repeat(r) + '</div>' : '') +
      '<div class="rowDur">' + (t.duration ? fmtTime(t.duration) : '') + '</div></div>';
  }
  return '<div class="row' + sel + '" data-index="' + index + '">' +
    '<div class="rowMark">✦</div>' +
    '<div class="rowMain"><div class="rowTitle">' + esc(row.title) + '</div>' +
    '<div class="rowSub">' + esc(row.sub) + '</div></div>' +
    '<div class="rowDur">›</div></div>';
}

function renderRows() {
  const scroller = $('listScroll');
  const spacer = $('listSpacer');
  spacer.style.height = rows.length * ROW_H + 'px';
  const start = Math.max(0, Math.floor(scroller.scrollTop / ROW_H) - 5);
  const count = Math.ceil(scroller.clientHeight / ROW_H) + 10;
  const end = Math.min(rows.length, start + count);
  let html = '';
  for (let i = start; i < end; i++) html += rowHtml(rows[i], i);
  spacer.innerHTML = html;
  // CSP (style-src 'self') はインラインstyle属性を無効化するので、
  // 行の縦位置はDOM生成後にCSSOMで設定する
  spacer.querySelectorAll('.row').forEach((el) => {
    el.style.top = Number(el.dataset.index) * ROW_H + 'px';
  });
  const empty = $('emptyMsg');
  if (rows.length === 0) {
    empty.innerHTML = emptyMessage();
    empty.classList.remove('hidden');
  } else {
    empty.classList.add('hidden');
  }
}
function emptyMessage() {
  if (!folder) {
    return 'まだ音楽フォルダが選ばれてないよ。<br>' +
      '<button class="pillBtn primary emptyPickBtn" id="emptyPickBtn">音楽フォルダを選ぶ</button>';
  }
  if (tab === 'playlists' && !detail) return 'プレイリストはまだないよ。<br>右上の「＋ 新しいプレイリスト」から作れるよ。';
  if (query) return '「' + esc(query) + '」に合う曲が見つからなかった。';
  return '曲が見つからなかった。';
}

function refresh(resetScroll) {
  buildRows();
  if (selected >= rows.length) selected = rows.length - 1;
  if (resetScroll) $('listScroll').scrollTop = 0;
  updateChrome();
  renderRows();
}

function updateChrome() {
  document.querySelectorAll('#tabs .tab').forEach((b) => {
    b.classList.toggle('active', b.dataset.tab === tab && !detail);
  });
  $('sort').style.display = (!detail && tab === 'songs') ? '' : 'none';
  $('folderLabel').textContent = folder
    ? folder + ' ・ ' + tracks.length + '曲'
    : 'フォルダ未選択';
  const bar = $('detailBar');
  const actions = $('detailActions');
  actions.innerHTML = '';
  if (detail) {
    bar.classList.remove('hidden');
    $('backBtn').style.display = '';
    $('detailTitle').textContent = detail.title;
    if (detail.type === 'playlist') {
      actions.innerHTML =
        '<button class="pillBtn" id="renamePlBtn">名前を変更</button>' +
        '<button class="pillBtn" id="deletePlBtn">削除</button>';
      $('renamePlBtn').onclick = () => renamePlaylist(detail.key);
      $('deletePlBtn').onclick = () => deletePlaylist(detail.key);
    }
  } else if (tab === 'playlists') {
    bar.classList.remove('hidden');
    $('backBtn').style.display = 'none';
    $('detailTitle').textContent = 'プレイリスト';
    actions.innerHTML = '<button class="pillBtn primary" id="newPlBtn">＋ 新しいプレイリスト</button>';
    $('newPlBtn').onclick = async () => {
      const pl = await createPlaylist();
      if (pl) openDetail({ type: 'playlist', key: pl.id, title: pl.name });
    };
  } else {
    bar.classList.add('hidden');
  }
}

let detailOpenedAt = 0;
function openDetail(d) {
  detail = d;
  selected = -1;
  detailOpenedAt = Date.now();
  refresh(true);
}

// ---------- 再生 ----------
function currentTrack() { return currentPath ? byPath.get(currentPath) : null; }

function playQueueAt(index) {
  if (index < 0 || index >= queue.length) return;
  queueIndex = index;
  currentPath = queue[index];
  const t = currentTrack();
  if (!t) return;
  audio.src = t.fileUrl;
  pendingResumePos = 0;
  audio.play().catch(() => toast('再生できませんでした'));
  updateNowPlaying();
  renderRows();
  saveSoon();
}

function playFromRow(index) {
  const row = rows[index];
  if (!row) return;
  if (row.kind !== 'track') {
    openDetail({ type: row.kind, key: row.key, title: row.title });
    return;
  }
  queue = rows.filter((r) => r.kind === 'track').map((r) => r.track.path);
  playQueueAt(queue.indexOf(row.track.path));
}

function togglePlay() {
  if (!currentPath) {
    if (rows.length) playFromRow(selected >= 0 ? selected : 0);
    return;
  }
  if (audio.paused) audio.play().catch(() => toast('再生できませんでした'));
  else audio.pause();
}

function nextTrack(auto) {
  if (!queue.length) return;
  if (auto && repeat === 2) {
    audio.currentTime = 0;
    audio.play().catch(() => {});
    return;
  }
  let idx;
  if (shuffle && queue.length > 1) {
    do { idx = Math.floor(Math.random() * queue.length); } while (idx === queueIndex);
  } else {
    idx = queueIndex + 1;
    if (idx >= queue.length) {
      if (repeat === 1 || !auto) idx = 0;
      else { audio.pause(); return; }
    }
  }
  playQueueAt(idx);
}
// 5秒送り・戻し（v0.1.7）。再生中でも一時停止中でも効く。
function seekBy(delta) {
  if (!currentPath || !audio.src) return;
  let t = audio.currentTime + delta;
  if (t < 0) t = 0;
  if (audio.duration && isFinite(audio.duration) && t > audio.duration) t = audio.duration;
  audio.currentTime = t;
  $('timeNow').textContent = fmtTime(t);
  if (audio.duration) $('seek').value = Math.round(t / audio.duration * 1000);
  saveSoon();
}
function prevTrack() {
  if (!queue.length) return;
  if (audio.currentTime > 3) { audio.currentTime = 0; return; }
  let idx = queueIndex - 1;
  if (idx < 0) idx = queue.length - 1;
  playQueueAt(idx);
}

function updateNowPlaying() {
  const t = currentTrack();
  $('npTitle').textContent = t ? t.title : '曲を選んでね';
  $('npArtist').textContent = t ? (miniMode ? t.artist : t.artist + ' ・ ' + albumDisplay(t)) : '';
  renderNpStars();
  $('timeTotal').textContent = fmtTime(t && t.duration ? t.duration : audio.duration);
  if ('mediaSession' in navigator && t) {
    try {
      navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: albumDisplay(t) });
    } catch (e) { /* 対応していない環境では無視 */ }
  }
}
function renderNpStars() {
  const r = currentPath ? (ratings[currentPath] || 0) : 0;
  $('npStars').innerHTML = [1, 2, 3, 4, 5].map((n) =>
    '<button data-star="' + n + '" class="' + (n <= r ? 'filled' : '') + '" title="★' + n + '">★</button>'
  ).join('');
}
function setRating(path, value) {
  if (!path) return;
  if ((ratings[path] || 0) === value) value = 0;
  if (value === 0) delete ratings[path];
  else ratings[path] = value;
  renderNpStars();
  renderRows();
  saveSoon();
}
function updatePlayIcon() {
  $('playBtn').innerHTML = audio.paused ? ICONS.play : ICONS.pause;
}
function updateModeButtons() {
  $('shuffleBtn').classList.toggle('on', shuffle);
  $('repeatBtn').classList.toggle('on', repeat !== 0);
  $('repeatBtn').innerHTML = repeat === 2 ? ICONS.repeatOne : ICONS.repeat;
}

// ---------- プレイリスト ----------
function newPlaylistId() {
  return 'pl' + Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
}
async function createPlaylist() {
  const name = await showModal({ title: 'プレイリストの名前', input: true, okLabel: '作る' });
  if (!name || !name.trim()) return null;
  const pl = { id: newPlaylistId(), name: name.trim(), items: [] };
  playlists.push(pl);
  saveSoon();
  refresh(false);
  return pl;
}
async function renamePlaylist(id) {
  const pl = playlists.find((p) => p.id === id);
  if (!pl) return;
  const name = await showModal({ title: 'プレイリストの名前', input: true, initial: pl.name, okLabel: '変更' });
  if (!name || !name.trim()) return;
  pl.name = name.trim();
  if (detail && detail.key === id) detail.title = pl.name;
  saveSoon();
  refresh(false);
}
async function deletePlaylist(id) {
  const pl = playlists.find((p) => p.id === id);
  if (!pl) return;
  const ok = await showModal({ title: '「' + pl.name + '」を削除する？', okLabel: '削除' });
  if (!ok) return;
  playlists = playlists.filter((p) => p.id !== id);
  if (detail && detail.key === id) detail = null;
  saveSoon();
  refresh(true);
}
function addToPlaylist(pl, paths) {
  let added = 0;
  for (const p of paths) {
    if (!pl.items.includes(p)) { pl.items.push(p); added++; }
  }
  if (added === 0) toast('すでに入っています');
  else toast('「' + pl.name + '」に ' + added + '曲 追加したよ');
  saveSoon();
  if (detail && detail.type === 'playlist') refresh(false);
}

// ---------- モーダル ----------
let modalResolve = null;
function showModal(opts) {
  return new Promise((resolve) => {
    modalResolve = resolve;
    $('modalTitle').textContent = opts.title;
    const input = $('modalInput');
    input.classList.toggle('hidden', !opts.input);
    input.value = opts.initial || '';
    $('modalOk').textContent = opts.okLabel || 'OK';
    $('modal').classList.remove('hidden');
    if (opts.input) setTimeout(() => { input.focus(); input.select(); }, 30);
  });
}
function closeModal(value) {
  $('modal').classList.add('hidden');
  if (modalResolve) { modalResolve(value); modalResolve = null; }
}
$('modalOk').onclick = () => {
  const input = $('modalInput');
  closeModal(input.classList.contains('hidden') ? true : input.value);
};
$('modalCancel').onclick = () => closeModal(null);
$('modalInput').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('modalOk').click();
  if (e.key === 'Escape') closeModal(null);
});

// ---------- 右クリックメニュー ----------
function hideMenu() { $('contextMenu').classList.add('hidden'); }
function showMenu(x, y, items) {
  const menu = $('contextMenu');
  menu.innerHTML = '';
  for (const item of items) {
    if (item.sep) {
      const d = document.createElement('div');
      d.className = 'menuSep';
      menu.appendChild(d);
      continue;
    }
    const d = document.createElement('div');
    d.className = item.head ? 'menuHead' : 'menuItem';
    d.textContent = item.label;
    if (!item.head) {
      d.onclick = (e) => {
        e.stopPropagation();
        if (item.submenu) showMenu(x, y, item.submenu);
        else { hideMenu(); if (item.action) item.action(); }
      };
    }
    menu.appendChild(d);
  }
  menu.classList.remove('hidden');
  const w = menu.offsetWidth;
  const h = menu.offsetHeight;
  menu.style.left = Math.min(x, window.innerWidth - w - 8) + 'px';
  menu.style.top = Math.min(y, window.innerHeight - h - 8) + 'px';
}
function addToPlaylistMenu(paths) {
  const items = [{ head: true, label: 'プレイリストに追加' }];
  for (const pl of playlists) {
    items.push({ label: pl.name, action: () => addToPlaylist(pl, paths) });
  }
  items.push({
    label: '＋ 新しいプレイリスト',
    action: async () => {
      const pl = await createPlaylist();
      if (pl) addToPlaylist(pl, paths);
    },
  });
  return items;
}
function ratingMenu(path) {
  const items = [{ head: true, label: 'レートを付ける' }];
  for (let n = 5; n >= 1; n--) {
    items.push({ label: '★'.repeat(n), action: () => setRating(path, n) });
  }
  items.push({ label: 'レートなし', action: () => setRating(path, 0) });
  return items;
}
function rowContextMenu(e, index) {
  const row = rows[index];
  if (!row) return;
  selected = index;
  renderRows();
  const items = [];
  if (row.kind === 'track') {
    const t = row.track;
    if (detail && detail.type === 'playlist') {
      const pl = playlists.find((p) => p.id === detail.key);
      if (pl) {
        const pos = pl.items.indexOf(t.path);
        items.push({ label: '上へ移動', action: () => moveInPlaylist(pl, pos, -1) });
        items.push({ label: '下へ移動', action: () => moveInPlaylist(pl, pos, 1) });
        items.push({
          label: 'このプレイリストから外す',
          action: () => { pl.items.splice(pos, 1); saveSoon(); refresh(false); },
        });
        items.push({ sep: true });
      }
    }
    items.push({ label: 'プレイリストに追加', submenu: addToPlaylistMenu([t.path]) });
    items.push({ label: 'レートを付ける', submenu: ratingMenu(t.path) });
  } else if (row.kind === 'playlist') {
    items.push({ label: '名前を変更', action: () => renamePlaylist(row.key) });
    items.push({ label: '削除', action: () => deletePlaylist(row.key) });
  } else {
    items.push({ label: '全曲をプレイリストに追加', submenu: addToPlaylistMenu(row.paths || []) });
  }
  showMenu(e.clientX, e.clientY, items);
}
function moveInPlaylist(pl, pos, delta) {
  const to = pos + delta;
  if (pos < 0 || to < 0 || to >= pl.items.length) return;
  const tmp = pl.items[pos];
  pl.items[pos] = pl.items[to];
  pl.items[to] = tmp;
  saveSoon();
  refresh(false);
}

// ---------- スキャン ----------
async function scanFolder(path) {
  if (scanning) return;
  scanning = true;
  setStatus('曲を探してる…');
  try {
    const result = await window.kinako.scanFolder(path);
    tracks = result;
    byPath = new Map(tracks.map((t) => [t.path, t]));
    rebuildDiscIndex();
    folder = path;
    setStatus(null);
    toast(tracks.length + '曲 取り込んだよ');
    refresh(true);
    saveSoon();
  } catch (err) {
    setStatus(null);
    toast('読み込めなかった…');
  } finally {
    scanning = false;
  }
}
async function pickAndScan() {
  const path = await window.kinako.pickFolder();
  if (path) scanFolder(path);
}

// ---------- イベント ----------
function makeStars() {
  const wrap = $('stars');
  const colors = ['#fff3d6', '#ffd98a', '#f7a8b8', '#cfe4ff', '#c9b8ff'];
  wrap.innerHTML = '';
  for (let i = 0; i < 90; i++) {
    const size = Math.random() < 0.12 ? 3 : 2;
    const s = document.createElement('span');
    // インラインstyle属性はCSPで無効化されるためCSSOMで設定する
    s.style.left = Math.random() * 100 + '%';
    s.style.top = Math.random() * 100 + '%';
    s.style.width = size + 'px';
    s.style.height = size + 'px';
    s.style.background = colors[Math.floor(Math.random() * colors.length)];
    s.style.opacity = (0.14 + Math.random() * 0.4).toFixed(2);
    wrap.appendChild(s);
  }
}

// ---------- ミニモード（v0.1.4） ----------
// ウィンドウの大きさと最前面はメインプロセス側で切り替える。
// 同じ audio 要素のままなので再生は途切れない。
async function setMiniModeUI(enabled) {
  if (enabled === miniMode) return;
  let result = null;
  try {
    result = await window.kinako.setMiniMode(enabled, miniPos);
  } catch (e) { /* 失敗したら表示も変えない */ }
  if (!result) return;
  miniMode = !!result.mini;
  if (result.miniPos) miniPos = result.miniPos;
  document.body.classList.toggle('mini', miniMode);
  updateNowPlaying();
  saveSoon();
}

function bindEvents() {
  document.querySelectorAll('#tabs .tab').forEach((b) => {
    b.onclick = () => { tab = b.dataset.tab; detail = null; selected = -1; refresh(true); };
  });
  $('search').addEventListener('input', (e) => { query = e.target.value; selected = -1; refresh(true); });
  $('sort').addEventListener('change', (e) => { sortMode = e.target.value; refresh(true); saveSoon(); });
  $('backBtn').onclick = () => { detail = null; selected = -1; refresh(true); };
  $('pickFolderBtn').onclick = pickAndScan;
  $('rescanBtn').onclick = () => { if (folder) scanFolder(folder); else pickAndScan(); };

  const scroller = $('listScroll');
  scroller.addEventListener('scroll', () => { renderRows(); hideMenu(); });
  window.addEventListener('resize', renderRows);
  // クリックのたびに一覧を再描画して行要素が差し替わるため、
  // ブラウザのdblclickイベントは成立しないことがある。
  // ダブルクリックはクリック間隔で自前に判定する。
  let lastTrackClickPath = null;
  let lastTrackClickAt = 0;
  $('listSpacer').addEventListener('click', (e) => {
    const rowEl = e.target.closest('.row');
    if (!rowEl) return;
    const index = Number(rowEl.dataset.index);
    const row = rows[index];
    if (!row) return;
    // アーティスト／アルバム／プレイリストの行は1回クリックで中身を開く
    if (row.kind !== 'track') {
      lastTrackClickPath = null;
      openDetail({ type: row.kind, key: row.key, title: row.title });
      return;
    }
    // 曲の行は選択のみ。同じ曲を続けてクリックしたら再生
    const now = Date.now();
    const isDouble = lastTrackClickPath === row.track.path && now - lastTrackClickAt < 500;
    lastTrackClickPath = row.track.path;
    lastTrackClickAt = now;
    selected = index;
    if (isDouble) {
      lastTrackClickPath = null;
      playFromRow(index);
    } else {
      renderRows();
    }
  });
  $('listSpacer').addEventListener('contextmenu', (e) => {
    const rowEl = e.target.closest('.row');
    if (!rowEl) return;
    e.preventDefault();
    rowContextMenu(e, Number(rowEl.dataset.index));
  });
  $('emptyMsg').addEventListener('click', (e) => {
    if (e.target.id === 'emptyPickBtn') pickAndScan();
  });
  document.addEventListener('click', (e) => {
    if (!$('contextMenu').contains(e.target)) hideMenu();
  });

  $('miniBtn').onclick = (e) => { setMiniModeUI(true); e.currentTarget.blur(); };
  $('miniRestoreBtn').onclick = (e) => { setMiniModeUI(false); e.currentTarget.blur(); };
  $('npInfo').addEventListener('dblclick', () => { if (miniMode) setMiniModeUI(false); });
  window.kinako.onMiniMoved((p) => { miniPos = p; saveSoon(); });

  $('playBtn').onclick = (e) => { togglePlay(); e.currentTarget.blur(); };
  $('nextBtn').onclick = (e) => { nextTrack(false); e.currentTarget.blur(); };
  $('prevBtn').onclick = (e) => { prevTrack(); e.currentTarget.blur(); };
  $('back5Btn').onclick = (e) => { seekBy(-5); e.currentTarget.blur(); };
  $('fwd5Btn').onclick = (e) => { seekBy(5); e.currentTarget.blur(); };
  $('shuffleBtn').onclick = (e) => { shuffle = !shuffle; updateModeButtons(); saveSoon(); e.currentTarget.blur(); };
  $('repeatBtn').onclick = (e) => { repeat = (repeat + 1) % 3; updateModeButtons(); saveSoon(); e.currentTarget.blur(); };
  $('npStars').addEventListener('click', (e) => {
    const b = e.target.closest('button[data-star]');
    if (b && currentPath) setRating(currentPath, Number(b.dataset.star));
  });

  const seek = $('seek');
  seek.addEventListener('input', () => {
    seeking = true;
    if (audio.duration) $('timeNow').textContent = fmtTime(audio.duration * seek.value / 1000);
  });
  seek.addEventListener('change', () => {
    if (audio.duration) audio.currentTime = audio.duration * seek.value / 1000;
    seeking = false;
  });
  $('volume').addEventListener('input', (e) => {
    audio.volume = e.target.value / 100;
    saveSoon();
  });

  let lastPosSave = 0;
  audio.addEventListener('timeupdate', () => {
    if (!seeking && audio.duration) {
      seek.value = Math.round(audio.currentTime / audio.duration * 1000);
      $('timeNow').textContent = fmtTime(audio.currentTime);
    }
    const now = Date.now();
    if (now - lastPosSave > 5000) { lastPosSave = now; saveSoon(); }
  });
  audio.addEventListener('loadedmetadata', () => {
    $('timeTotal').textContent = fmtTime(audio.duration);
    const t = currentTrack();
    if (t && !t.duration && audio.duration) t.duration = audio.duration;
    if (pendingResumePos > 0 && audio.duration && pendingResumePos < audio.duration - 2) {
      audio.currentTime = pendingResumePos;
    }
    pendingResumePos = 0;
  });
  audio.addEventListener('play', updatePlayIcon);
  audio.addEventListener('pause', () => { updatePlayIcon(); saveSoon(); });
  audio.addEventListener('ended', () => nextTrack(true));
  audio.addEventListener('error', () => {
    if (currentPath) toast('この曲は再生できませんでした');
  });

  if ('mediaSession' in navigator) {
    try {
      navigator.mediaSession.setActionHandler('play', () => audio.play());
      navigator.mediaSession.setActionHandler('pause', () => audio.pause());
      navigator.mediaSession.setActionHandler('nexttrack', () => nextTrack(false));
      navigator.mediaSession.setActionHandler('previoustrack', () => prevTrack());
      navigator.mediaSession.setActionHandler('seekbackward', () => seekBy(-5));
      navigator.mediaSession.setActionHandler('seekforward', () => seekBy(5));
    } catch (e) { /* 未対応なら無視 */ }
  }

  document.addEventListener('keydown', (e) => {
    const tag = (e.target.tagName || '').toLowerCase();
    const typing = tag === 'input' || tag === 'select' || tag === 'textarea';
    if (e.key === 'Escape') { hideMenu(); return; }
    if (typing) return;
    if (e.code === 'Space') { e.preventDefault(); togglePlay(); }
    else if (e.key === 'ArrowLeft') { e.preventDefault(); seekBy(-5); }
    else if (e.key === 'ArrowRight') { e.preventDefault(); seekBy(5); }
    else if (miniMode) { /* ミニ中は一覧操作をしない */ }
    else if (e.key === 'Enter' && selected >= 0) playFromRow(selected);
    else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      if (!rows.length) return;
      selected = Math.max(0, Math.min(rows.length - 1,
        (selected < 0 ? 0 : selected + (e.key === 'ArrowDown' ? 1 : -1))));
      const top = selected * ROW_H;
      const sc = $('listScroll');
      if (top < sc.scrollTop) sc.scrollTop = top;
      else if (top + ROW_H > sc.scrollTop + sc.clientHeight) sc.scrollTop = top + ROW_H - sc.clientHeight;
      renderRows();
    }
  });

  // 全体ショートカット（F4/F5）。他のアプリが前面でも届く。
  if (window.kinako.onGlobalHotkey) {
    window.kinako.onGlobalHotkey((action) => {
      if (action === 'back5') seekBy(-5);
      else if (action === 'fwd5') seekBy(5);
    });
  }
  if (window.kinako.getHotkeyStatus) {
    window.kinako.getHotkeyStatus().then((s) => {
      if (s && s.failed && s.failed.length) {
        setStatus('全体ショートカットの一部が登録できませんでした（他のアプリが使用中かもしれません）');
      }
    }).catch(() => { /* 表示だけなので無視 */ });
  }
  window.kinako.onScanProgress((p) => {
    setStatus('曲を取り込んでる… ' + p.done + ' / ' + p.total + '曲');
  });
  window.addEventListener('beforeunload', saveNow);
}

// ---------- 起動 ----------
async function init() {
  try {
    const v = await window.kinako.getVersion();
    if (v) $('version').textContent = 'v' + v;
  } catch (e) { /* 表示だけなので無視 */ }
  makeStars();
  $('shuffleBtn').innerHTML = ICONS.shuffle;
  $('prevBtn').innerHTML = ICONS.prev;
  $('back5Btn').innerHTML = ICONS.back5;
  $('fwd5Btn').innerHTML = ICONS.fwd5;
  $('nextBtn').innerHTML = ICONS.next;
  $('repeatBtn').innerHTML = ICONS.repeat;
  updatePlayIcon();
  bindEvents();

  const state = await window.kinako.loadState();
  if (state) {
    folder = state.folder || null;
    tracks = Array.isArray(state.tracks) ? state.tracks : [];
    byPath = new Map(tracks.map((t) => [t.path, t]));
    playlists = Array.isArray(state.playlists) ? state.playlists : [];
    ratings = state.ratings || {};
    sortMode = state.sortMode || 'album';
    $('sort').value = sortMode;
    shuffle = !!state.shuffle;
    repeat = state.repeat || 0;
    if (state.miniPos && typeof state.miniPos.x === 'number') miniPos = state.miniPos;
    if (typeof state.volume === 'number') {
      audio.volume = state.volume / 100;
      $('volume').value = state.volume;
    } else {
      audio.volume = 0.8;
    }
    if (state.lastPath && byPath.has(state.lastPath)) {
      currentPath = state.lastPath;
      queue = [currentPath];
      queueIndex = 0;
      const t = currentTrack();
      audio.src = t.fileUrl;
      pendingResumePos = state.lastPos || 0;
    }
  } else {
    audio.volume = 0.8;
  }
  rebuildDiscIndex();
  updateModeButtons();
  updateNowPlaying();
  refresh(true);
}
init();
