package com.kinako.player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** RatingPlaylist の純粋ロジックの JVM テスト。失敗したら exit 1。 */
public final class RatingPlaylistTest {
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

    private static Song song(long id, String title, String artist,
                             String album, int track) {
        return new Song(id, title, artist, album, 1000, 1, track);
    }

    public static void main(String[] args) {
        final Map<Long, Integer> ratings = new HashMap<>();
        RatingPlaylist.RatingLookup lookup = song -> {
            Integer r = ratings.get(song.id);
            return r == null ? 0 : r;
        };

        Song a = song(1, "A", "Artist1", "Album1", 1);
        Song b = song(2, "B", "Artist1", "Album1", 2);
        Song c = song(3, "C", "Artist2", "Album2", 1);
        Song d = song(4, "D", "Artist1", "Album0", 1);
        Song e = song(5, "E", "Artist3", "Album3", 1);
        List<Song> all = Arrays.asList(a, b, c, d, e);
        ratings.put(1L, 5);
        ratings.put(2L, 4);
        ratings.put(3L, 3);
        ratings.put(4L, 4);
        // e は未評価

        List<Song> collected = RatingPlaylist.collect(all, lookup);
        check("only rating 4 and 5", collected.size() == 3
                && !collected.contains(c) && !collected.contains(e));
        check("rating 5 first", collected.get(0).id == 1);
        check("same rating sorted by artist/album/track",
                collected.get(1).id == 4 && collected.get(2).id == 2);

        // レート変更に追随する（集め直せば最新になる）
        ratings.put(3L, 5);
        ratings.put(1L, 2);
        List<Song> recollected = RatingPlaylist.collect(all, lookup);
        check("follows rating changes", recollected.size() == 3
                && recollected.get(0).id == 3
                && !recollected.contains(a));

        // 0曲でも壊れない
        ratings.clear();
        check("empty when nothing rated 4+",
                RatingPlaylist.collect(all, lookup).isEmpty());
        check("empty library", RatingPlaylist.collect(
                new ArrayList<Song>(), lookup).isEmpty());
        check("null inputs", RatingPlaylist.collect(null, lookup).isEmpty()
                && RatingPlaylist.collect(all, null).isEmpty());

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
