package com.kinako.player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 重複整理の削除候補判定（純粋ロジック、Android API に依存しない）。
 *
 * 方針:
 * - 同一アーティスト・同一アルバムの二重取り込みは、音質（ビットレート相当）
 *   が高い方を残し、他を候補にする。未整理コピー置き場（Spotify の同期
 *   フォルダ、Download 直下、Other music、アプリの通知音コピー）は本物より
 *   先に候補にする。
 * - 別アルバム収録・同名別曲は候補にしない。グループ内に別のアーティストが
 *   混ざる場合も、判断が割れるので候補にしない。
 * - 通知音・着信音フォルダ自体は対象外（アプリ側コピーだけ候補）。
 * - Download 直下のタグなしファイルは、ファイル名から曲名を取り直して
 *   Music 側に同じ曲があれば候補にする。
 */
public final class Dedup {
    private Dedup() {}

    public static final class Candidate {
        public Diagnostics.TrackInfo delete;
        public Diagnostics.TrackInfo keep;
        public String reason = "";
    }

    private static String path(Diagnostics.TrackInfo t) {
        return t.relativePath + t.fileName;
    }

    private static String topFolder(Diagnostics.TrackInfo t) {
        String p = t.relativePath;
        int slash = p.indexOf('/');
        return slash >= 0 ? p.substring(0, slash) : p;
    }

    /** 通知音・着信音フォルダ自体（整理対象外）か。 */
    private static boolean isExcludedFolder(Diagnostics.TrackInfo t) {
        String top = topFolder(t);
        return top.equals("Notifications") || top.equals("Ringtones")
                || top.equals("Alarms");
    }

    /** 未整理コピー置き場にあるか。理由文字列を返す（なければ null）。 */
    private static String junkReason(Diagnostics.TrackInfo t) {
        String p = path(t);
        if (p.contains("/Spotify/Synced files/")
                || p.startsWith("Music/Spotify/")) {
            return "Spotifyの同期コピー";
        }
        if (t.relativePath.equals("Download/")
                || t.relativePath.equals("Download")) {
            return "Download直下のコピー";
        }
        if (Diagnostics.normalizeTitle(t.album).equals("othermusic")
                || p.contains("/Other music/")) {
            return "Other musicの未整理コピー";
        }
        if (p.startsWith("Android/media/") && p.contains("/Notifications/")) {
            return "アプリの通知音コピー";
        }
        return null;
    }

    private static double bitrate(Diagnostics.TrackInfo t) {
        if (t.durationMs <= 0) return 0;
        return (double) t.sizeBytes * 8.0 / t.durationMs * 1000.0;
    }

    /** 残す側の優先度比較。正なら a を残す。 */
    private static int keepCompare(Diagnostics.TrackInfo a,
                                   Diagnostics.TrackInfo b,
                                   Map<String, Integer> folderCounts) {
        boolean aJunk = junkReason(a) != null;
        boolean bJunk = junkReason(b) != null;
        if (aJunk != bJunk) return aJunk ? -1 : 1;
        int byBitrate = Double.compare(bitrate(a), bitrate(b));
        if (byBitrate != 0) return byBitrate;
        int ac = folderCounts.containsKey(a.relativePath)
                ? folderCounts.get(a.relativePath) : 0;
        int bc = folderCounts.containsKey(b.relativePath)
                ? folderCounts.get(b.relativePath) : 0;
        if (ac != bc) return ac - bc;
        return Long.compare(b.id, a.id);
    }

    private static Diagnostics.TrackInfo bestKeep(
            List<Diagnostics.TrackInfo> list,
            Map<String, Integer> folderCounts) {
        Diagnostics.TrackInfo best = null;
        for (Diagnostics.TrackInfo t : list) {
            if (best == null || keepCompare(t, best, folderCounts) > 0) {
                best = t;
            }
        }
        return best;
    }

    /** フォルダ名に Single 表記があるか（別エディション判定用）。 */
    private static boolean folderSaysSingle(Diagnostics.TrackInfo t) {
        String p = t.relativePath;
        String trimmed = p.endsWith("/") ? p.substring(0, p.length() - 1) : p;
        int slash = trimmed.lastIndexOf('/');
        String folder = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        return Diagnostics.normalizeTitle(folder).contains("single");
    }

