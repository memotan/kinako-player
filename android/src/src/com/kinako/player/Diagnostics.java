package com.kinako.player;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 音楽ライブラリ診断の純粋ロジック（Android API に依存しない）。
 * 検出のみで、削除・タグ変更は一切しない。
 */
public final class Diagnostics {
    private Diagnostics() {}

    /** MediaStore から読んだ1曲分の生メタデータ。 */
    public static final class TrackInfo {
        public long id;
        public String title = "";
        public String artist = "";
        public String album = "";
        public long durationMs;
        public String fileName = "";
        public String relativePath = "";
        public long sizeBytes;
        public String mimeType = "";
        public int track;
        public boolean isRingtone;
        public boolean isAlarm;
        public boolean isNotification;
    }

    public static final class Result {
        public int total;
        /** 重複候補グループ（各グループ2曲以上）。 */
        public final List<List<TrackInfo>> duplicateGroups = new ArrayList<>();
        public int duplicateTrackCount;
        public final List<TrackInfo> titleProblems = new ArrayList<>();
        public final List<TrackInfo> unknownArtist = new ArrayList<>();
        public final List<TrackInfo> unknownAlbum = new ArrayList<>();
        public final List<TrackInfo> durationProblems = new ArrayList<>();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** 重複判定用の曲名正規化: NFKC・小文字化・空白と記号の除去。 */
    public static String normalizeTitle(String title) {
        String t = Normalizer.normalize(nz(title), Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) sb.append(c);
        }
        return sb.toString();
    }

