package com.kinako.player;

import java.util.ArrayList;
import java.util.List;

/** Dedup の純粋ロジックの JVM テスト。失敗したら exit 1。 */
public final class DedupTest {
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
            String artist, String album, long durationMs, String path,
            long sizeBytes) {
        Diagnostics.TrackInfo t = new Diagnostics.TrackInfo();
        t.id = id;
        t.title = title;
        t.artist = artist;
        t.album = album;
        t.durationMs = durationMs;
        int slash = path.lastIndexOf('/');
        t.relativePath = path.substring(0, slash + 1);
        t.fileName = path.substring(slash + 1);
        t.sizeBytes = sizeBytes;
        t.mimeType = "audio/mpeg";
        return t;
    }

    private static boolean hasCandidate(List<Dedup.Candidate> cs, long id) {
        for (Dedup.Candidate c : cs) if (c.delete.id == id) return true;
        return false;
    }

    public static void main(String[] args) {
        List<Diagnostics.TrackInfo> tracks = new ArrayList<>();
        // 同一アルバム二重取り込み: 音質の高い方(2)を残し 1 が候補
        tracks.add(track(1, "Song A", "Artist", "Album", 200000,
                "Music/アーティスト/Album - 2000/01 - Song A.m4a", 3200000));
        tracks.add(track(2, "Song A", "Artist", "Album", 200000,
                "Music/Artist/Album - 2000/01 - Song A.m4a", 8000000));
        // 別アルバム収録: 候補にしない
        tracks.add(track(3, "Song B", "Artist", "Album", 200000,
                "Music/Artist/Album - 2000/02 - Song B.m4a", 8000000));
        tracks.add(track(4, "Song B", "Artist", "Best Album", 201000,
                "Music/Artist/Best Album - 2010/01 - Song B.m4a", 8000000));
        // 同名別曲（別アーティスト）: 候補にしない
        tracks.add(track(5, "Song C", "Artist", "Album", 200000,
                "Music/Artist/Album - 2000/03 - Song C.m4a", 8000000));
        tracks.add(track(6, "Song C", "Other", "Other Album", 200000,
                "Music/Other/Other Album - 2000/01 - Song C.m4a", 8000000));
        // Spotify コピー: 本物があれば候補
        tracks.add(track(7, "Song D", "Artist", "Album", 200000,
                "Music/Artist/Album - 2000/04 - Song D.m4a", 8000000));
        tracks.add(track(8, "Song D", "Artist", "Album", 200000,
                "Music/Spotify/Synced files/SongD.m4a", 8000000));
        // Other music コピー vs アルバム収録: コピーだけ候補
        tracks.add(track(9, "Song E", "Artist", "Other music", 200000,
                "Music/Artist/Other music/00 - Song E.mp3", 8000000));
        tracks.add(track(10, "Song E", "Artist", "Album", 200500,
                "Music/Artist/Album - 2000/05 - Song E.m4a", 4000000));
        // 本物がない未整理コピー同士: Other music を残し Spotify コピーが候補
        tracks.add(track(11, "Song F", "Artist", "Other music", 200000,
                "Music/Artist/Other music/00 - Song F.mp3", 8000000));
        tracks.add(track(12, "Song F", "Artist", "Artist", 200000,
                "Music/Spotify/Synced files/SongF.mp3", 8000000));
        // 通知音: 本体は残し、アプリ側コピーだけ候補
        tracks.add(track(13, "Slack - Ding", "<unknown>", "Notifications",
                2000, "Notifications/Slack - Ding.mp3", 40000));
        tracks.add(track(14, "Slack - Ding", "<unknown>", "Notifications",
                2000, "Android/media/com.Slack/Notifications/Slack - Ding.mp3",
                40000));
        // Download 直下のタグなしコピー: Music 側に同じ曲があれば候補
        tracks.add(track(15, "3-Song-G", "<unknown>", "Download", 200000,
                "Download/3-Song-G.aac", 4000000));
        tracks.add(track(16, "Song G", "Artist", "Album", 200500,
                "Music/Artist/Album - 2000/06 - Song G.m4a", 8000000));
        // Single 盤と通常盤: 別収録として残す
        tracks.add(track(17, "Song H", "Artist", "Song H", 200000,
                "Music/Artist/Song H - 2007/01 - Song H.m4a", 8000000));
        tracks.add(track(18, "Song H", "Artist", "Song H", 201000,
                "Music/Artist/Song H - Single - 2007/01 - Song H.mp3",
                3200000));

        List<Dedup.Candidate> cs = Dedup.findCandidates(tracks);
        check("low bitrate duplicate is candidate", hasCandidate(cs, 1));
        check("high bitrate kept", !hasCandidate(cs, 2));
        check("different album kept", !hasCandidate(cs, 3)
                && !hasCandidate(cs, 4));
        check("same title different artist kept", !hasCandidate(cs, 5)
                && !hasCandidate(cs, 6));
        check("spotify copy is candidate", hasCandidate(cs, 8));
        check("other music copy is candidate", hasCandidate(cs, 9));
        check("album track kept over other music copy",
                !hasCandidate(cs, 10));
        check("junk-only pair keeps other music, spotify copy candidate",
                !hasCandidate(cs, 11) && hasCandidate(cs, 12));
        check("notification original kept", !hasCandidate(cs, 13));
        check("app notification copy is candidate", hasCandidate(cs, 14));
        check("download tagless copy is candidate", hasCandidate(cs, 15));
        check("single edition kept", !hasCandidate(cs, 17)
                && !hasCandidate(cs, 18));
        check("candidate count = 6", cs.size() == 6);

        // 混在組: 別アーティストが混ざっても、同一アーティストの
        // 未整理コピーだけ候補（別アーティスト版は触らない）
        List<Diagnostics.TrackInfo> mixed = new ArrayList<>();
        mixed.add(track(21, "Song I", "Artist", "Album", 200000,
                "Music/Artist/Album - 2000/01 - Song I.m4a", 8000000));
        mixed.add(track(22, "Song I", "Artist", "Other music", 200500,
                "Music/Artist/Other music/00 - Song I.m4a", 8000000));
        mixed.add(track(23, "Song I", "Cover Artist", "Cover Album", 201000,
                "Music/Cover/Cover Album - 2001/01 - Song I.m4a", 8000000));
        List<Dedup.Candidate> mixedCs = Dedup.findCandidates(mixed);
        check("mixed group: only same-artist junk copy is candidate",
                mixedCs.size() == 1 && hasCandidate(mixedCs, 22));

        // 同一アルバム二重フォルダ＋別アルバム収録＋同名別曲の混在:
        // 空白ゆれアーティストの二重取り込みだけ候補
        List<Diagnostics.TrackInfo> sub = new ArrayList<>();
        sub.add(track(31, "Song J", "中島 美嘉", "アルバム情報なし", 200000,
                "Music/中島 美嘉/アルバム情報なし/03 - Song J.m4a", 8000000));
        sub.add(track(32, "Song J", "中島美嘉", "アルバム情報なし", 200000,
                "Music/中島美嘉/アルバム情報なし/03 - Song J.m4a", 9000000));
        sub.add(track(33, "Song J", "中島 美嘉", "LOVE", 201000,
                "Music/中島 美嘉/LOVE - 2003/04 - Song J.m4a", 9000000));
        sub.add(track(34, "Song J", "別人", "別アルバム", 200500,
                "Music/別人/別アルバム - 2004/01 - Song J.m4a", 9000000));
        List<Dedup.Candidate> subCs = Dedup.findCandidates(sub);
        check("same-album subcluster only, best/other-artist kept",
                subCs.size() == 1 && hasCandidate(subCs, 31));
        check("coreTitle strips track prefix and copy suffix",
                Dedup.coreTitle("12-Song-Name-_NEW-REMIX_")
                        .equals(Diagnostics.normalizeTitle("Song Name (NEW REMIX)"))
                && Dedup.coreTitle("Song-1")
                        .equals(Diagnostics.normalizeTitle("Song")));
        check("empty list -> no candidates",
                Dedup.findCandidates(new ArrayList<>()).isEmpty());
        check("null list -> no candidates",
                Dedup.findCandidates(null).isEmpty());

        System.out.println("----");
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
