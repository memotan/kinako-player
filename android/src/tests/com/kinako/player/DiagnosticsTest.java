package com.kinako.player;

import java.util.ArrayList;
import java.util.List;

/** Diagnostics の純粋ロジックの JVM テスト。失敗したら exit 1。 */
public final class DiagnosticsTest {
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

    private static Diagnostics.TrackInfo track(long id, String title,
            String artist, String album, long durationMs) {
        Diagnostics.TrackInfo t = new Diagnostics.TrackInfo();
        t.id = id;
        t.title = title;
        t.artist = artist;
        t.album = album;
        t.durationMs = durationMs;
        t.fileName = title + ".mp3";
        t.relativePath = "Music/";
        t.sizeBytes = 5000000;
        t.mimeType = "audio/mpeg";
        return t;
    }

    public static void main(String[] args) {
        // ---- normalizeTitle ----
        check("normalize strips spaces and punctuation",
                Diagnostics.normalizeTitle(" 僕らの 夏の夢! ")
                        .equals(Diagnostics.normalizeTitle("僕らの夏の夢")));
        check("normalize fullwidth and case",
                Diagnostics.normalizeTitle("ＲＥＢＯＲＮ")
                        .equals(Diagnostics.normalizeTitle("reborn")));
        check("normalize null -> empty",
                Diagnostics.normalizeTitle(null).isEmpty());

        // ---- isTitleProblem ----
        check("empty title is problem", Diagnostics.isTitleProblem(""));
        check("null title is problem", Diagnostics.isTitleProblem(null));
        check("replacement char is problem",
                Diagnostics.isTitleProblem("曲�名"));
        check("track number title is problem",
                Diagnostics.isTitleProblem("トラック#3"));
        check("Track 01 is problem", Diagnostics.isTitleProblem("Track 01"));
        check("digits only is problem", Diagnostics.isTitleProblem("03"));
        check("mojibake is problem",
                Diagnostics.isTitleProblem("縺ｼ縺上ｉ"));
        check("normal title ok", !Diagnostics.isTitleProblem("僕らの夏の夢"));
        check("title containing track word ok",
                !Diagnostics.isTitleProblem("Track of Life"));

        // ---- isUnknownName ----
        check("<unknown> is unknown", Diagnostics.isUnknownName("<unknown>"));
        check("empty is unknown", Diagnostics.isUnknownName(""));
        check("不明なアーティスト is unknown",
                Diagnostics.isUnknownName("不明なアーティスト"));
        check("normal artist ok", !Diagnostics.isUnknownName("山下達郎"));

        // ---- analyze: duplicates ----
        List<Diagnostics.TrackInfo> tracks = new ArrayList<>();
        tracks.add(track(1, "僕らの夏の夢", "山下達郎", "JOY2", 299000));
        tracks.add(track(2, "僕らの夏の夢", "山下達郎", "Ray of Hope", 300500));
        // 同名でも長さが大きく違うものは重複にしない（別バージョン）
        tracks.add(track(3, "REBORN", "山下達郎", "SOFTLY", 363000));
        tracks.add(track(4, "REBORN", "山下達郎", "JOY2", 432000));
        // 3曲の重複グループ
        tracks.add(track(5, "SPARKLE", "山下達郎", "JOY2", 240000));
        tracks.add(track(6, "SPARKLE", "山下達郎", "JOY2", 241000));
        tracks.add(track(7, "sparkle", "山下達郎", "不明なアルバム", 242000));
        // 異常系
        tracks.add(track(8, "トラック#1", "<unknown>", "<unknown>", 200000));
        tracks.add(track(9, "", "誰か", "アルバム", 0));
        tracks.add(track(10, "短い曲", "誰か", "アルバム", 5000));
        Diagnostics.TrackInfo ring = track(11, "着信音", "誰か", "アルバム", 3000);
        ring.isRingtone = true;
        tracks.add(ring);
        tracks.add(track(12, "普通の曲", "誰か", "アルバム", 210000));

        Diagnostics.Result r = Diagnostics.analyze(tracks);
        check("total counts all", r.total == 12);
        check("duplicate groups = 2", r.duplicateGroups.size() == 2);
        check("duplicate tracks = 5", r.duplicateTrackCount == 5);
        check("title problems = 2", r.titleProblems.size() == 2);
        check("unknown artist = 1", r.unknownArtist.size() == 1);
        check("unknown album = 2", r.unknownAlbum.size() == 2);
        check("duration problems = 2 (zero + short, ringtone excluded)",
                r.durationProblems.size() == 2);

        // ---- analyze: empty / null ----
        check("null list -> zero", Diagnostics.analyze(null).total == 0);
        check("empty list -> zero",
                Diagnostics.analyze(new ArrayList<>()).total == 0);

        // ---- toJson ----
        String json = Diagnostics.toJson(tracks, r,
                "2026-12-21T18:40:00+09:00", "0.3.6");
        check("json has total", json.contains("\"total\":12"));
        check("json has summary", json.contains("\"duplicateGroups\":2"));
        check("json has all tracks", json.contains("\"id\":12"));
        check("json escapes quotes",
                Diagnostics.toJson(
                        java.util.Collections.singletonList(
                                track(99, "a\"b\\c", "x", "y", 1000)),
                        Diagnostics.analyze(new ArrayList<>()), "", "")
                        .contains("a\\\"b\\\\c"));

        System.out.println("----");
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
