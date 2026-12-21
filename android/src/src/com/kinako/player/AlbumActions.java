package com.kinako.player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * アルバム単位の操作（再生画面からアルバムへ飛ぶ／アルバムごと
 * プレイリストに追加）の純粋ロジック。Android に依存しないので
 * JVM テストでそのまま検証できる。
 */
final class AlbumActions {

    private AlbumActions() {
    }

    /**
     * アルバムグループのキー。MainActivity.buildGroups のキー付けと
     * 同じ規則: 不明なアルバムは全部ひとまとめ、それ以外は
     * albumId ＋アルバム名（小文字）で区別する。
     */
    static String albumKey(String album, long albumId) {
        if (album == null || album.equals("不明なアルバム")) {
            return "album:unknown";
        }
        return "album:" + albumId + ":" + album.toLowerCase(Locale.ROOT);
    }

    /**
     * グループ一覧（キーの並び）の中から、対象キーのグループ位置を返す。
     * 見つからなければ -1。
     */
    static int findGroupIndex(List<String> groupKeys, String targetKey) {
        if (groupKeys == null || targetKey == null) return -1;
        for (int i = 0; i < groupKeys.size(); i++) {
            if (targetKey.equals(groupKeys.get(i))) return i;
        }
        return -1;
    }

    /**
     * プレイリストへまとめて追加するとき、実際に追加する候補の位置を
     * 候補の並び順のまま返す。
     *
     * existingKeys: すでにプレイリストに入っている曲のキー集合。
     * candidateKeySets: 候補1曲ごとのキー集合（主キー＋旧形式キーなど、
     *   どれか1つでも既存と一致すれば重複とみなす）。
     * 候補同士の重複も、最初に出てきたものだけを残す。
     */
    static List<Integer> selectNewIndices(Set<String> existingKeys,
                                          List<? extends Set<String>> candidateKeySets) {
        List<Integer> result = new ArrayList<>();
        if (candidateKeySets == null) return result;
        Set<String> seen = new HashSet<>();
        if (existingKeys != null) seen.addAll(existingKeys);
        for (int i = 0; i < candidateKeySets.size(); i++) {
            Set<String> keys = candidateKeySets.get(i);
            if (keys == null || keys.isEmpty()) continue;
            boolean duplicate = false;
            for (String key : keys) {
                if (key != null && seen.contains(key)) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) continue;
            result.add(i);
            for (String key : keys) {
                if (key != null) seen.add(key);
            }
        }
        return result;
    }
}
