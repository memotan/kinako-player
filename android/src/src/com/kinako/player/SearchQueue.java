package com.kinako.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 検索結果をそのまま再生キューにするための純粋ロジック。
 * キューの中身は表示順のままコピーし、開始位置とシャッフル有無だけ決める。
 * シャッフルのときは開始位置をランダムに選び、以降の曲順は
 * MusicService のシャッフル（次曲をランダムに選ぶ）に任せる。
 */
public final class SearchQueue {

    public static final class Plan {
        public final List<Song> queue;
        public final int startIndex;
        public final boolean shuffle;

        Plan(List<Song> queue, int startIndex, boolean shuffle) {
            this.queue = queue;
            this.startIndex = startIndex;
            this.shuffle = shuffle;
        }
    }

    private SearchQueue() {}

    /**
     * @return 再生プラン。検索結果が空（または null）なら null。
     */
    public static Plan plan(List<Song> visible, boolean shuffle, Random random) {
        if (visible == null || visible.isEmpty()) return null;
        List<Song> queue = new ArrayList<>(visible);
        int startIndex = 0;
        if (shuffle && queue.size() > 1) {
            Random rng = random != null ? random : new Random();
            startIndex = rng.nextInt(queue.size());
        }
        return new Plan(queue, startIndex, shuffle);
    }
}
