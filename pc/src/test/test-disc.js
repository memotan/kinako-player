// v0.1.3 単体テスト（Electron 不要、node だけで走る）
// 使い方: node test/test-disc.js
//  - スキャン除外: 「元のaac」フォルダ（完全一致）をどの深さでも拾わない
//  - Disc 分け: JOY2 風フォルダ構成 / タグ disc 番号 / 通常アルバムが壊れないこと
//  - readTrack: music-metadata の disk.no / disk.of を discNo / discOf に写すこと
'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');

const disc = require('../app/renderer/disc.js');
const { _test } = require('../app/main-app.js');

let passed = 0;
let failed = 0;
function check(name, ok, detail) {
  if (ok) passed++;
  else failed++;
  console.log((ok ? 'PASS' : 'FAIL') + ' ' + name + (detail ? ' — ' + detail : ''));
}
function eq(name, actual, expected) {
  check(name, JSON.stringify(actual) === JSON.stringify(expected),
    'actual=' + JSON.stringify(actual) + ' expected=' + JSON.stringify(expected));
}

// ---------- フィクスチャ音楽フォルダ ----------
const WORK = fs.mkdtempSync(path.join(os.tmpdir(), 'kinako-pc-disc-test-'));
function touch(rel) {
  const full = path.join(WORK, rel);
  fs.mkdirSync(path.dirname(full), { recursive: true });
  fs.writeFileSync(full, 'dummy');
  return full;
}
// JOY2 風: Disc フォルダ分け
touch('JOY2/Disc1/a1.m4a'); touch('JOY2/Disc1/a2.m4a');
touch('JOY2/Disc2/b1.m4a');
touch('JOY2/Disc3/c1.m4a');
touch('JOY2/Bonus Disc/d1.m4a');
// 通常アルバム + 退避フォルダ（直下と深い場所）
touch('NormalAlbum/n1.m4a'); touch('NormalAlbum/n2.m4a');
touch('NormalAlbum/元のaac/old1.aac'); touch('NormalAlbum/元のaac/old2.aac');
touch('Deep/Nest/元のaac/old3.aac');
touch('元のaac/top.aac');
// 似た名前は除外しない
touch('NormalAlbum/元のaac2/keep1.m4a');
touch('NormalAlbum/元のAAC/keep2.m4a');
touch('NormalAlbum/元のaac.m4a'); // ファイル名が「元のaac」でも拾う
touch('NormalAlbum/not-audio.txt');

async function scanTests() {
  const files = [];
  await _test.collectAudioFiles(WORK, files);
  const rel = files.map((f) => path.relative(WORK, f)).sort();
  check('S1 「元のaac」配下を拾わない（直下・深い場所とも）',
    !rel.some((r) => r.split(path.sep).includes('元のaac')), rel.join(', '));
  check('S2 JOY2 の Disc フォルダ配下は拾う',
    ['JOY2/Disc1/a1.m4a', 'JOY2/Disc2/b1.m4a', 'JOY2/Disc3/c1.m4a', 'JOY2/Bonus Disc/d1.m4a']
      .every((r) => rel.includes(r.split('/').join(path.sep))));
  check('S3 通常アルバムは拾う',
    rel.includes(path.join('NormalAlbum', 'n1.m4a')) &&
    rel.includes(path.join('NormalAlbum', 'n2.m4a')));
  check('S4 似た名前（元のaac2 / 元のAAC / ファイル名「元のaac」）は除外しない',
    rel.includes(path.join('NormalAlbum', '元のaac2', 'keep1.m4a')) &&
    rel.includes(path.join('NormalAlbum', '元のAAC', 'keep2.m4a')) &&
    rel.includes(path.join('NormalAlbum', '元のaac.m4a')));
  check('S5 音声以外の拡張子は拾わない',
    !rel.some((r) => r.endsWith('.txt')));
  eq('S6 拾った総数', rel.length, 10);

  // root 自体が「元のaac」の場合も集めない
  const files2 = [];
  await _test.collectAudioFiles(path.join(WORK, 'NormalAlbum', '元のaac'), files2);
  eq('S7 root が「元のaac」なら0件', files2.length, 0);
}

