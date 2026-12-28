package com.kinako.player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** SearchQueue の純粋ロジックの JVM テスト。失敗したら exit 1。 */
public final class SearchQueueTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("PASS: " + name);
        } else {
            failed++;
            System.out.println("FAIL: " + name);
        }
    }

    private static Song song(long id) {
        return new Song(id, "曲" + id, "アーティスト", "アルバム", 1000, 1, (int) id);
    }

    public static void main(String[] args) {
        List<Song> visible = Arrays.asList(song(1), song(2), song(3), song(4));

        // 順番に再生: 表示順そのまま、先頭から、シャッフルOFF
        SearchQueue.Plan sequential = SearchQueue.plan(visible, false, new Random(1));
        check("sequential plan exists", sequential != null);
        check("sequential queue is display order",
                sequential.queue.size() == 4
                        && sequential.queue.get(0).id == 1
                        && sequential.queue.get(1).id == 2
                        && sequential.queue.get(2).id == 3
                        && sequential.queue.get(3).id == 4);
        check("sequential starts at first", sequential.startIndex == 0);
        check("sequential shuffle off", !sequential.shuffle);

        // キューはコピー（元のリストを変えても影響しない）
        List<Song> mutable = new ArrayList<>(visible);
        SearchQueue.Plan copy = SearchQueue.plan(mutable, false, null);
        mutable.clear();
        check("queue is a copy", copy.queue.size() == 4);

        // シャッフル再生: 中身は検索結果そのまま、シャッフルON、開始位置は範囲内
        boolean startVaried = false;
        int firstStart = -1;
        Random rng = new Random(42);
        for (int seed = 0; seed < 50; seed++) {
            SearchQueue.Plan shuffled =
                    SearchQueue.plan(visible, true, rng);
            if (shuffled == null || !shuffled.shuffle
                    || shuffled.queue.size() != 4
                    || shuffled.startIndex < 0 || shuffled.startIndex >= 4) {
                check("shuffle plan valid (seed " + seed + ")", false);
                break;
            }
            if (firstStart < 0) firstStart = shuffled.startIndex;
            else if (shuffled.startIndex != firstStart) startVaried = true;
        }
        check("shuffle start index varies", startVaried);

        // 1曲だけのシャッフルは先頭から
        SearchQueue.Plan single = SearchQueue.plan(
                Arrays.asList(song(9)), true, new Random(3));
        check("single song shuffle starts at 0",
                single != null && single.startIndex == 0 && single.shuffle);

        // シャッフルONで▶: キュー中身は表示順のまま、開始だけランダム
        SearchQueue.Plan shuffleOn =
                SearchQueue.plan(visible, true, new Random(7));
        check("shuffle-on queue keeps display order",
                shuffleOn.queue.get(0).id == 1
                        && shuffleOn.queue.get(3).id == 4
                        && shuffleOn.shuffle);
        // シャッフルをオフに戻して▶: 先頭から順番に
        SearchQueue.Plan shuffleOff =
                SearchQueue.plan(visible, false, new Random(7));
        check("shuffle-off again starts at first",
                shuffleOff.startIndex == 0 && !shuffleOff.shuffle);

        // 空・null は再生しない
        check("empty -> null",
                SearchQueue.plan(new ArrayList<Song>(), false, null) == null
                        && SearchQueue.plan(new ArrayList<Song>(), true, null) == null);
        check("null -> null", SearchQueue.plan(null, false, null) == null);

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
