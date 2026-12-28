package com.kinako.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * ★レートで自動的に集めるプレイリスト（「レート4以上」）の純粋ロジック。
 * 保存はせず、開くたびに現在のレートから集め直すので、
 * レートを変えれば次に開いたとき（開いている間も）追随する。
 */
public final class RatingPlaylist {

    /** 自動プレイリストに入る最低レート。 */
    public static final int MIN_RATING = 4;

    public interface RatingLookup {
        int ratingOf(Song song);
    }

    private RatingPlaylist() {}

    /**
     * レート MIN_RATING 以上の曲を集める。
     * 並びはレートの高い順、同レートはアーティスト→アルバム→トラック順。
     */
    public static List<Song> collect(List<Song> allSongs, RatingLookup lookup) {
        List<Song> result = new ArrayList<>();
        if (allSongs == null || lookup == null) return result;
        for (Song song : allSongs) {
            if (song != null && lookup.ratingOf(song) >= MIN_RATING) {
                result.add(song);
            }
        }
        Collections.sort(result, new Comparator<Song>() {
            @Override
            public int compare(Song a, Song b) {
                int byRating = Integer.compare(
                        lookup.ratingOf(b), lookup.ratingOf(a));
                if (byRating != 0) return byRating;
                int byArtist = lower(a.artist).compareTo(lower(b.artist));
                if (byArtist != 0) return byArtist;
                int byAlbum = lower(a.album).compareTo(lower(b.album));
                if (byAlbum != 0) return byAlbum;
                int byTrack = Integer.compare(a.track, b.track);
                if (byTrack != 0) return byTrack;
                return lower(a.title).compareTo(lower(b.title));
            }
        });
        return result;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