// ---------- Disc 判定 ----------
function track(p, album, artist, extra) {
  return Object.assign(
    { path: p, title: path.basename(p), artist: artist || 'Artist', album, trackNo: 1 },
    extra || {});
}
function displays(tracks) {
  const map = disc.resolveDiscs(tracks);
  return tracks.map((t) => map.get(t.path).displayAlbum);
}
function labels(tracks) {
  const map = disc.resolveDiscs(tracks);
  return tracks.map((t) => map.get(t.path).label);
}

function discTests() {
  // JOY2 風フォルダ構成（タグなし・古い保存データ相当）
  const joy2 = [
    track('/music/JOY2/Disc1/a1.m4a', 'JOY2'),
    track('/music/JOY2/Disc1/a2.m4a', 'JOY2'),
    track('/music/JOY2/Disc2/b1.m4a', 'JOY2'),
    track('/music/JOY2/Disc3/c1.m4a', 'JOY2'),
    track('/music/JOY2/Bonus Disc/d1.m4a', 'JOY2'),
  ];
  eq('D1 JOY2 が Disc ごとに分かれる', displays(joy2),
    ['JOY2 Disc1', 'JOY2 Disc1', 'JOY2 Disc2', 'JOY2 Disc3', 'JOY2 Bonus Disc']);
  const joy2Map = disc.resolveDiscs(joy2);
  const orders = joy2.map((t) => joy2Map.get(t.path).order);
  check('D2 並び順は Disc1<Disc2<Disc3<Bonus Disc',
    orders[0] < orders[2] && orders[2] < orders[3] && orders[3] < orders[4],
    'orders=' + orders.join(','));

  // Windows パスでも親フォルダ名を取れる
  eq('D3 Windows パスの Disc フォルダ',
    displays([track('C:\\Music\\JOY2\\Disc2\\b1.m4a', 'JOY2')]), ['JOY2 Disc2']);
  eq('D4 Windows パスの Bonus Disc',
    displays([track('C:\\Music\\JOY2\\Bonus Disc\\d1.m4a', 'JOY2')]), ['JOY2 Bonus Disc']);

  // フォルダ名の表記ゆれ
  eq('D5 表記ゆれ（Disc 1 / DISC-2 / CD3 / BonusDisc）',
    displays([
      track('/m/A/Disc 1/x.m4a', 'A'),
      track('/m/A/DISC-2/x.m4a', 'A'),
      track('/m/A/CD3/x.m4a', 'A'),
      track('/m/A/BonusDisc/x.m4a', 'A'),
    ]),
    ['A Disc1', 'A Disc2', 'A Disc3', 'A Bonus Disc']);
  eq('D6 Disc 表記でないフォルダは分けない',
    labels([track('/m/A/Discography/x.m4a', 'A'), track('/m/A/CD/x.m4a', 'A')]),
    [null, null]);

  // フォルダ名優先: Bonus Disc フォルダ + タグ disc 4/4 でも Bonus Disc のまま
  eq('D7 フォルダ名がタグより優先（Bonus Disc + discNo=4）',
    displays([track('/m/JOY2/Bonus Disc/d.m4a', 'JOY2', 'Artist', { discNo: 4, discOf: 4 })]),
    ['JOY2 Bonus Disc']);
  eq('D8 フォルダ名がタグより優先（Disc2 フォルダ + discNo=1）',
    displays([track('/m/JOY2/Disc2/b.m4a', 'JOY2', 'Artist', { discNo: 1, discOf: 3 })]),
    ['JOY2 Disc2']);

  // タグのみで複数枚組
  eq('D9 タグ disc 1/3・2/3・3/3 で分かれる',
    displays([
      track('/m/B/x1.m4a', 'B', 'Artist', { discNo: 1, discOf: 3 }),
      track('/m/B/x2.m4a', 'B', 'Artist', { discNo: 2, discOf: 3 }),
      track('/m/B/x3.m4a', 'B', 'Artist', { discNo: 3, discOf: 3 }),
    ]),
    ['B Disc1', 'B Disc2', 'B Disc3']);
  eq('D10 タグ discNo 混在（of なし）でも分かれる',
    displays([
      track('/m/B/x1.m4a', 'B', 'Artist', { discNo: 1 }),
      track('/m/B/x2.m4a', 'B', 'Artist', { discNo: 2 }),
    ]),
    ['B Disc1', 'B Disc2']);
  eq('D11 discNo=2 だけでも Disc2 と表示',
    displays([track('/m/B/x2.m4a', 'B', 'Artist', { discNo: 2 })]), ['B Disc2']);

  // 通常アルバムは今まで通り
  eq('D12 1枚組タグ（disc 1/1）は分けない',
    displays([
      track('/m/C/x1.m4a', 'C', 'Artist', { discNo: 1, discOf: 1 }),
      track('/m/C/x2.m4a', 'C', 'Artist', { discNo: 1, discOf: 1 }),
    ]),
    ['C', 'C']);
  eq('D13 disc 情報なしの通常アルバムはそのまま',
    displays([track('/m/C/x1.m4a', 'C'), track('/m/C/x2.m4a', 'C')]), ['C', 'C']);
  eq('D14 discNo=1 のみ（of なし・単独）は分けない',
    displays([track('/m/C/x1.m4a', 'C', 'Artist', { discNo: 1 })]), ['C']);

  // アルバム名自体に Disc 表記が入っている場合、二重に付けない
  eq('D15 アルバム名末尾の Disc 表記と二重にならない',
    displays([track('/m/JOY2/Disc1/a.m4a', 'JOY2 Disc1')]), ['JOY2 Disc1']);
  eq('D16 アルバム名の Disc 表記がフォルダと違う場合はフォルダに合わせる',
    displays([track('/m/JOY2/Disc2/b.m4a', 'JOY2 Disc1')]), ['JOY2 Disc2']);

  // 同じアルバム名でもアーティストが違えば別グループ（タグ判定が混ざらない）
  eq('D17 別アーティストの同名アルバムに disc 判定が漏れない',
    displays([
      track('/m/B/x1.m4a', 'B', 'Artist1', { discNo: 1, discOf: 2 }),
      track('/m/B/y1.m4a', 'B', 'Artist2', { discNo: 1, discOf: 1 }),
    ]),
    ['B Disc1', 'B']);
}

