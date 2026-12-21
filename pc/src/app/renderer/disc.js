'use strict';
// アルバムの Disc 分け判定（v0.1.3）
// ブラウザでは window.KinakoDisc、Node（テスト）では module.exports として読める。
//
// 判定の優先順位:
//   1. 親フォルダ名が Disc 表記（Disc1 / Disc 2 / DISC-3 / CD1 / Bonus Disc など）
//      → その表記を使う。Bonus Disc を「Disc4」などに化けさせないため、
//        タグの disc 番号よりフォルダ名を優先する（ユーザーのフォルダ分けが正）。
//   2. フォルダ名に Disc 表記がない場合だけ、タグの disc 番号（discNo/discOf）を使う。
//      ただし 1枚組（disc 1/1 や disc 1 のみ）の通常アルバムは分けない。
//      複数枚組と分かる場合（discOf > 1、discNo > 1、同じアルバム内に
//      複数の discNo が混在）だけ「DiscN」を付ける。
//   3. どちらもなければ今まで通りアルバム名そのまま。
// 並び順は Disc1 → Disc2 → … → Bonus Disc（最後）。
(function (root, factory) {
  const api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.KinakoDisc = api;
})(typeof self !== 'undefined' ? self : this, function () {

  // フォルダ名の末尾にある Disc 表記。例: "Disc1" "Disc 2" "DISC-3" "CD1"
  // "JOY2 Disc1" "[Disc 2]" "Bonus Disc" "BonusDisc" "Bonus CD"
  // （\u3010 \u3011 は全角の隅付き括弧）
  const DISC_SUFFIX_RE =
    /(?:^|[\s\-_(\[\u3010])((?:bonus[\s\-_]*)?(?:disc|disk|cd|ディスク)[\s\-_]*(\d+)?)\s*[)\]\u3011]?\s*$/i;

  // フォルダ名から Disc 情報 {label, order, no, bonus} を取る。なければ null。
  function parseDiscFolderName(name) {
    if (!name) return null;
    const m = String(name).trim().match(DISC_SUFFIX_RE);
    if (!m) return null;
    const isBonus = /^bonus/i.test(m[1]);
    const no = m[2] ? parseInt(m[2], 10) : null;
    if (isBonus) {
      // "Bonus Disc" / "Bonus Disc 2"。番号なしでも Bonus として扱う。
      return {
        label: 'Bonus Disc' + (no ? ' ' + no : ''),
        order: 1000 + (no || 0),
        no: no,
        bonus: true,
      };
    }
    if (!no || no < 1) return null; // "Disc" "CD" だけのフォルダ名は分けない
    return { label: 'Disc' + no, order: no, no: no, bonus: false };
  }

  function parentFolderName(filePath) {
    if (!filePath) return '';
    const parts = String(filePath).split(/[\\/]+/).filter(Boolean);
    return parts.length >= 2 ? parts[parts.length - 2] : '';
  }

  function folderDiscOf(track) {
    return parseDiscFolderName(parentFolderName(track && track.path));
  }

  // アルバム名末尾の Disc 表記を取り除く（"JOY2 Disc1" -> "JOY2"）。
  // 番号なしの "CD" などは題名の一部かもしれないので取り除かない。
  // 取り除いた結果が空になる場合は元のまま返す。
  function stripDiscSuffix(album) {
    const stripped = String(album || '').replace(
      /[\s\-_(\[\u3010]*(?:bonus[\s\-_]*(?:disc|disk|cd|ディスク)[\s\-_]*\d*|(?:disc|disk|cd|ディスク)[\s\-_]*\d+)\s*[)\]\u3011]?\s*$/i, '');
    return stripped.trim() ? stripped.trim() : String(album || '');
  }

  function tagDiscNo(track) {
    const no = track && track.discNo;
    return (typeof no === 'number' && no >= 1) ? Math.floor(no) : null;
  }
  function tagDiscOf(track) {
    const of = track && track.discOf;
    return (typeof of === 'number' && of >= 1) ? Math.floor(of) : null;
  }

  // tracks 全体から、各曲の Disc 判定を path -> {label, order, baseAlbum, displayAlbum}
  // の Map で返す。label が null の曲は通常アルバム（表示名はアルバム名そのまま）。
  // 同じアルバム名・アーティストの組の中でタグの disc 番号を見て
  // 「複数枚組かどうか」を決めるため、曲単体ではなく全体を渡すこと。
  function resolveDiscs(tracks) {
    const groups = new Map(); // album + 改行 + artist -> tracks[]
    for (const t of tracks || []) {
      const key = (t.album || '') + '\n' + (t.artist || '');
      if (!groups.has(key)) groups.set(key, []);
      groups.get(key).push(t);
    }
    const result = new Map();
    for (const list of groups.values()) {
      const tagNos = new Set();
      let tagIsMulti = false;
      for (const t of list) {
        const no = tagDiscNo(t);
        const of = tagDiscOf(t);
        if (no) tagNos.add(no);
        if ((of && of > 1) || (no && no > 1)) tagIsMulti = true;
      }
      if (tagNos.size > 1) tagIsMulti = true;

      for (const t of list) {
        let disc = folderDiscOf(t); // フォルダ名優先
        if (!disc && tagIsMulti) {
          const no = tagDiscNo(t);
          if (no) disc = { label: 'Disc' + no, order: no, no: no, bonus: false };
        }
        const album = t.album || '';
        if (!disc) {
          result.set(t.path, {
            label: null, order: 0, baseAlbum: album, displayAlbum: album,
          });
        } else {
          const baseAlbum = stripDiscSuffix(album);
          result.set(t.path, {
            label: disc.label,
            order: disc.order,
            baseAlbum: baseAlbum,
            displayAlbum: baseAlbum + ' ' + disc.label,
          });
        }
      }
    }
    return result;
  }

  return {
    parseDiscFolderName,
    parentFolderName,
    folderDiscOf,
    stripDiscSuffix,
    resolveDiscs,
  };
});