    /** 文字化け・無名・空などのタイトル異常か。 */
    public static boolean isTitleProblem(String title) {
        String t = nz(title).trim();
        if (t.isEmpty()) return true;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '�') return true;
            if (Character.isISOControl(c)) return true;
        }
        // 典型的な mojibake（UTF-8 を Latin-1 / Shift_JIS と誤読した形）
        if (t.contains("Ã") || t.contains("Â") || t.contains("â€")) return true;
        if (t.contains("縺") || t.contains("繧") || t.contains("繝")
                || t.contains("譁") || t.contains("邨")) return true;
        String lower = t.toLowerCase(Locale.ROOT);
        if (lower.matches("^(トラック|track|タイトル|title|unknown|不明な曲|no title)"
                + "\\s*#?\\s*\\d*$")) return true;
        if (t.matches("^\\d+$")) return true;
        return false;
    }

    /** アーティスト／アルバムが不明扱いか。 */
    public static boolean isUnknownName(String value) {
        String v = nz(value).trim();
        if (v.isEmpty()) return true;
        String lower = v.toLowerCase(Locale.ROOT);
        return lower.equals("<unknown>")
                || lower.equals("unknown")
                || lower.equals("unknown artist")
                || lower.equals("unknown album")
                || v.equals("不明なアーティスト")
                || v.equals("不明なアルバム")
                || v.contains("�");
    }

    /** 長さ異常か（0、または通常の曲名で10秒未満）。 */
    public static boolean isDurationProblem(TrackInfo t) {
        if (t.isRingtone || t.isAlarm || t.isNotification) return false;
        if (t.durationMs <= 0) return true;
        return t.durationMs < 10000 && !isTitleProblem(t.title);
    }

    public static Result analyze(List<TrackInfo> tracks) {
        Result r = new Result();
        if (tracks == null) return r;
        r.total = tracks.size();

        Map<String, List<TrackInfo>> byTitle = new LinkedHashMap<>();
        for (TrackInfo t : tracks) {
            if (isTitleProblem(t.title)) {
                r.titleProblems.add(t);
            } else {
                String key = normalizeTitle(t.title);
                if (!key.isEmpty() && t.durationMs > 0) {
                    List<TrackInfo> list = byTitle.get(key);
                    if (list == null) {
                        list = new ArrayList<>();
                        byTitle.put(key, list);
                    }
                    list.add(t);
                }
            }
            if (isUnknownName(t.artist)) r.unknownArtist.add(t);
            if (isUnknownName(t.album)) r.unknownAlbum.add(t);
            if (isDurationProblem(t)) r.durationProblems.add(t);
        }

        // 同じ正規化曲名の中で、長さが±2秒以内のものをグループ化する。
        for (List<TrackInfo> same : byTitle.values()) {
            if (same.size() < 2) continue;
            List<TrackInfo> sorted = new ArrayList<>(same);
            Collections.sort(sorted, new Comparator<TrackInfo>() {
                @Override public int compare(TrackInfo a, TrackInfo b) {
                    return Long.compare(a.durationMs, b.durationMs);
                }
            });
            List<TrackInfo> group = new ArrayList<>();
            group.add(sorted.get(0));
            for (int i = 1; i < sorted.size(); i++) {
                TrackInfo prev = group.get(group.size() - 1);
                TrackInfo cur = sorted.get(i);
                if (cur.durationMs - prev.durationMs <= 2000) {
                    group.add(cur);
                } else {
                    if (group.size() >= 2) {
                        r.duplicateGroups.add(group);
                        r.duplicateTrackCount += group.size();
                    }
                    group = new ArrayList<>();
                    group.add(cur);
                }
            }
            if (group.size() >= 2) {
                r.duplicateGroups.add(group);
                r.duplicateTrackCount += group.size();
            }
        }
        return r;
    }

    // ---- 書き出し用 JSON（依存なしの手書き） ----

    private static String esc(String s) {
        String v = nz(s);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private static void trackJson(StringBuilder sb, TrackInfo t) {
        sb.append("{\"id\":").append(t.id);
        sb.append(",\"title\":\"").append(esc(t.title)).append('"');
        sb.append(",\"artist\":\"").append(esc(t.artist)).append('"');
        sb.append(",\"album\":\"").append(esc(t.album)).append('"');
        sb.append(",\"durationMs\":").append(t.durationMs);
        sb.append(",\"fileName\":\"").append(esc(t.fileName)).append('"');
        sb.append(",\"relativePath\":\"").append(esc(t.relativePath)).append('"');
        sb.append(",\"sizeBytes\":").append(t.sizeBytes);
        sb.append(",\"mimeType\":\"").append(esc(t.mimeType)).append('"');
        sb.append(",\"track\":").append(t.track);
        sb.append('}');
    }

    private static void idListJson(StringBuilder sb, List<TrackInfo> list) {
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i).id);
        }
        sb.append(']');
    }

    /** 診断結果と全曲メタデータを1つの JSON 文字列にする。 */
    public static String toJson(List<TrackInfo> tracks, Result r,
                                String generatedAt, String appVersion) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"generatedAt\":\"").append(esc(generatedAt)).append('"');
        sb.append(",\"appVersion\":\"").append(esc(appVersion)).append('"');
        sb.append(",\"total\":").append(r.total);
        sb.append(",\"summary\":{");
        sb.append("\"duplicateGroups\":").append(r.duplicateGroups.size());
        sb.append(",\"duplicateTracks\":").append(r.duplicateTrackCount);
        sb.append(",\"titleProblems\":").append(r.titleProblems.size());
        sb.append(",\"unknownArtist\":").append(r.unknownArtist.size());
        sb.append(",\"unknownAlbum\":").append(r.unknownAlbum.size());
        sb.append(",\"durationProblems\":").append(r.durationProblems.size());
        sb.append('}');
        sb.append(",\"duplicateGroupIds\":[");
        for (int i = 0; i < r.duplicateGroups.size(); i++) {
            if (i > 0) sb.append(',');
            idListJson(sb, r.duplicateGroups.get(i));
        }
        sb.append(']');
        sb.append(",\"titleProblemIds\":");
        idListJson(sb, r.titleProblems);
        sb.append(",\"unknownArtistIds\":");
        idListJson(sb, r.unknownArtist);
        sb.append(",\"unknownAlbumIds\":");
        idListJson(sb, r.unknownAlbum);
        sb.append(",\"durationProblemIds\":");
        idListJson(sb, r.durationProblems);
        sb.append(",\"tracks\":[");
        if (tracks != null) {
            for (int i = 0; i < tracks.size(); i++) {
                if (i > 0) sb.append(',');
                trackJson(sb, tracks.get(i));
            }
        }
        sb.append("]}");
        return sb.toString();
    }
}