    public static List<Candidate> findCandidates(
            List<Diagnostics.TrackInfo> tracks) {
        List<Candidate> out = new ArrayList<>();
        if (tracks == null || tracks.isEmpty()) return out;

        Map<String, Integer> folderCounts = new HashMap<>();
        for (Diagnostics.TrackInfo t : tracks) {
            Integer c = folderCounts.get(t.relativePath);
            folderCounts.put(t.relativePath, c == null ? 1 : c + 1);
        }

        Set<Long> candidateIds = new HashSet<>();
        Diagnostics.Result diag = Diagnostics.analyze(tracks);

        for (List<Diagnostics.TrackInfo> group : diag.duplicateGroups) {
            // アーティスト不明は同一視の邪魔をしない（ワイルドカード）。
            Set<String> artists = new HashSet<>();
            Set<String> albums = new HashSet<>();
            for (Diagnostics.TrackInfo t : group) {
                if (!Diagnostics.isUnknownName(t.artist)) {
                    artists.add(Diagnostics.normalizeTitle(t.artist));
                }
                albums.add(Diagnostics.normalizeTitle(t.album));
            }
            // 別アーティストが混ざる組は同名別曲の可能性があるので触らない。
            if (artists.size() > 1) continue;

            if (albums.size() == 1) {
                // 同一アルバムの二重取り込み。ただし Single 盤と通常盤の
                // ようにエディションが違う組は別収録として残す。
                boolean anySingle = false;
                boolean allSingle = true;
                for (Diagnostics.TrackInfo t : group) {
                    if (folderSaysSingle(t)) anySingle = true;
                    else allSingle = false;
                }
                if (anySingle && !allSingle) continue;

                Diagnostics.TrackInfo keep = bestKeep(group, folderCounts);
                for (Diagnostics.TrackInfo t : group) {
                    if (t == keep || isExcludedFolder(t)) continue;
                    Candidate c = new Candidate();
                    c.delete = t;
                    c.keep = keep;
                    String junk = junkReason(t);
                    c.reason = junk != null ? junk
                            : "同じアルバムの二重取り込み（音質の高い方を残します）";
                    out.add(c);
                    candidateIds.add(t.id);
                }
            } else {
                // アルバムが違う組は、未整理コピーだけを候補にする。
                // 本物（アルバムフォルダ側）がない組は触らない。
                List<Diagnostics.TrackInfo> junks = new ArrayList<>();
                List<Diagnostics.TrackInfo> reals = new ArrayList<>();
                for (Diagnostics.TrackInfo t : group) {
                    if (junkReason(t) != null) junks.add(t);
                    else if (!isExcludedFolder(t)) reals.add(t);
                }
                if (junks.isEmpty() || reals.isEmpty()) continue;
                Diagnostics.TrackInfo keep = bestKeep(reals, folderCounts);
                for (Diagnostics.TrackInfo t : junks) {
                    if (isExcludedFolder(t)) continue;
                    Candidate c = new Candidate();
                    c.delete = t;
                    c.keep = keep;
                    c.reason = junkReason(t);
                    out.add(c);
                    candidateIds.add(t.id);
                }
            }
        }

        // Download 直下のタグなしファイル: ファイル名から曲名を取り直し、
        // Music 側に同じ曲（長さ±2秒）があれば候補にする。
        for (Diagnostics.TrackInfo t : tracks) {
            if (candidateIds.contains(t.id)) continue;
            if (!t.relativePath.equals("Download/")
                    && !t.relativePath.equals("Download")) continue;
            if (!Diagnostics.isUnknownName(t.artist)) continue;
            String core = coreTitle(t.title);
            if (core.isEmpty()) continue;
            Diagnostics.TrackInfo keep = null;
            for (Diagnostics.TrackInfo other : tracks) {
                if (other.id == t.id) continue;
                if (!other.relativePath.startsWith("Music/")) continue;
                if (junkReason(other) != null) continue;
                if (candidateIds.contains(other.id)) continue;
                if (!Diagnostics.normalizeTitle(other.title).equals(core)) {
                    continue;
                }
                if (Math.abs(other.durationMs - t.durationMs) > 2000) continue;
                if (keep == null
                        || keepCompare(other, keep, folderCounts) > 0) {
                    keep = other;
                }
            }
            if (keep != null) {
                Candidate c = new Candidate();
                c.delete = t;
                c.keep = keep;
                c.reason = "Download直下のタグなしコピー";
                out.add(c);
                candidateIds.add(t.id);
            }
        }
        return out;
    }

    /** "12-曲名-_NEW-REMIX_" や "曲名-1" のような名前から曲名部分を取り出す。 */
    static String coreTitle(String title) {
        String t = title == null ? "" : title.trim();
        t = t.replaceFirst("^\\d+[-_ ]", "");
        t = t.replaceFirst("-\\d+$", "");
        return Diagnostics.normalizeTitle(t);
    }

    public static long totalBytes(List<Candidate> candidates) {
        long sum = 0;
        for (Candidate c : candidates) sum += c.delete.sizeBytes;
        return sum;
    }

    public static String formatMb(long bytes) {
        return String.format(Locale.ROOT, "約%.0fMB", bytes / 1000000.0);
    }
}