// ---------- readTrack の disc タグ ----------
async function readTrackTests() {
  const fakeMm = {
    parseFile: async () => ({
      common: {
        title: '曲', artist: 'Artist', album: 'JOY2',
        track: { no: 3, of: 10 }, disk: { no: 2, of: 4 },
      },
      format: { duration: 123 },
    }),
  };
  const t = await _test.readTrack(fakeMm, '/music/JOY2/Disc2/b.m4a');
  eq('R1 disk.no/of を discNo/discOf に写す', [t.discNo, t.discOf], [2, 4]);
  eq('R2 既存フィールドは従来通り', [t.title, t.artist, t.album, t.trackNo],
    ['曲', 'Artist', 'JOY2', 3]);

  const noTagMm = { parseFile: async () => { throw new Error('no tag'); } };
  const t2 = await _test.readTrack(noTagMm, '/music/x/y.m4a');
  eq('R3 タグが読めなければ discNo/discOf は 0', [t2.discNo, t2.discOf], [0, 0]);
  eq('R4 タグなしは不明なアルバム表示のまま', t2.album, '不明なアルバム');
}

(async () => {
  await scanTests();
  discTests();
  await readTrackTests();
  fs.rmSync(WORK, { recursive: true, force: true });
  console.log('\n' + passed + '/' + (passed + failed) + ' passed');
  process.exit(failed ? 1 : 0);
})().catch((e) => {
  console.error('TEST ERROR: ' + (e && e.stack ? e.stack : e));
  process.exit(2);
});
