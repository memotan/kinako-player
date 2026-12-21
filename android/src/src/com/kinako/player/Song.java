package com.kinako.player;

import android.content.ContentUris;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONException;
import org.json.JSONObject;

public class Song {
    public long id;
    public String title;
    public String artist;
    public String album;
    public long durationMs;
    public long albumId;
    public int track;
    /** File path from MediaStore DATA column; may be empty. Used as a stable
     *  key for ratings/playlists so they survive MediaStore id changes. */
    public String path = "";

    public Song(long id, String title, String artist, String album,
                long durationMs, long albumId, int track) {
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.durationMs = durationMs;
        this.albumId = albumId;
        this.track = track;
    }

    public Uri uri() {
        return ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("title", title);
            o.put("artist", artist);
            o.put("album", album);
            o.put("durationMs", durationMs);
            o.put("albumId", albumId);
            o.put("track", track);
            o.put("path", path == null ? "" : path);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Song fromJson(JSONObject o) {
        Song song = new Song(
                o.optLong("id"),
                o.optString("title", "不明な曲"),
                o.optString("artist", "不明なアーティスト"),
                o.optString("album", "不明なアルバム"),
                o.optLong("durationMs"),
                o.optLong("albumId"),
                o.optInt("track"));
        song.path = o.optString("path", "");
        return song;
    }

    public static String formatTime(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000;
        long min = totalSec / 60;
        long sec = totalSec % 60;
        return min + ":" + (sec < 10 ? "0" : "") + sec;
    }
}
