package com.kinako.player;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.view.inputmethod.InputMethodManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.SystemClock;
import android.os.IBinder;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int COLOR_BG = Color.parseColor("#10142A");
    private static final int COLOR_SURFACE = Color.parseColor("#1D2444");
    private static final int COLOR_SURFACE2 = Color.parseColor("#252D55");
    private static final int COLOR_BORDER = Color.parseColor("#39406E");
    private static final int COLOR_ROW_CURRENT = Color.parseColor("#26F7A8B8");
    private static final int COLOR_CREAM = Color.parseColor("#FFF3D6");
    private static final int COLOR_MUTED = Color.parseColor("#A8AED0");
    private static final int COLOR_PINK = Color.parseColor("#F7A8B8");
    private static final int COLOR_GOLD = Color.parseColor("#FFD98A");
    private static final int COLOR_GOLD_TINT = Color.parseColor("#33FFD98A");
    private static final int COLOR_DARK_TEXT = Color.parseColor("#3A1622");
    private static final int COLOR_DARK_MUTED = Color.parseColor("#6E7396");
    // Unrated rating stars: barely-there outline (user 2026-12-22:
    // always-on ★ looked cheap; keep them faint and small).
    private static final int COLOR_STAR_OFF = Color.parseColor("#3D4266");

    private static final int SORT_ALBUM = 0;
    private static final int SORT_TITLE = 1;
    private static final int SORT_ARTIST = 2;
    private static final int SORT_RATING = 3;

    private static final int MODE_TRACKS = 0;
    private static final int MODE_ARTISTS = 1;
    private static final int MODE_ALBUMS = 2;
    private static final int MODE_PLAYLISTS = 3;

    private static final int GROUP_SORT_NAME = 0;
    private static final int GROUP_SORT_COUNT = 1;

    /** One artist or album "folder" in the browse list. */
    private static class Group {
        final String name;
        final String artist; // album groups only, else null
        final List<Song> songs = new ArrayList<>();
        int albumCount; // artist groups only

        Group(String name, String artist) {
            this.name = name;
            this.artist = artist;
        }
    }

    /** One stored playlist entry: stable key plus fallback metadata so the
     *  track can be found again even if its MediaStore id changes. */
    private static class PlEntry {
        String key;
        long id;
        String title;
        String artist;
        String album;
    }

    private static class Playlist {
        long id;
        String name;
        /** 自動プレイリスト（レート4以上）。保存されず、編集もできない。 */
        boolean auto;
        final List<PlEntry> entries = new ArrayList<>();
    }

    private MusicService service;
    private boolean bound = false;

    private final List<Song> allSongs = new ArrayList<>();
    private final List<Song> visibleSongs = new ArrayList<>();
    private final List<Group> visibleGroups = new ArrayList<>();
    private final List<Playlist> playlists = new ArrayList<>();
    private final List<Playlist> visiblePlaylists = new ArrayList<>();
    private final Map<String, Integer> ratings = new HashMap<>();
    private int sortMode = SORT_ALBUM;
    private int groupSortMode = GROUP_SORT_NAME;
    private int browseMode = MODE_TRACKS;
    private Group openGroup = null;
    private Playlist openPlaylist = null;
    private String filterText = "";

    private FrameLayout rootView;
    private EditText searchBox;
    private LinearLayout listScreen;
    private LinearLayout settingsScreen;
    private LinearLayout topArea;
    private LinearLayout searchPlayRow;
    private IconView searchShuffleButton;
    private boolean searchShuffleOn = false;
    private boolean searchShuffleTouched = false;
    // 上部エリアの開閉判定。出す方に大きな移動量を要求する
    // ヒステリシス付き（HeaderAutoHide 参照）。閾値は dp() 依存のため
    // buildListScreen で初期化する。
    private HeaderAutoHide headerAutoHide;
    private boolean scrollBaselineValid = false;
    private int lastFirstVisible = 0;
    private int lastFirstTop = 0;
    /** ★4・★5を自動で集めるプレイリスト（playlists には入れない）。 */
    private final Playlist autoPlaylist = makeAutoPlaylist();
    private LinearLayout nowPlayingScreen;
    private SheetLayout sheetLayout;
    private TextView subtitleText;
    private TextView emptyText;
    private ListView listView;
    private SongAdapter adapter;
    private Button sortButton;
    private Button newPlaylistButton;
    private final Button[] tabButtons = new Button[4];
    private LinearLayout groupHeader;
    private TextView groupHeaderTitle;
    private Button groupBackButton;
    private Button groupMenuButton;

    private LinearLayout miniBar;
    private ImageView miniArt;
    private TextView miniTitle;
    private TextView miniArtist;
    private IconView miniPlayButton;

    private TextView npTitle;
    private TextView npArtist;
    private TextView npAlbum;
    private final IconView[] starButtons = new IconView[5];
    private SeekBar seekBar;
    private TextView currentTimeText;
    private TextView durationText;
    private IconView shuffleButton;
    private IconView repeatButton;
    private IconView playButton;
    private boolean userSeeking = false;
    private long lastShownSongId = -1;
    private int lastHighlightedIndex = -2;
    private int lastShownRating = -1;
    private Boolean lastShuffleOn = null;
    private Integer lastRepeatMode = null;

    /** Views on the now-playing sheet that own their touches; a sheet drag
     *  never starts from these. */
    private final List<View> npInteractive = new ArrayList<>();

    private final Handler handler = new Handler();
    private int tickCount = 0;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updatePlayerUi();
            tickCount++;
            if (service != null && service.isPlaying() && tickCount % 10 == 0) {
                service.saveState();
            }
            handler.postDelayed(this, 500);
        }
    };

    private final Map<Long, Bitmap> artCache = new HashMap<>();
    private final ExecutorService artExecutor = Executors.newFixedThreadPool(2);

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((MusicService.LocalBinder) binder).getService();
            bound = true;
            service.setListener(() -> runOnUiThread(MainActivity.this::updatePlayerUi));
            updatePlayerUi();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            service = null;
        }
    };

    /** Save any uncaught exception so the next launch can show it.
     *  Playback/service state is untouched: we only write one preference,
     *  then hand over to the previous (system) handler as usual. */
    private void installCrashCapture() {
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter buffer = new StringWriter();
                error.printStackTrace(new PrintWriter(buffer));
                String trace = buffer.toString();
                if (trace.length() > 8000) trace = trace.substring(0, 8000);
                // commit(), not apply(): the process is about to die.
                getSharedPreferences("crash", MODE_PRIVATE).edit()
                        .putString("last_trace", trace)
                        .commit();
            } catch (Throwable ignored) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, error);
            } else {
                System.exit(1);
            }
        });
    }

    private void showSavedCrashIfAny() {
        final SharedPreferences prefs =
                getSharedPreferences("crash", MODE_PRIVATE);
        final String trace = prefs.getString("last_trace", null);
        if (trace == null || trace.isEmpty()) return;
        rootView.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            TextView text = makeText(trace, 12, COLOR_CREAM, false, false);
            text.setTextIsSelectable(true);
            int pad = dp(20);
            text.setPadding(pad, dp(12), pad, dp(12));
            ScrollView scroll = new ScrollView(this);
            scroll.addView(text);
            new AlertDialog.Builder(this)
                    .setTitle("前回、アプリが落ちました")
                    .setView(scroll)
                    .setPositiveButton("閉じる", null)
                    .show();
            prefs.edit().remove("last_trace").commit();
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashCapture();
        loadLibrary();
        buildUi();
        showSavedCrashIfAny();
        Intent intent = new Intent(this, MusicService.class);
        startService(intent);
        bindService(intent, connection, Context.BIND_AUTO_CREATE);
        requestPermissionsIfNeeded();
        UpdateChecker.checkOnLaunch(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        UpdateChecker.onResume(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        handler.post(ticker);
    }

    @Override
    protected void onStop() {
        handler.removeCallbacks(ticker);
        if (service != null) service.saveState();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (service != null) service.setListener(null);
        if (bound) {
            unbindService(connection);
            bound = false;
        }
        artExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (settingsScreen != null
                && settingsScreen.getVisibility() == View.VISIBLE) {
            closeSettings();
        } else if (nowPlayingScreen.getVisibility() == View.VISIBLE) {
            hideSheetAnimated();
        } else if (openPlaylist != null) {
            closePlaylist();
        } else if (openGroup != null) {
            closeGroup();
        } else {
            super.onBackPressed();
        }
    }

    private boolean showingGroups() {
        return (browseMode == MODE_ARTISTS || browseMode == MODE_ALBUMS)
                && openGroup == null;
    }

    private boolean showingPlaylists() {
        return browseMode == MODE_PLAYLISTS && openPlaylist == null;
    }

    private static Playlist makeAutoPlaylist() {
        Playlist playlist = new Playlist();
        playlist.id = -1001;
        playlist.name = "レート4以上";
        playlist.auto = true;
        return playlist;
    }

    private void closeGroup() {
        openGroup = null;
        showTopArea();
        applyFilterAndSort();
        listView.setSelection(0);
    }

    private void closePlaylist() {
        openPlaylist = null;
        showTopArea();
        applyFilterAndSort();
        listView.setSelection(0);
    }

    // ---- permissions & library ----

    private void requestPermissionsIfNeeded() {
        List<String> needed = new ArrayList<>();
        String audioPermission = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(audioPermission) != PackageManager.PERMISSION_GRANTED) {
            needed.add(audioPermission);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (needed.isEmpty()) {
            loadSongs();
        } else {
            requestPermissions(needed.toArray(new String[0]), 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        String audioPermission = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED) {
            loadSongs();
        } else {
            subtitleText.setText("曲を読む許可が必要です");
            emptyText.setText("設定から「音楽とオーディオ」の許可をオンにすると、\nスマホの中の曲がここに出てきます");
            emptyText.setVisibility(View.VISIBLE);
        }
    }

    private void loadSongs() {
        subtitleText.setText("曲を探しています…");
        new Thread(() -> {
            List<Song> songs = querySongs();
            runOnUiThread(() -> {
                allSongs.clear();
                allSongs.addAll(songs);
                applyFilterAndSort();
                updatePlayerUi();
            });
        }).start();
    }

    private List<Song> querySongs() {
        List<Song> result = new ArrayList<>();
        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.TRACK,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DATA
        };
        String selection = MediaStore.Audio.Media.DURATION + " > 0"
                + " AND " + MediaStore.Audio.Media.IS_RINGTONE + " = 0"
                + " AND " + MediaStore.Audio.Media.IS_ALARM + " = 0"
                + " AND " + MediaStore.Audio.Media.IS_NOTIFICATION + " = 0";
        String sortOrder = MediaStore.Audio.Media.ALBUM + " COLLATE NOCASE, "
                + MediaStore.Audio.Media.TRACK + ", "
                + MediaStore.Audio.Media.TITLE + " COLLATE NOCASE";
        try (Cursor cursor = getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection, selection, null, sortOrder)) {
            if (cursor == null) return result;
            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
            int titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
            int artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
            int albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM);
            int durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
            int albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID);
            int trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK);
            int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
            int dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
            while (cursor.moveToNext()) {
                String displayName = cursor.getString(nameCol);
                String title = cleanTitle(cursor.getString(titleCol), displayName);
                String artist = cleanName(cursor.getString(artistCol), "不明なアーティスト");
                String album = cleanName(cursor.getString(albumCol), "不明なアルバム");
                Song song = new Song(
                        cursor.getLong(idCol), title, artist, album,
                        cursor.getLong(durationCol), cursor.getLong(albumIdCol),
                        cursor.getInt(trackCol));
                if (dataCol >= 0) {
                    String path = cursor.getString(dataCol);
                    song.path = path == null ? "" : path;
                }
                result.add(song);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    static String cleanTitle(String title, String displayName) {
        String fallback = displayName == null ? "不明な曲" : stripExtension(displayName);
        if (title == null) return fallback;
        String t = title.trim();
        if (t.isEmpty()) return fallback;
        if (t.contains("�")) return fallback;
        String lower = t.toLowerCase(Locale.ROOT);
        if (lower.matches("^(トラック|track)\\s*#?\\d+$")) return fallback;
        if (t.matches("^\\d+$")) return fallback;
        return t;
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0) return name.substring(0, dot);
        return name;
    }

    private static String cleanName(String value, String fallback) {
        if (value == null) return fallback;
        String v = value.trim();
        if (v.isEmpty() || v.equals("<unknown>") || v.contains("�")) return fallback;
        return v;
    }

    // ---- 診断（検出のみ。削除・タグ変更はしない） ----

    private void runDiagnostics() {
        Toast.makeText(this, "診断しています…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            List<Diagnostics.TrackInfo> tracks = queryAllTracksForDiagnostics();
            Diagnostics.Result result = Diagnostics.analyze(tracks);
            runOnUiThread(() -> showDiagnosticsDialog(tracks, result));
        }).start();
    }

    /** 診断用に生メタデータを全曲読む（長さ0も含める）。 */
    private List<Diagnostics.TrackInfo> queryAllTracksForDiagnostics() {
        List<Diagnostics.TrackInfo> result = new ArrayList<>();
        String[] projection = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.TRACK,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.RELATIVE_PATH,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.IS_RINGTONE,
                MediaStore.Audio.Media.IS_ALARM,
                MediaStore.Audio.Media.IS_NOTIFICATION
        };
        try (Cursor cursor = getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection, null, null,
                MediaStore.Audio.Media.TITLE + " COLLATE NOCASE")) {
            if (cursor == null) return result;
            int idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
            int titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
            int artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
            int albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM);
            int durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
            int trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK);
            int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME);
            int pathCol = cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH);
            int sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE);
            int mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE);
            int ringCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_RINGTONE);
            int alarmCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_ALARM);
            int notifCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_NOTIFICATION);
            while (cursor.moveToNext()) {
                Diagnostics.TrackInfo t = new Diagnostics.TrackInfo();
                t.id = cursor.getLong(idCol);
                t.title = nullToEmpty(cursor.getString(titleCol));
                t.artist = nullToEmpty(cursor.getString(artistCol));
                t.album = nullToEmpty(cursor.getString(albumCol));
                t.durationMs = cursor.getLong(durationCol);
                t.track = cursor.getInt(trackCol);
                t.fileName = nullToEmpty(cursor.getString(nameCol));
                if (pathCol >= 0) t.relativePath = nullToEmpty(cursor.getString(pathCol));
                if (sizeCol >= 0) t.sizeBytes = cursor.getLong(sizeCol);
                if (mimeCol >= 0) t.mimeType = nullToEmpty(cursor.getString(mimeCol));
                if (ringCol >= 0) t.isRingtone = cursor.getInt(ringCol) != 0;
                if (alarmCol >= 0) t.isAlarm = cursor.getInt(alarmCol) != 0;
                if (notifCol >= 0) t.isNotification = cursor.getInt(notifCol) != 0;
                result.add(t);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String diagLine(Diagnostics.TrackInfo t) {
        String title = t.title.trim().isEmpty() ? "（曲名なし）" : t.title.trim();
        return "・" + title + " / " + t.artist.trim() + " / " + t.album.trim()
                + "（" + Song.formatTime(Math.max(0, t.durationMs)) + "）"
                + "\n　" + t.relativePath + t.fileName;
    }

    private void appendDiagSection(StringBuilder sb, String heading,
                                   List<Diagnostics.TrackInfo> list) {
        sb.append("\n\n【").append(heading).append("】")
                .append(list.size()).append("曲");
        int shown = Math.min(list.size(), 100);
        for (int i = 0; i < shown; i++) {
            sb.append('\n').append(diagLine(list.get(i)));
        }
        if (list.size() > shown) {
            sb.append("\n…ほか").append(list.size() - shown)
                    .append("曲（全部は書き出しファイルに入っています）");
        }
    }

    private void showDiagnosticsDialog(List<Diagnostics.TrackInfo> tracks,
                                       Diagnostics.Result result) {
        StringBuilder sb = new StringBuilder();
        sb.append("全").append(result.total).append("曲を調べました。")
                .append("\n重複候補: ").append(result.duplicateGroups.size())
                .append("組（").append(result.duplicateTrackCount).append("曲）")
                .append("\n曲名がおかしい: ").append(result.titleProblems.size()).append("曲")
                .append("\nアーティスト不明: ").append(result.unknownArtist.size()).append("曲")
                .append("\nアルバム不明: ").append(result.unknownAlbum.size()).append("曲")
                .append("\n長さがおかしい: ").append(result.durationProblems.size()).append("曲")
                .append("\n\nこれは調べるだけです。曲を消したり書き換えたりはしません。")
                .append("\n全ファイルアクセス: ")
                .append(hasAllFilesAccess() ? "許可済み"
                        : "未許可（「重複を整理」から許可できます）");

        sb.append("\n\n【重複候補】").append(result.duplicateGroups.size()).append("組");
        int shownGroups = Math.min(result.duplicateGroups.size(), 50);
        for (int i = 0; i < shownGroups; i++) {
            sb.append("\n― ").append(i + 1).append("組目");
            for (Diagnostics.TrackInfo t : result.duplicateGroups.get(i)) {
                sb.append('\n').append(diagLine(t));
            }
        }
        if (result.duplicateGroups.size() > shownGroups) {
            sb.append("\n…ほか").append(result.duplicateGroups.size() - shownGroups)
                    .append("組（全部は書き出しファイルに入っています）");
        }
        appendDiagSection(sb, "曲名がおかしい", result.titleProblems);
        appendDiagSection(sb, "アーティスト不明", result.unknownArtist);
        appendDiagSection(sb, "アルバム不明", result.unknownAlbum);
        appendDiagSection(sb, "長さがおかしい", result.durationProblems);

        TextView text = makeText(sb.toString(), 14, COLOR_CREAM, false, false);
        text.setTextIsSelectable(true);
        text.setPadding(dp(20), dp(16), dp(20), dp(16));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);

        new AlertDialog.Builder(this)
                .setTitle("診断結果")
                .setView(scroll)
                .setPositiveButton("書き出して共有",
                        (dialog, which) -> shareDiagnostics(tracks, result))
                .setNeutralButton("重複を整理",
                        (dialog, which) -> showDedupDialog(tracks))
                .setNegativeButton("閉じる", null)
                .show();
    }

    // ---- 重複整理（候補を一覧で確認してから削除。全ファイルアクセス許可があれば直接、なければシステム確認で） ----

    private static final int REQUEST_DELETE_DUPLICATES = 42;
    private int pendingDeleteCount;


    /** 全ファイルアクセス（MANAGE_EXTERNAL_STORAGE）が許可されているか。 */
    private boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT >= 30
                && Environment.isExternalStorageManager();
    }

    /** 全ファイルアクセスの許可設定画面を開く。 */
    private void openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(this, "このAndroidのバージョンでは対応していません",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(
                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception e2) {
                Toast.makeText(this, "設定画面を開けませんでした",
                        Toast.LENGTH_LONG).show();
            }
        }
        Toast.makeText(this,
                "許可したら、戻って「診断」→「重複を整理」を開き直してください",
                Toast.LENGTH_LONG).show();
    }

    private static final String ALL_FILES_ACCESS_NOTE =
            "全ファイルアクセスを許可すると、Androidの確認画面なしで"
            + "直接削除できます（将来のタグ直しにも使います）。"
            + "消すのは一覧で確認してボタンを押した時だけです。";

    private void showDedupDialog(List<Diagnostics.TrackInfo> tracks) {
        Toast.makeText(this, "重複を調べています…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            List<Dedup.Candidate> candidates = Dedup.findCandidates(tracks);
            runOnUiThread(() -> showDedupList(candidates));
        }).start();
    }

    private void showDedupList(List<Dedup.Candidate> candidates) {
        if (candidates.isEmpty()) {
            AlertDialog.Builder builder = new AlertDialog.Builder(this)
                    .setTitle("重複を整理")
                    .setMessage("消してよい重複は見つかりませんでした。"
                            + (hasAllFilesAccess() ? ""
                                    : "\n\n" + ALL_FILES_ACCESS_NOTE))
                    .setPositiveButton("閉じる", null);
            if (!hasAllFilesAccess()) {
                builder.setNeutralButton("全ファイルアクセスを許可する",
                        (dialog, which) -> openAllFilesAccessSettings());
            }
            builder.show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("消す候補は ").append(candidates.size()).append("曲（")
                .append(Dedup.formatMb(Dedup.totalBytes(candidates)))
                .append("）です。\n");
        sb.append("同じ曲のもう一方は残ります。別アルバムに入っている曲や、"
                + "通知音・着信音は消しません。\n");
        sb.append("\n削除は取り消せません。一覧を確認してから進んでください。\n");
        sb.append(hasAllFilesAccess()
                ? "全ファイルアクセス許可済み: Androidの確認画面なしで直接削除します。\n"
                : ALL_FILES_ACCESS_NOTE + "\n");
        for (Dedup.Candidate c : candidates) {
            sb.append("\n・").append(c.delete.title.trim())
                    .append("（").append(c.reason).append("）");
            sb.append("\n　消す: ").append(c.delete.relativePath)
                    .append(c.delete.fileName);
            sb.append("\n　残す: ").append(c.keep.relativePath)
                    .append(c.keep.fileName);
        }
        TextView text = makeText(sb.toString(), 14, COLOR_CREAM, false, false);
        text.setTextIsSelectable(true);
        text.setPadding(dp(20), dp(16), dp(20), dp(16));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(text);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("重複を整理")
                .setView(scroll)
                .setPositiveButton(candidates.size() + "曲を削除する",
                        (dialog, which) -> requestDeleteDuplicates(candidates))
                .setNegativeButton("やめる", null);
        if (!hasAllFilesAccess()) {
            builder.setNeutralButton("全ファイルアクセスを許可する",
                    (dialog, which) -> openAllFilesAccessSettings());
        }
        builder.show();
    }

    private void requestDeleteDuplicates(List<Dedup.Candidate> candidates) {
        if (hasAllFilesAccess()) {
            directDeleteDuplicates(candidates);
            return;
        }
        if (Build.VERSION.SDK_INT < 30) {
            new AlertDialog.Builder(this)
                    .setTitle("重複を整理")
                    .setMessage("このAndroidのバージョンでは、アプリからの"
                            + "まとめて削除に対応していません。")
                    .setPositiveButton("閉じる", null)
                    .show();
            return;
        }
        List<Uri> uris = new ArrayList<>();
        for (Dedup.Candidate c : candidates) {
            uris.add(ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.delete.id));
        }
        pendingDeleteCount = uris.size();
        try {
            android.app.PendingIntent pending = MediaStore.createDeleteRequest(
                    getContentResolver(), uris);
            startIntentSenderForResult(pending.getIntentSender(),
                    REQUEST_DELETE_DUPLICATES, null, 0, 0, 0);
        } catch (Exception e) {
            pendingDeleteCount = 0;
            Toast.makeText(this, "削除の確認画面を開けませんでした",
                    Toast.LENGTH_LONG).show();
        }
    }


    /** 全ファイルアクセス許可あり: ファイルと MediaStore 行を直接削除する。 */
    private void directDeleteDuplicates(List<Dedup.Candidate> candidates) {
        Toast.makeText(this, "削除しています…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            int deleted = 0;
            int failed = 0;
            File root = Environment.getExternalStorageDirectory();
            String rootPath;
            try {
                rootPath = root.getCanonicalPath();
            } catch (Exception e) {
                rootPath = root.getAbsolutePath();
            }
            for (Dedup.Candidate c : candidates) {
                boolean ok = false;
                try {
                    String rel = c.delete.relativePath + c.delete.fileName;
                    File file = new File(root, rel);
                    String canonical = file.getCanonicalPath();
                    if (canonical.startsWith(rootPath + File.separator)) {
                        boolean fileGone = !file.exists() || file.delete();
                        Uri uri = ContentUris.withAppendedId(
                                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                                c.delete.id);
                        try {
                            getContentResolver().delete(uri, null, null);
                        } catch (Exception ignored) {
                        }
                        ok = fileGone && !file.exists();
                    }
                } catch (Exception ignored) {
                }
                if (ok) deleted++;
                else failed++;
            }
            final int deletedCount = deleted;
            final int failedCount = failed;
            runOnUiThread(() -> {
                Toast.makeText(this, deletedCount + "曲を削除しました"
                        + (failedCount > 0
                                ? "（" + failedCount + "曲は削除できませんでした）"
                                : ""),
                        Toast.LENGTH_LONG).show();
                loadSongs();
            });
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_DELETE_DUPLICATES) return;
        int count = pendingDeleteCount;
        pendingDeleteCount = 0;
        if (resultCode == RESULT_OK) {
            Toast.makeText(this, count + "曲を削除しました",
                    Toast.LENGTH_LONG).show();
            loadSongs();
        } else {
            Toast.makeText(this, "削除をやめました", Toast.LENGTH_LONG).show();
        }
    }

    /** 診断結果と全曲メタデータを JSON ファイルにして共有シートを開く。 */
    private void shareDiagnostics(List<Diagnostics.TrackInfo> tracks,
                                  Diagnostics.Result result) {
        new Thread(() -> {
            try {
                String generatedAt = new SimpleDateFormat(
                        "yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT).format(new Date());
                String json = Diagnostics.toJson(
                        tracks, result, generatedAt, appVersionName());
                File file = new File(getCacheDir(), ShareFileProvider.FILE_NAME);
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                }
                Uri uri = new Uri.Builder()
                        .scheme("content")
                        .authority(ShareFileProvider.AUTHORITY)
                        .appendPath(ShareFileProvider.FILE_NAME)
                        .build();
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                intent.putExtra(Intent.EXTRA_SUBJECT, "きなこプレイヤー 診断結果");
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> startActivity(
                        Intent.createChooser(intent, "診断結果を送る")));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "書き出しに失敗しました", Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private boolean matches(Song song, String query) {
        return query.isEmpty()
                || song.title.toLowerCase(Locale.ROOT).contains(query)
                || song.artist.toLowerCase(Locale.ROOT).contains(query)
                || song.album.toLowerCase(Locale.ROOT).contains(query);
    }

    private static final Comparator<Song> TRACK_ORDER = Comparator
            .comparingInt((Song s) -> s.track <= 0 ? Integer.MAX_VALUE : s.track)
            .thenComparing(s -> s.title.toLowerCase(Locale.ROOT));

    private List<Group> buildGroups() {
        return buildGroupsForMode(browseMode);
    }

    private List<Group> buildGroupsForMode(int mode) {
        Map<String, Group> byKey = new HashMap<>();
        List<Group> groups = new ArrayList<>();
        for (Song song : allSongs) {
            String key;
            Group group;
            if (mode == MODE_ARTISTS) {
                key = "artist:" + song.artist.toLowerCase(Locale.ROOT);
                group = byKey.get(key);
                if (group == null) {
                    group = new Group(song.artist, null);
                    byKey.put(key, group);
                    groups.add(group);
                }
            } else {
                boolean unknownAlbum = song.album.equals("不明なアルバム");
                key = AlbumActions.albumKey(song.album, song.albumId);
                group = byKey.get(key);
                if (group == null) {
                    group = new Group(song.album,
                            unknownAlbum ? "" : song.artist);
                    byKey.put(key, group);
                    groups.add(group);
                }
            }
            group.songs.add(song);
        }
        for (Group group : groups) {
            if (mode == MODE_ARTISTS) {
                Collections.sort(group.songs, Comparator
                        .comparing((Song s) -> s.album.toLowerCase(Locale.ROOT))
                        .thenComparing(TRACK_ORDER));
                java.util.Set<String> albums = new java.util.HashSet<>();
                for (Song s : group.songs) albums.add(s.album.toLowerCase(Locale.ROOT));
                group.albumCount = albums.size();
            } else {
                Collections.sort(group.songs, TRACK_ORDER);
            }
        }
        return groups;
    }

    private void applyFilterAndSort() {
        String query = filterText.trim().toLowerCase(Locale.ROOT);
        visibleSongs.clear();
        visibleGroups.clear();
        visiblePlaylists.clear();
        int missingInPlaylist = 0;

        if (openPlaylist != null) {
            List<Song> resolved = resolvePlaylist(openPlaylist);
            missingInPlaylist = openPlaylist.auto ? 0
                    : openPlaylist.entries.size() - resolved.size();
            for (Song song : resolved) {
                if (matches(song, query)) visibleSongs.add(song);
            }
            subtitleText.setText(openPlaylist.name + " ・ " + visibleSongs.size() + "曲"
                    + (missingInPlaylist > 0
                        ? "（見つからない曲 " + missingInPlaylist + "曲）" : ""));
        } else if (openGroup != null) {
            for (Song song : openGroup.songs) {
                if (matches(song, query)) visibleSongs.add(song);
            }
            subtitleText.setText(openGroup.name + " ・ " + visibleSongs.size() + "曲");
        } else if (browseMode == MODE_TRACKS) {
            for (Song song : allSongs) {
                if (matches(song, query)) visibleSongs.add(song);
            }
            Comparator<Song> comparator;
            if (sortMode == SORT_TITLE) {
                comparator = Comparator.comparing(
                        (Song s) -> s.title.toLowerCase(Locale.ROOT));
            } else if (sortMode == SORT_ARTIST) {
                comparator = Comparator
                        .comparing((Song s) -> s.artist.toLowerCase(Locale.ROOT))
                        .thenComparing(s -> s.album.toLowerCase(Locale.ROOT))
                        .thenComparing(TRACK_ORDER);
            } else if (sortMode == SORT_RATING) {
                // Highest rated first; unrated (0) last.
                comparator = Comparator
                        .comparingInt((Song s) -> -ratingOf(s))
                        .thenComparing(s -> s.artist.toLowerCase(Locale.ROOT))
                        .thenComparing(s -> s.album.toLowerCase(Locale.ROOT))
                        .thenComparing(TRACK_ORDER);
            } else {
                comparator = Comparator
                        .comparing((Song s) -> s.album.toLowerCase(Locale.ROOT))
                        .thenComparing(TRACK_ORDER);
            }
            Collections.sort(visibleSongs, comparator);
            subtitleText.setText("曲一覧 ・ " + visibleSongs.size() + "曲");
        } else if (browseMode == MODE_PLAYLISTS) {
            playlistCountCache.clear();
            playlistCountCache.put(autoPlaylist.id,
                    resolvePlaylist(autoPlaylist).size());
            for (Playlist playlist : playlists) {
                playlistCountCache.put(playlist.id,
                        resolvePlaylist(playlist).size());
            }
            List<Playlist> allPlaylists = new ArrayList<>();
            allPlaylists.add(autoPlaylist);
            allPlaylists.addAll(playlists);
            for (Playlist playlist : allPlaylists) {
                if (query.isEmpty()
                        || (playlist.name != null && playlist.name
                                .toLowerCase(Locale.ROOT).contains(query))) {
                    visiblePlaylists.add(playlist);
                    continue;
                }
                for (Song song : resolvePlaylist(playlist)) {
                    if (matches(song, query)) {
                        visiblePlaylists.add(playlist);
                        break;
                    }
                }
            }
            subtitleText.setText("プレイリスト ・ " + visiblePlaylists.size() + "件");
        } else {
            for (Group group : buildGroups()) {
                if (query.isEmpty()
                        || group.name.toLowerCase(Locale.ROOT).contains(query)
                        || (group.artist != null
                            && group.artist.toLowerCase(Locale.ROOT).contains(query))) {
                    visibleGroups.add(group);
                    continue;
                }
                for (Song song : group.songs) {
                    if (matches(song, query)) {
                        visibleGroups.add(group);
                        break;
                    }
                }
            }
            if (groupSortMode == GROUP_SORT_COUNT) {
                Collections.sort(visibleGroups, Comparator
                        .comparingInt((Group g) -> -g.songs.size())
                        .thenComparing(g -> g.name.toLowerCase(Locale.ROOT)));
            } else {
                Collections.sort(visibleGroups, Comparator
                        .comparing((Group g) -> g.name.toLowerCase(Locale.ROOT)));
            }
            subtitleText.setText((browseMode == MODE_ARTISTS
                    ? "アーティスト ・ " : "アルバム ・ ")
                    + visibleGroups.size() + "件");
        }

        boolean empty;
        if (showingGroups()) empty = visibleGroups.isEmpty();
        else if (showingPlaylists()) empty = visiblePlaylists.isEmpty();
        else empty = visibleSongs.isEmpty();
        emptyText.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            if (!query.isEmpty()) {
                emptyText.setText("見つかりませんでした");
            } else if (showingPlaylists()) {
                emptyText.setText("プレイリストはまだありません\n"
                        + "「＋ 新しいプレイリスト」から作れます");
            } else if (openPlaylist != null && openPlaylist.auto) {
                emptyText.setText("レート4以上の曲はまだありません\n"
                        + "曲に★4か★5を付けるとここに集まります");
            } else if (openPlaylist != null) {
                emptyText.setText(openPlaylist.entries.isEmpty()
                        ? "曲はまだありません\n曲を長押しすると追加できます"
                        : "見つかる曲がありませんでした");
            } else if (allSongs.isEmpty()) {
                emptyText.setText("曲が見つかりませんでした");
            } else {
                emptyText.setText("見つかりませんでした");
            }
        }
        updateBrowseChrome();
        lastHighlightedIndex = -2;
        adapter.notifyDataSetChanged();
    }

    private void updateBrowseChrome() {
        String[] labels = {"曲", "アーティスト", "アルバム", "プレイリスト"};
        for (int i = 0; i < tabButtons.length; i++) {
            if (tabButtons[i] == null) continue;
            boolean selected = browseMode == i;
            tabButtons[i].setText(labels[i]);
            tabButtons[i].setTextColor(selected ? COLOR_DARK_TEXT : COLOR_CREAM);
            tabButtons[i].setBackground(selected
                    ? roundedRect(COLOR_PINK, 999)
                    : roundedRectBorder(COLOR_SURFACE, 999, COLOR_BORDER));
        }
        if (groupHeader != null) {
            boolean inFolder = openGroup != null || openPlaylist != null;
            groupHeader.setVisibility(inFolder ? View.VISIBLE : View.GONE);
            if (openPlaylist != null) {
                groupBackButton.setText("‹ プレイリスト");
                groupHeaderTitle.setText(openPlaylist.name);
                groupMenuButton.setVisibility(openPlaylist.auto
                        ? View.GONE : View.VISIBLE);
            } else if (openGroup != null) {
                groupBackButton.setText(browseMode == MODE_ARTISTS
                        ? "‹ アーティスト" : "‹ アルバム");
                groupHeaderTitle.setText(openGroup.name);
                groupMenuButton.setVisibility(View.VISIBLE);
            }
        }
        if (sortButton != null) {
            boolean inFolder = openGroup != null || openPlaylist != null;
            sortButton.setVisibility(
                    !inFolder && browseMode != MODE_PLAYLISTS
                            ? View.VISIBLE : View.GONE);
            if (browseMode == MODE_TRACKS) {
                sortButton.setText(sortMode == SORT_ALBUM ? "並び: アルバム順"
                        : sortMode == SORT_TITLE ? "並び: 曲名順"
                        : sortMode == SORT_ARTIST ? "並び: アーティスト順"
                        : "並び: レート順");
            } else {
                sortButton.setText(groupSortMode == GROUP_SORT_NAME
                        ? "並び: 名前順" : "並び: 曲数順");
            }
        }
        if (newPlaylistButton != null) {
            newPlaylistButton.setVisibility(showingPlaylists()
                    ? View.VISIBLE : View.GONE);
        }
        if (searchPlayRow != null) {
            boolean searching = !filterText.trim().isEmpty()
                    && !showingGroups() && !showingPlaylists()
                    && !visibleSongs.isEmpty();
            searchPlayRow.setVisibility(searching ? View.VISIBLE : View.GONE);
            if (searching && !searchShuffleTouched && service != null) {
                searchShuffleOn = service.isShuffle();
            }
            styleSearchShuffle();
        }
    }

    /** 検索結果をそのまま再生キューにする。シャッフルがオフなら
     *  先頭から表示順、オンならランダムな曲から開始して以降シャッフル。 */
    private void playSearchResults() {
        if (service == null) return;
        SearchQueue.Plan plan = SearchQueue.plan(
                visibleSongs, searchShuffleOn, new java.util.Random());
        if (plan == null) return;
        hideKeyboardAndClearSearchFocus();
        service.setShuffle(plan.shuffle);
        service.playQueue(plan.queue, plan.startIndex);
        updatePlayerUi();
    }

    private void styleSearchShuffle() {
        if (searchShuffleButton == null) return;
        searchShuffleButton.setIconColor(
                searchShuffleOn ? COLOR_GOLD : COLOR_DARK_MUTED,
                searchShuffleOn);
        searchShuffleButton.setContentDescription(
                searchShuffleOn ? "シャッフル オン" : "シャッフル オフ");
    }

    // ---- スクロールで上部エリアを隠す ----
    //
    // 上部エリアは一覧の上に重ねたオーバーレイで、開閉は
    // translationY のスライドだけ。一覧側のレイアウトは一切変えないので、
    // スクロール位置が跳んだり行が重なったりしない（v0.3.12 では
    // 高さアニメーションで一覧が毎フレーム再レイアウトされ、行の重なりと
    // 開閉の繰り返しが起きた）。

    /** 上部エリア（タイトル〜検索〜タブ等）を表示に戻す。 */
    private void showTopArea() {
        if (headerAutoHide != null) {
            headerAutoHide.forceShow(SystemClock.uptimeMillis());
        }
        // 一覧の位置が飛ぶ操作（タブ切替・フォルダ開閉・検索入力）の
        // 直後は、移動量の基準を取り直してから判定する。
        scrollBaselineValid = false;
        applyTopAreaHidden(false);
    }

    private void applyTopAreaHidden(boolean hide) {
        if (topArea == null) return;
        topArea.animate().cancel();
        if (!hide) {
            topArea.setVisibility(View.VISIBLE);
            topArea.animate().translationY(0f).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator()).start();
            return;
        }
        int height = topArea.getHeight();
        if (height <= 0) {
            topArea.setVisibility(View.GONE);
            return;
        }
        topArea.animate().translationY(-height).setDuration(180)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    // 途中で表示に戻されていたら消さない。
                    if (headerAutoHide != null && headerAutoHide.isHidden()) {
                        topArea.setVisibility(View.GONE);
                    }
                }).start();
    }

    private void installTopAreaAutoHide() {
        // 隠す: 下方向 96dp / 出す: 上方向 260dp。出す方をずっと大きくし、
        // 一度隠れたら少し戻しただけでは再表示しない。
        headerAutoHide = new HeaderAutoHide(dp(96), dp(260), 350);
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {}

            @Override
            public void onScroll(AbsListView view, int firstVisible,
                                 int visibleCount, int totalCount) {
                View first = view.getChildAt(0);
                if (first == null) return;
                int firstTop = first.getTop();
                int paddingTop = view.getPaddingTop();
                boolean atTop = firstVisible == 0
                        && firstTop >= paddingTop - dp(2);
                if (!scrollBaselineValid) {
                    lastFirstVisible = firstVisible;
                    lastFirstTop = firstTop;
                    scrollBaselineValid = true;
                    return;
                }
                // 行の高さ＋区切りを1行分の移動量として、実際の
                // スクロール量を近似する（v0.3.12 は行が変わるだけで
                // ±72dp と数え、閾値 40dp を一瞬で超えて反転していた）。
                int rowPitch = first.getHeight() + listView.getDividerHeight();
                if (rowPitch <= 0) rowPitch = dp(78);
                float delta = (firstVisible - lastFirstVisible) * rowPitch
                        + (lastFirstTop - firstTop);
                lastFirstVisible = firstVisible;
                lastFirstTop = firstTop;
                float scrollOffset = firstVisible * rowPitch
                        + (paddingTop - firstTop);
                boolean suppressHide = searchBox != null
                        && searchBox.hasFocus();
                HeaderAutoHide.Action action = headerAutoHide.onScroll(
                        delta, atTop, scrollOffset > dp(120), suppressHide,
                        SystemClock.uptimeMillis());
                if (action == HeaderAutoHide.Action.HIDE) {
                    applyTopAreaHidden(true);
                } else if (action == HeaderAutoHide.Action.SHOW) {
                    applyTopAreaHidden(false);
                }
            }
        });
    }

    // ---- 設定画面 ----

    private LinearLayout buildSettingsScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackground(nightSkyBackground());
        screen.setClickable(true);
        screen.setPadding(dp(20), dp(24), dp(20), dp(20));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        Button backButton = makePillButton("‹ 戻る");
        backButton.setOnClickListener(v -> closeSettings());
        topRow.addView(backButton);
        TextView title = makeText("設定", 24, COLOR_CREAM, true, true);
        title.setPadding(dp(14), 0, 0, 0);
        topRow.addView(title);
        screen.addView(topRow);

        Button refreshButton = makePillButton("再読み込み");
        refreshButton.setTextSize(16);
        refreshButton.setPadding(dp(16), dp(14), dp(16), dp(14));
        refreshButton.setOnClickListener(v -> {
            closeSettings();
            loadSongs();
        });
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        refreshParams.topMargin = dp(28);
        refreshButton.setLayoutParams(refreshParams);
        screen.addView(refreshButton);
        TextView refreshNote = makeText("曲の一覧を読み直します", 13,
                COLOR_MUTED, false, false);
        refreshNote.setPadding(dp(8), dp(6), dp(8), 0);
        screen.addView(refreshNote);

        Button diagnosticsButton = makePillButton("診断");
        diagnosticsButton.setTextSize(16);
        diagnosticsButton.setPadding(dp(16), dp(14), dp(16), dp(14));
        diagnosticsButton.setOnClickListener(v -> {
            closeSettings();
            runDiagnostics();
        });
        LinearLayout.LayoutParams diagParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        diagParams.topMargin = dp(20);
        diagnosticsButton.setLayoutParams(diagParams);
        screen.addView(diagnosticsButton);
        TextView diagNote = makeText("重複やタグの問題を調べます", 13,
                COLOR_MUTED, false, false);
        diagNote.setPadding(dp(8), dp(6), dp(8), 0);
        screen.addView(diagNote);

        TextView versionText = makeText("きなこプレイヤー v" + appVersionName(),
                13, COLOR_MUTED, false, false);
        LinearLayout.LayoutParams versionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        versionParams.topMargin = dp(36);
        versionText.setLayoutParams(versionParams);
        screen.addView(versionText);
        return screen;
    }

    private void openSettings() {
        hideKeyboardAndClearSearchFocus();
        if (settingsScreen != null) settingsScreen.setVisibility(View.VISIBLE);
    }

    private void closeSettings() {
        if (settingsScreen != null) settingsScreen.setVisibility(View.GONE);
    }

    // ---- ratings & playlists: storage ----

    /** Stable key for a track: file path when known, else MediaStore id. */
    private static String songKey(Song song) {
        if (song.path != null && !song.path.isEmpty()) return "p:" + song.path;
        return "i:" + song.id;
    }

    private int ratingOf(Song song) {
        Integer rating = ratings.get(songKey(song));
        if (rating == null && song.path != null && !song.path.isEmpty()) {
            rating = ratings.get("i:" + song.id);
        }
        return rating == null ? 0 : rating;
    }

    private void setRating(Song song, int rating) {
        if (rating <= 0) {
            ratings.remove(songKey(song));
            ratings.remove("i:" + song.id);
        } else {
            ratings.put(songKey(song), rating);
        }
        saveLibrary();
        lastShownRating = -1;
        updatePlayerUi();
        if ((openPlaylist != null && openPlaylist.auto)
                || showingPlaylists()) {
            applyFilterAndSort();
        } else {
            adapter.notifyDataSetChanged();
        }
    }

    private void loadLibrary() {
        SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        try {
            JSONObject ratingsJson = new JSONObject(prefs.getString("ratings", "{}"));
            JSONArray keys = ratingsJson.names();
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String key = keys.getString(i);
                    int value = ratingsJson.optInt(key, 0);
                    if (value >= 1 && value <= 5) ratings.put(key, value);
                }
            }
        } catch (Exception ignored) {
        }
        try {
            String stored = prefs.getString("playlists", "[]");
            JSONArray playlistsJson = new JSONArray(stored == null ? "[]" : stored);
            for (int i = 0; i < playlistsJson.length(); i++) {
                JSONObject o = playlistsJson.optJSONObject(i);
                if (o == null) continue;
                Playlist playlist = new Playlist();
                playlist.id = o.optLong("id", System.currentTimeMillis() + i);
                playlist.name = cleanStoredText(o.optString("name", ""), "プレイリスト");
                JSONArray entries = o.optJSONArray("entries");
                if (entries != null) {
                    for (int j = 0; j < entries.length(); j++) {
                        JSONObject e = entries.optJSONObject(j);
                        if (e == null) continue;
                        PlEntry entry = new PlEntry();
                        entry.key = cleanStoredText(e.optString("k", ""), "");
                        entry.id = e.optLong("id", -1);
                        entry.title = cleanStoredText(e.optString("t", ""), "");
                        entry.artist = cleanStoredText(e.optString("a", ""), "");
                        entry.album = cleanStoredText(e.optString("al", ""), "");
                        playlist.entries.add(entry);
                    }
                }
                playlists.add(playlist);
            }
        } catch (Exception ignored) {
        }
    }

    /** Stored JSON text, treating missing/"null" as the fallback. */
    private static String cleanStoredText(String value, String fallback) {
        if (value == null || value.equals("null")) return fallback;
        return value;
    }

    private void saveLibrary() {
        try {
            JSONObject ratingsJson = new JSONObject();
            for (Map.Entry<String, Integer> e : ratings.entrySet()) {
                ratingsJson.put(e.getKey(), e.getValue());
            }
            JSONArray playlistsJson = new JSONArray();
            for (Playlist playlist : playlists) {
                JSONObject o = new JSONObject();
                o.put("id", playlist.id);
                o.put("name", playlist.name == null ? "プレイリスト" : playlist.name);
                JSONArray entries = new JSONArray();
                for (PlEntry entry : playlist.entries) {
                    JSONObject e = new JSONObject();
                    e.put("k", entry.key == null ? "" : entry.key);
                    e.put("id", entry.id);
                    e.put("t", entry.title == null ? "" : entry.title);
                    e.put("a", entry.artist == null ? "" : entry.artist);
                    e.put("al", entry.album == null ? "" : entry.album);
                    entries.put(e);
                }
                o.put("entries", entries);
                playlistsJson.put(o);
            }
            getSharedPreferences("library", MODE_PRIVATE).edit()
                    .putString("ratings", ratingsJson.toString())
                    .putString("playlists", playlistsJson.toString())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /** Playlist entries resolved to current library tracks, in added order.
     *  Entries whose track no longer exists are skipped (but kept stored). */
    private List<Song> resolvePlaylist(Playlist playlist) {
        List<Song> empty = new ArrayList<>();
        if (playlist == null) return empty;
        if (playlist.auto) {
            return RatingPlaylist.collect(allSongs, this::ratingOf);
        }
        if (playlist.entries == null) return empty;
        Map<String, Song> byKey = new HashMap<>();
        Map<Long, Song> byId = new HashMap<>();
        Map<String, Song> byMeta = new HashMap<>();
        for (Song song : allSongs) {
            byKey.put(songKey(song), song);
            byId.put(song.id, song);
            byMeta.put(metaKey(song.title, song.artist, song.album), song);
        }
        List<Song> result = new ArrayList<>();
        for (PlEntry entry : playlist.entries) {
            if (entry == null) continue;
            Song song = entry.key == null ? null : byKey.get(entry.key);
            if (song == null) song = byId.get(entry.id);
            if (song == null) {
                song = byMeta.get(metaKey(entry.title, entry.artist, entry.album));
            }
            if (song != null) result.add(song);
        }
        return result;
    }

    private static String metaKey(String title, String artist, String album) {
        return ((title == null ? "" : title) + "\n"
                + (artist == null ? "" : artist) + "\n"
                + (album == null ? "" : album)).toLowerCase(Locale.ROOT);
    }

    private final Map<Long, Integer> playlistCountCache = new HashMap<>();

    private int playlistResolvedCount(Playlist playlist) {
        if (playlist == null) return 0;
        Integer count = playlistCountCache.get(playlist.id);
        return count != null ? count : resolvePlaylist(playlist).size();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ---- ratings & playlists: dialogs and menus ----

    private EditText makeDialogInput(String hint, String initial) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setHintTextColor(COLOR_MUTED);
        input.setTextColor(COLOR_CREAM);
        input.setTextSize(17);
        input.setSingleLine(true);
        if (initial != null) {
            input.setText(initial);
            input.setSelection(initial.length());
        }
        int pad = dp(20);
        input.setPadding(pad, dp(14), pad, dp(6));
        return input;
    }

    /** Create a playlist; if songToAdd is non-null it is added right away. */
    private void showCreatePlaylistDialog(final Song songToAdd) {
        final EditText input = makeDialogInput("プレイリストの名前", null);
        new AlertDialog.Builder(this)
                .setTitle("新しいプレイリスト")
                .setView(input)
                .setPositiveButton("作る", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("名前を入れてください");
                        return;
                    }
                    Playlist playlist = new Playlist();
                    long newId = System.currentTimeMillis();
                    for (Playlist existing : playlists) {
                        if (existing.id >= newId) newId = existing.id + 1;
                    }
                    playlist.id = newId;
                    playlist.name = name;
                    playlists.add(playlist);
                    saveLibrary();
                    if (songToAdd != null) {
                        addToPlaylist(playlist, songToAdd);
                    } else {
                        toast("「" + name + "」を作りました");
                    }
                    applyFilterAndSort();
                })
                .setNegativeButton("キャンセル", null)
                .show();
    }

    private void showRenamePlaylistDialog(final Playlist playlist) {
        if (playlist == null) return;
        final EditText input = makeDialogInput("プレイリストの名前", playlist.name);
        new AlertDialog.Builder(this)
                .setTitle("名前を変更")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("名前を入れてください");
                        return;
                    }
                    playlist.name = name;
                    saveLibrary();
                    applyFilterAndSort();
                })
                .setNegativeButton("キャンセル", null)
                .show();
    }

    private void showDeletePlaylistDialog(final Playlist playlist) {
        if (playlist == null) return;
        new AlertDialog.Builder(this)
                .setTitle("プレイリストを削除")
                .setMessage("「" + playlist.name + "」を削除しますか？\n曲そのものは消えません。")
                .setPositiveButton("削除", (dialog, which) -> {
                    playlists.remove(playlist);
                    if (openPlaylist == playlist) openPlaylist = null;
                    saveLibrary();
                    applyFilterAndSort();
                    toast("削除しました");
                })
                .setNegativeButton("キャンセル", null)
                .show();
    }

    private void showPlaylistMenu(final Playlist playlist) {
        if (playlist == null) return;
        if (playlist.auto) {
            toast("★4と★5の曲が自動で集まるプレイリストです");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(playlist.name)
                .setItems(new String[]{"名前を変更", "削除"}, (dialog, which) -> {
                    if (which == 0) showRenamePlaylistDialog(playlist);
                    else showDeletePlaylistDialog(playlist);
                })
                .show();
    }

    private void addToPlaylist(Playlist playlist, Song song) {
        if (playlist == null || song == null) return;
        String key = songKey(song);
        for (PlEntry entry : playlist.entries) {
            if (entry != null && key.equals(entry.key)) {
                toast("すでに入っています");
                return;
            }
        }
        PlEntry entry = new PlEntry();
        entry.key = key;
        entry.id = song.id;
        entry.title = song.title;
        entry.artist = song.artist;
        entry.album = song.album;
        playlist.entries.add(entry);
        saveLibrary();
        toast("「" + playlist.name + "」に追加しました");
        if (openPlaylist == playlist) applyFilterAndSort();
    }

    private void showAddToPlaylistDialog(final Song song) {
        if (song == null) return;
        List<String> items = new ArrayList<>();
        for (Playlist playlist : playlists) {
            items.add(playlist.name == null ? "プレイリスト" : playlist.name);
        }
        items.add("＋ 新しいプレイリスト");
        new AlertDialog.Builder(this)
                .setTitle("プレイリストに追加")
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    if (which >= 0 && which < playlists.size()) {
                        addToPlaylist(playlists.get(which), song);
                    } else {
                        showCreatePlaylistDialog(song);
                    }
                })
                .show();
    }

    /** アルバム／アーティストのフォルダ用メニュー（長押し・詳細ヘッダー）。 */
    private void showGroupMenu(final Group group) {
        if (group == null) return;
        new AlertDialog.Builder(this)
                .setTitle(group.name)
                .setItems(new String[]{"プレイリストに追加"},
                        (dialog, which) -> showAddGroupToPlaylistDialog(group))
                .show();
    }

    private void showAddGroupToPlaylistDialog(final Group group) {
        if (group == null || group.songs.isEmpty()) return;
        List<String> items = new ArrayList<>();
        for (Playlist playlist : playlists) {
            items.add(playlist.name == null ? "プレイリスト" : playlist.name);
        }
        items.add("＋ 新しいプレイリスト");
        new AlertDialog.Builder(this)
                .setTitle("プレイリストに追加")
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    if (which >= 0 && which < playlists.size()) {
                        addSongsToPlaylist(playlists.get(which), group.songs);
                    } else {
                        showCreatePlaylistDialogForSongs(
                                new ArrayList<>(group.songs));
                    }
                })
                .show();
    }

    /** 新しいプレイリストを作って、曲のまとまりをそのまま入れる。 */
    private void showCreatePlaylistDialogForSongs(final List<Song> songsToAdd) {
        final EditText input = makeDialogInput("プレイリストの名前", null);
        new AlertDialog.Builder(this)
                .setTitle("新しいプレイリスト")
                .setView(input)
                .setPositiveButton("作る", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("名前を入れてください");
                        return;
                    }
                    Playlist playlist = new Playlist();
                    long newId = System.currentTimeMillis();
                    for (Playlist existing : playlists) {
                        if (existing.id >= newId) newId = existing.id + 1;
                    }
                    playlist.id = newId;
                    playlist.name = name;
                    playlists.add(playlist);
                    saveLibrary();
                    addSongsToPlaylist(playlist, songsToAdd);
                    applyFilterAndSort();
                })
                .setNegativeButton("キャンセル", null)
                .show();
    }

    /**
     * 曲のまとまり（アルバム等）を並び順のままプレイリストへ追加する。
     * すでに入っている曲は飛ばし、追加した曲数を知らせる。
     */
    private void addSongsToPlaylist(Playlist playlist, List<Song> songs) {
        if (playlist == null || songs == null || songs.isEmpty()) return;
        java.util.Set<String> existingKeys = new java.util.HashSet<>();
        for (PlEntry entry : playlist.entries) {
            if (entry == null) continue;
            if (entry.key != null) existingKeys.add(entry.key);
            existingKeys.add("i:" + entry.id);
        }
        List<java.util.Set<String>> candidateKeys = new ArrayList<>();
        for (Song song : songs) {
            java.util.Set<String> keys = new java.util.HashSet<>();
            keys.add(songKey(song));
            keys.add("i:" + song.id);
            candidateKeys.add(keys);
        }
        List<Integer> toAdd =
                AlbumActions.selectNewIndices(existingKeys, candidateKeys);
        for (int index : toAdd) {
            Song song = songs.get(index);
            PlEntry entry = new PlEntry();
            entry.key = songKey(song);
            entry.id = song.id;
            entry.title = song.title;
            entry.artist = song.artist;
            entry.album = song.album;
            playlist.entries.add(entry);
        }
        int skipped = songs.size() - toAdd.size();
        if (!toAdd.isEmpty()) saveLibrary();
        if (toAdd.isEmpty()) {
            toast("すでに全部入っています");
        } else if (skipped > 0) {
            toast("「" + playlist.name + "」に" + toAdd.size()
                    + "曲を追加しました（" + skipped
                    + "曲はすでに入っています）");
        } else {
            toast("「" + playlist.name + "」に" + toAdd.size()
                    + "曲を追加しました");
        }
        if (openPlaylist == playlist) applyFilterAndSort();
    }

    private void showRatingDialog(final Song song) {
        if (song == null) return;
        int current = ratingOf(song);
        String[] items = new String[6];
        for (int i = 0; i < 5; i++) {
            int value = 5 - i;
            items[i] = starsText(value) + "  " + value
                    + (value == current ? "（今のレート）" : "");
        }
        items[5] = "レートなし" + (current == 0 ? "（今のレート）" : "");
        new AlertDialog.Builder(this)
                .setTitle("レートを付ける")
                .setItems(items, (dialog, which) -> {
                    int value = which < 5 ? 5 - which : 0;
                    setRating(song, value);
                })
                .show();
    }

    private static String starsText(int rating) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rating; i++) sb.append("★");
        return sb.toString();
    }

    private void showTrackMenu(final Song song) {
        if (song == null) return;
        final boolean inPlaylist = openPlaylist != null;
        List<String> items = new ArrayList<>();
        items.add("プレイリストに追加");
        items.add("レートを付ける");
        if (inPlaylist) {
            items.add("上へ移動");
            items.add("下へ移動");
            items.add("このプレイリストから外す");
        }
        new AlertDialog.Builder(this)
                .setTitle(song.title)
                .setItems(items.toArray(new String[0]), (dialog, which) -> {
                    switch (which) {
                        case 0:
                            showAddToPlaylistDialog(song);
                            break;
                        case 1:
                            showRatingDialog(song);
                            break;
                        case 2:
                            moveInPlaylist(song, -1);
                            break;
                        case 3:
                            moveInPlaylist(song, 1);
                            break;
                        case 4:
                            removeFromPlaylist(song);
                            break;
                    }
                })
                .show();
    }

    private int entryIndexOf(Playlist playlist, Song song) {
        if (playlist == null || song == null) return -1;
        String key = songKey(song);
        for (int i = 0; i < playlist.entries.size(); i++) {
            PlEntry entry = playlist.entries.get(i);
            if (entry != null && (key.equals(entry.key) || entry.id == song.id)) {
                return i;
            }
        }
        return -1;
    }

    private void moveInPlaylist(Song song, int delta) {
        if (openPlaylist == null || song == null) return;
        int index = entryIndexOf(openPlaylist, song);
        int target = index + delta;
        if (index < 0 || target < 0 || target >= openPlaylist.entries.size()) {
            toast(delta < 0 ? "いちばん上です" : "いちばん下です");
            return;
        }
        Collections.swap(openPlaylist.entries, index, target);
        saveLibrary();
        applyFilterAndSort();
    }

    private void removeFromPlaylist(Song song) {
        if (openPlaylist == null || song == null) return;
        int index = entryIndexOf(openPlaylist, song);
        if (index < 0) return;
        openPlaylist.entries.remove(index);
        saveLibrary();
        applyFilterAndSort();
        toast("外しました");
    }

    // ---- UI construction ----

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedRect(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable roundedRectBorder(int color, int radiusDp, int borderColor) {
        GradientDrawable d = roundedRect(color, radiusDp);
        d.setStroke(Math.max(1, dp(1)), borderColor);
        return d;
    }

    private GradientDrawable circleDrawable(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private GradientDrawable nightSkyBackground() {
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#232C58"),
                        Color.parseColor("#141A33"),
                        Color.parseColor("#10142A")});
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setGradientCenter(0.5f, 0.28f);
        bg.setGradientRadius(dp(620));
        return bg;
    }

    private TextView makeText(String text, float sizeSp, int color, boolean bold,
                              boolean serif) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (serif) {
            tv.setTypeface(Typeface.SERIF, bold ? Typeface.BOLD : Typeface.NORMAL);
        } else if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private Button makePillButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setTextColor(COLOR_CREAM);
        b.setAllCaps(false);
        b.setBackground(roundedRectBorder(COLOR_SURFACE, 999, COLOR_BORDER));
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setMinHeight(dp(44));
        return b;
    }

    private void roundCorners(ImageView imageView, final int radiusDp) {
        imageView.setClipToOutline(true);
        imageView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp));
            }
        });
    }

    private String appVersionName() {
        try {
            String name = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            return name != null ? name : "?";
        } catch (Exception e) {
            return "?";
        }
    }

    private void buildUi() {
        rootView = new FrameLayout(this);
        rootView.setBackground(nightSkyBackground());
        rootView.addView(new StarfieldView(this),
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        listScreen = buildListScreen();
        rootView.addView(listScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        settingsScreen = buildSettingsScreen();
        settingsScreen.setVisibility(View.GONE);
        rootView.addView(settingsScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        nowPlayingScreen = buildNowPlayingScreen();
        // Park the sheet INVISIBLE below the screen. It is a single vertical
        // LinearLayout whose children all have explicit heights (see
        // buildNowPlayingScreen), so its layout cannot collapse or centre
        // its content. Once the root has its real size, force a full-size
        // measure/layout of the sheet so the first drag never triggers a
        // first layout mid-gesture.
        nowPlayingScreen.setVisibility(View.INVISIBLE);
        nowPlayingScreen.setTranslationY(
                getResources().getDisplayMetrics().heightPixels);
        rootView.addView(nowPlayingScreen, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.TOP | Gravity.START));

        setContentView(rootView);
        rootView.post(() -> {
            int w = rootView.getWidth();
            int h = rootView.getHeight();
            if (w > 0 && h > 0
                    && nowPlayingScreen.getVisibility() != View.VISIBLE) {
                nowPlayingScreen.measure(
                        View.MeasureSpec.makeMeasureSpec(w,
                                View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h,
                                View.MeasureSpec.EXACTLY));
                nowPlayingScreen.layout(0, 0, w, h);
                nowPlayingScreen.setTranslationY(h);
            }
        });
    }

    private LinearLayout buildListScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);

        // 上部エリア一式。一覧の上に重ねるオーバーレイで、スクロール
        // すると上へスライドして隠れ、一覧が広く見える。一覧側の
        // レイアウトは変えない（開閉で位置が跳ばないため）。
        FrameLayout body = new FrameLayout(this);
        screen.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        topArea = new LinearLayout(this);
        topArea.setOrientation(LinearLayout.VERTICAL);
        topArea.setBackground(nightSkyBackground());

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(20), dp(24), dp(20), dp(8));
        TextView title = makeText("きなこプレイヤー", 28, COLOR_CREAM, true, true);
        subtitleText = makeText("曲一覧", 14, COLOR_MUTED, false, false);
        subtitleText.setPadding(0, dp(4), 0, 0);
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button settingsButton = makePillButton("⚙");
        settingsButton.setTextSize(18);
        settingsButton.setContentDescription("設定");
        settingsButton.setOnClickListener(v -> openSettings());
        titleRow.addView(settingsButton);
        header.addView(titleRow);
        // Subtitle row: song count on the left, running version on the right,
        // so it is obvious at a glance which build is installed.
        LinearLayout subtitleRow = new LinearLayout(this);
        subtitleRow.setOrientation(LinearLayout.HORIZONTAL);
        subtitleRow.setGravity(Gravity.CENTER_VERTICAL);
        subtitleRow.addView(subtitleText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView versionText = makeText("v" + appVersionName(), 12,
                COLOR_MUTED, false, false);
        versionText.setPadding(dp(8), dp(4), 0, 0);
        subtitleRow.addView(versionText);
        header.addView(subtitleRow);
        topArea.addView(header);

        EditText search = new EditText(this);
        searchBox = search;
        search.setHint("曲名・アーティスト・アルバムで探す");
        search.setHintTextColor(COLOR_MUTED);
        search.setTextColor(COLOR_CREAM);
        search.setTextSize(16);
        search.setSingleLine(true);
        search.setBackground(roundedRectBorder(COLOR_SURFACE, 16, COLOR_BORDER));
        search.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchParams.setMargins(dp(16), dp(8), dp(16), dp(8));
        search.setLayoutParams(searchParams);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                filterText = s.toString();
                showTopArea();
                applyFilterAndSort();
            }
        });
        topArea.addView(search);

        // 検索中だけ出す再生ボタン（Spotify風に小さく右寄せ）。
        // シャッフルをオンにして▶を押すとシャッフル再生になる。
        searchPlayRow = new LinearLayout(this);
        searchPlayRow.setOrientation(LinearLayout.HORIZONTAL);
        searchPlayRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        searchPlayRow.setPadding(dp(16), dp(0), dp(16), dp(2));
        searchPlayRow.setVisibility(View.GONE);
        searchShuffleButton = new IconView(this);
        searchShuffleButton.setIcon(IconView.SHUFFLE, COLOR_DARK_MUTED,
                false, false);
        searchShuffleButton.setIconSizeDp(26);
        searchShuffleButton.setOnClickListener(v -> {
            searchShuffleOn = !searchShuffleOn;
            searchShuffleTouched = true;
            styleSearchShuffle();
        });
        searchPlayRow.addView(searchShuffleButton,
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        IconView searchPlayButton = new IconView(this);
        searchPlayButton.setIcon(IconView.PLAY, COLOR_DARK_TEXT, false, true);
        searchPlayButton.setIconSizeDp(24);
        searchPlayButton.setBackground(circleDrawable(COLOR_PINK));
        searchPlayButton.setContentDescription("検索結果を再生");
        searchPlayButton.setOnClickListener(v -> playSearchResults());
        LinearLayout.LayoutParams searchPlayParams =
                new LinearLayout.LayoutParams(dp(52), dp(52));
        searchPlayParams.leftMargin = dp(6);
        searchPlayRow.addView(searchPlayButton, searchPlayParams);
        styleSearchShuffle();
        topArea.addView(searchPlayRow);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(16), dp(4), dp(16), dp(4));
        String[] tabLabels = {"曲", "アーティスト", "アルバム", "プレイリスト"};
        for (int i = 0; i < tabLabels.length; i++) {
            final int mode = i;
            tabButtons[i] = makePillButton(tabLabels[i]);
            tabButtons[i].setTextSize(13);
            tabButtons[i].setSingleLine(true);
            tabButtons[i].setPadding(dp(2), dp(8), dp(2), dp(8));
            tabButtons[i].setOnClickListener(v -> {
                showTopArea();
                browseMode = mode;
                openGroup = null;
                openPlaylist = null;
                applyFilterAndSort();
                listView.setSelection(0);
            });
            LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tabParams.leftMargin = dp(6);
            tabButtons[i].setLayoutParams(tabParams);
            tabRow.addView(tabButtons[i]);
        }
        topArea.addView(tabRow);

        groupHeader = new LinearLayout(this);
        groupHeader.setOrientation(LinearLayout.HORIZONTAL);
        groupHeader.setGravity(Gravity.CENTER_VERTICAL);
        groupHeader.setPadding(dp(16), dp(6), dp(16), dp(2));
        groupHeader.setVisibility(View.GONE);
        groupBackButton = makePillButton("‹ 戻る");
        groupBackButton.setOnClickListener(v -> {
            if (openPlaylist != null) closePlaylist();
            else closeGroup();
        });
        groupHeader.addView(groupBackButton);
        groupHeaderTitle = makeText("", 18, COLOR_CREAM, true, true);
        groupHeaderTitle.setSingleLine(true);
        groupHeaderTitle.setEllipsize(TextUtils.TruncateAt.END);
        groupHeaderTitle.setPadding(dp(12), 0, dp(8), 0);
        groupHeader.addView(groupHeaderTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        groupMenuButton = makePillButton("…");
        groupMenuButton.setContentDescription("メニュー");
        groupMenuButton.setOnClickListener(v -> {
            if (openPlaylist != null) showPlaylistMenu(openPlaylist);
            else if (openGroup != null) showGroupMenu(openGroup);
        });
        groupHeader.addView(groupMenuButton);
        topArea.addView(groupHeader);

        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonRow.setPadding(dp(16), dp(4), dp(16), dp(8));
        sortButton = makePillButton("並び: アルバム順");
        sortButton.setOnClickListener(v -> {
            if (browseMode == MODE_TRACKS) {
                sortMode = (sortMode + 1) % 4;
            } else {
                groupSortMode = (groupSortMode + 1) % 2;
            }
            applyFilterAndSort();
        });
        buttonRow.addView(sortButton);
        newPlaylistButton = makePillButton("＋ 新しいプレイリスト");
        newPlaylistButton.setVisibility(View.GONE);
        newPlaylistButton.setOnClickListener(v -> showCreatePlaylistDialog(null));
        buttonRow.addView(newPlaylistButton);
        topArea.addView(buttonRow);

        FrameLayout listHolder = new FrameLayout(this);
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(dp(6));
        listView.setPadding(dp(12), dp(4), dp(12), dp(12));
        listView.setClipToPadding(false);
        adapter = new SongAdapter();
        listView.setAdapter(adapter);
        installTopAreaAutoHide();
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (showingPlaylists()) {
                if (position >= 0 && position < visiblePlaylists.size()) {
                    showTopArea();
                    openPlaylist = visiblePlaylists.get(position);
                    applyFilterAndSort();
                    listView.setSelection(0);
                }
            } else if (showingGroups()) {
                if (position >= 0 && position < visibleGroups.size()) {
                    showTopArea();
                    openGroup = visibleGroups.get(position);
                    applyFilterAndSort();
                    listView.setSelection(0);
                }
            } else if (service != null && position >= 0 && position < visibleSongs.size()) {
                service.playQueue(new ArrayList<>(visibleSongs), position);
                updatePlayerUi();
            }
        });
        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (showingPlaylists()) {
                if (position >= 0 && position < visiblePlaylists.size()) {
                    showPlaylistMenu(visiblePlaylists.get(position));
                    return true;
                }
                return false;
            }
            if (showingGroups()) {
                if (position >= 0 && position < visibleGroups.size()) {
                    showGroupMenu(visibleGroups.get(position));
                    return true;
                }
                return false;
            }
            if (position >= 0 && position < visibleSongs.size()) {
                showTrackMenu(visibleSongs.get(position));
                return true;
            }
            return false;
        });
        listHolder.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        emptyText = makeText("", 16, COLOR_MUTED, false, false);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setVisibility(View.GONE);
        listHolder.addView(emptyText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        body.addView(listHolder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        body.addView(topArea, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START));
        // 一覧の上端に上部エリアの高さ分の余白を置き、最上部では
        // 先頭行が上部エリアの下から始まるようにする。clipToPadding は
        // false なので、スクロールした行は余白の領域（上部エリアの
        // 下）まで入り、隠れた後は画面上端まで見える。
        topArea.addOnLayoutChangeListener(
                (v, left, top, right, bottom,
                 oldLeft, oldTop, oldRight, oldBottom) -> {
                    int height = bottom - top;
                    if (height > 0 && v.getVisibility() == View.VISIBLE
                            && listView.getPaddingTop() != height + dp(4)) {
                        listView.setPadding(dp(12), height + dp(4),
                                dp(12), dp(12));
                        emptyText.setPadding(0, height, 0, 0);
                    }
                });

        miniBar = buildMiniBar();
        screen.addView(miniBar);
        updateBrowseChrome();
        return screen;
    }

    private LinearLayout buildMiniBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(roundedRect(COLOR_CREAM, 16));
        bar.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(12), dp(4), dp(12), dp(14));
        bar.setLayoutParams(params);
        bar.setVisibility(View.GONE);
        bar.setContentDescription("再生画面を開く");
        bar.setOnClickListener(v -> openSheetAnimated());

        miniArt = new ImageView(this);
        miniArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        roundCorners(miniArt, 12);
        bar.addView(miniArt, new LinearLayout.LayoutParams(dp(52), dp(52)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(8), 0);
        miniTitle = makeText("", 16, COLOR_DARK_TEXT, true, true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniArtist = makeText("", 13, COLOR_DARK_MUTED, false, false);
        miniArtist.setSingleLine(true);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(miniTitle);
        texts.addView(miniArtist);
        bar.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniPlayButton = new IconView(this);
        miniPlayButton.setIcon(IconView.PLAY, COLOR_DARK_TEXT, false, true);
        miniPlayButton.setIconSizeDp(26);
        miniPlayButton.setBackground(circleDrawable(COLOR_PINK));
        miniPlayButton.setContentDescription("再生／一時停止");
        miniPlayButton.setOnClickListener(v -> {
            if (service != null) service.togglePlayPause();
        });
        bar.addView(miniPlayButton, new LinearLayout.LayoutParams(dp(56), dp(56)));

        installMiniBarDrag(bar);
        return bar;
    }

    /**
     * Now-playing sheet: ONE vertical LinearLayout (SheetLayout) that is
     * itself the translated view, with every child given an explicit dp
     * height. No nested FrameLayout, no sibling background view, no
     * WRAP_CONTENT heights, no weights in the vertical direction. The
     * children therefore stack deterministically from the top padding:
     * header 48, star space (flexible, see below) (+8 margin), title 40,
     * artist 24, album 20, stars 36, seek 40 (+14 margin), times 20,
     * toggles 64, controls 84; fixed content 398dp + 16 top / 20 bottom
     * padding. The star space absorbs the rest of the screen height so
     * the seek bar and controls sit at the bottom, in thumb reach
     * (user 2026-12-22: controls were too high), and the starry sky
     * gets the wide area above the title.
     * There is no measure path that can centre or collapse this column.
     */
    private LinearLayout buildNowPlayingScreen() {
        SheetLayout sheet = new SheetLayout(this);
        sheetLayout = sheet;
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setGravity(Gravity.TOP | Gravity.START);
        sheet.setBackground(nightSkyBackground());
        sheet.setClickable(true);
        sheet.setPadding(dp(20), dp(16), dp(20), dp(20));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        Button backButton = makePillButton("‹ 曲一覧");
        backButton.setOnClickListener(v -> hideSheetAnimated());
        topRow.addView(backButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        npInteractive.add(backButton);
        View spacer = new View(this);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, dp(48), 1f));
        IconView addButton = new IconView(this);
        addButton.setIcon(IconView.PLUS, COLOR_CREAM, false, false);
        addButton.setIconSizeDp(22);
        addButton.setBackground(roundedRectBorder(COLOR_SURFACE, 999, COLOR_BORDER));
        addButton.setContentDescription("プレイリストに追加");
        addButton.setOnClickListener(v -> {
            if (service != null) showAddToPlaylistDialog(service.getCurrentSong());
        });
        topRow.addView(addButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        npInteractive.add(addButton);
        sheet.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // Stars only: no constellation lines (user choice 2026-12-22).
        // The spacer height is computed from the screen height (fixed
        // content is 398dp + 36dp padding = 434dp) so the
        // title/seek/controls block rests at the bottom of the screen
        // instead of floating high with dead space underneath. Minimum
        // 140dp keeps short screens usable (controls may then extend
        // past the bottom padding rather than overlap). The twinkling
        // stars and shooting stars are drawn by SheetLayout behind
        // everything, across the whole sheet.
        android.util.DisplayMetrics metrics =
                getResources().getDisplayMetrics();
        int screenDp = Math.round(metrics.heightPixels / metrics.density);
        int starSpaceDp = Math.max(140, screenDp - 434);
        View starSpace = new View(this);
        LinearLayout.LayoutParams starSpaceParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(starSpaceDp));
        starSpaceParams.topMargin = dp(8);
        sheet.addView(starSpace, starSpaceParams);

        npTitle = makeText("", 24, COLOR_CREAM, true, true);
        npTitle.setGravity(Gravity.CENTER);
        npTitle.setSingleLine(true);
        npTitle.setEllipsize(TextUtils.TruncateAt.END);
        sheet.addView(npTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));

        // アーティスト／アルバムの行はタップでそのアルバムへ飛べる。
        // 下線＋› で押せることを示す。npInteractive に入れることで、
        // この行から始まるタッチではシートのドラッグが始まらない
        // （タップとドラッグが競合しない）。
        npArtist = makeText("", 16, COLOR_MUTED, false, false);
        npArtist.setGravity(Gravity.CENTER);
        npArtist.setSingleLine(true);
        npArtist.setEllipsize(TextUtils.TruncateAt.END);
        npArtist.setPaintFlags(npArtist.getPaintFlags()
                | Paint.UNDERLINE_TEXT_FLAG);
        npArtist.setClickable(true);
        npArtist.setContentDescription("アルバムを開く");
        npArtist.setOnClickListener(v -> openCurrentAlbum());
        sheet.addView(npArtist, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(24)));
        npInteractive.add(npArtist);

        npAlbum = makeText("", 13, COLOR_MUTED, false, false);
        npAlbum.setGravity(Gravity.CENTER);
        npAlbum.setSingleLine(true);
        npAlbum.setEllipsize(TextUtils.TruncateAt.END);
        npAlbum.setPaintFlags(npAlbum.getPaintFlags()
                | Paint.UNDERLINE_TEXT_FLAG);
        npAlbum.setClickable(true);
        npAlbum.setContentDescription("アルバムを開く");
        npAlbum.setOnClickListener(v -> openCurrentAlbum());
        sheet.addView(npAlbum, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));
        npInteractive.add(npAlbum);

        LinearLayout starRow = new LinearLayout(this);
        starRow.setOrientation(LinearLayout.HORIZONTAL);
        starRow.setGravity(Gravity.CENTER);
        for (int i = 0; i < 5; i++) {
            final int value = i + 1;
            IconView star = new IconView(this);
            star.setIcon(IconView.STAR, COLOR_STAR_OFF, false, false);
            star.setIconSizeDp(17);
            star.setContentDescription("レート " + value);
            star.setOnClickListener(v -> {
                if (service == null) return;
                Song current = service.getCurrentSong();
                if (current == null) return;
                // Tapping the current value again clears the rating.
                setRating(current, ratingOf(current) == value ? 0 : value);
            });
            starButtons[i] = star;
            npInteractive.add(star);
            // Touch target stays generous even though the glyph is small.
            starRow.addView(star, new LinearLayout.LayoutParams(dp(40), dp(36)));
        }
        sheet.addView(starRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setProgressTintList(ColorStateList.valueOf(COLOR_PINK));
        seekBar.setThumbTintList(ColorStateList.valueOf(COLOR_PINK));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(COLOR_BORDER));
        LinearLayout.LayoutParams seekParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        seekParams.topMargin = dp(14);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && service != null) {
                    int duration = service.getDuration();
                    currentTimeText.setText(Song.formatTime(
                            (long) duration * progress / 1000));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                userSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                userSeeking = false;
                if (service != null) {
                    int duration = service.getDuration();
                    service.seekTo(duration * bar.getProgress() / 1000);
                }
            }
        });
        sheet.addView(seekBar, seekParams);
        npInteractive.add(seekBar);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        currentTimeText = makeText("0:00", 13, COLOR_MUTED, false, false);
        durationText = makeText("0:00", 13, COLOR_MUTED, false, false);
        durationText.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        timeRow.addView(currentTimeText, new LinearLayout.LayoutParams(0, dp(20), 1f));
        timeRow.addView(durationText, new LinearLayout.LayoutParams(0, dp(20), 1f));
        sheet.addView(timeRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(20)));

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER);
        shuffleButton = makeToggleButton(IconView.SHUFFLE, "シャッフル");
        shuffleButton.setOnClickListener(v -> {
            if (service != null) service.setShuffle(!service.isShuffle());
            updatePlayerUi();
        });
        repeatButton = makeToggleButton(IconView.REPEAT, "リピート");
        repeatButton.setOnClickListener(v -> {
            if (service != null) service.cycleRepeat();
            updatePlayerUi();
        });
        LinearLayout.LayoutParams repeatParams = new LinearLayout.LayoutParams(dp(64), dp(64));
        repeatParams.leftMargin = dp(28);
        toggleRow.addView(shuffleButton, new LinearLayout.LayoutParams(dp(64), dp(64)));
        toggleRow.addView(repeatButton, repeatParams);
        sheet.addView(toggleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        npInteractive.add(shuffleButton);
        npInteractive.add(repeatButton);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        IconView prevButton = new IconView(this);
        prevButton.setIcon(IconView.PREV, COLOR_CREAM, false, true);
        prevButton.setIconSizeDp(34);
        prevButton.setContentDescription("前の曲");
        prevButton.setOnClickListener(v -> {
            if (service != null) service.previous();
        });
        controls.addView(prevButton, new LinearLayout.LayoutParams(dp(72), dp(72)));
        npInteractive.add(prevButton);

        playButton = new IconView(this);
        playButton.setIcon(IconView.PLAY, COLOR_DARK_TEXT, false, true);
        playButton.setIconSizeDp(38);
        playButton.setBackground(circleDrawable(COLOR_PINK));
        playButton.setContentDescription("再生／一時停止");
        playButton.setOnClickListener(v -> {
            if (service != null) service.togglePlayPause();
        });
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(dp(84), dp(84));
        playParams.setMargins(dp(18), 0, dp(18), 0);
        controls.addView(playButton, playParams);
        npInteractive.add(playButton);

        IconView nextButton = new IconView(this);
        nextButton.setIcon(IconView.NEXT, COLOR_CREAM, false, true);
        nextButton.setIconSizeDp(34);
        nextButton.setContentDescription("次の曲");
        nextButton.setOnClickListener(v -> {
            if (service != null) service.next(true);
        });
        controls.addView(nextButton, new LinearLayout.LayoutParams(dp(72), dp(72)));
        npInteractive.add(nextButton);
        sheet.addView(controls, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(84)));

        return sheet;
    }

    private IconView makeToggleButton(int iconType, String description) {
        IconView b = new IconView(this);
        b.setIcon(iconType, COLOR_DARK_MUTED, false, false);
        b.setIconSizeDp(30);
        b.setContentDescription(description);
        // No frame/pill (user 2026-12-22): icon only, state shown by
        // colour and glow in styleToggle.
        b.setBackground(null);
        return b;
    }

    /** ON: gold icon with glow. OFF: dim lavender-grey. No frame either way. */
    private void styleToggle(IconView button, boolean on) {
        button.setIconColor(on ? COLOR_GOLD : COLOR_DARK_MUTED, on);
        button.setBackground(null);
    }

    // ---- now-playing sheet motion ----

    private int sheetHeight() {
        int h = rootView != null ? rootView.getHeight() : 0;
        if (h <= 0) h = getResources().getDisplayMetrics().heightPixels;
        return h;
    }

    /** Guarantee the sheet has a real full-size layout before it is shown,
     *  even if the root post in buildUi has not run yet. */
    private void ensureSheetLaidOut() {
        int w = rootView != null ? rootView.getWidth() : 0;
        int h = rootView != null ? rootView.getHeight() : 0;
        if (w > 0 && h > 0 && nowPlayingScreen.getHeight() != h) {
            nowPlayingScreen.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            nowPlayingScreen.layout(0, 0, w, h);
        }
    }

    /** 検索のキーボードを閉じて、検索ボックスのフォーカスも外す。
     *  再生画面を上げるとき（タップでもドラッグでも）に呼ぶ。 */
    private void hideKeyboardAndClearSearchFocus() {
        if (searchBox != null) searchBox.clearFocus();
        View focused = getCurrentFocus();
        if (focused != null) focused.clearFocus();
        InputMethodManager imm = (InputMethodManager)
                getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null && rootView != null) {
            imm.hideSoftInputFromWindow(rootView.getWindowToken(), 0);
        }
    }

    /** 再生画面のアーティスト／アルバム行タップ: その曲のアルバム詳細へ。 */
    private void openCurrentAlbum() {
        if (service == null) return;
        Song current = service.getCurrentSong();
        if (current == null) return;
        List<Group> albumGroups = buildGroupsForMode(MODE_ALBUMS);
        List<String> groupKeys = new ArrayList<>();
        for (Group group : albumGroups) {
            groupKeys.add(group.songs.isEmpty()
                    ? AlbumActions.albumKey(group.name, 0)
                    : AlbumActions.albumKey(group.songs.get(0).album,
                            group.songs.get(0).albumId));
        }
        int index = AlbumActions.findGroupIndex(groupKeys,
                AlbumActions.albumKey(current.album, current.albumId));
        if (index < 0) {
            // キーで当たらなければ、曲そのものを含むグループを探す
            // （albumId が変わっていた場合の保険）。
            for (int i = 0; i < albumGroups.size() && index < 0; i++) {
                for (Song song : albumGroups.get(i).songs) {
                    if (song.id == current.id) {
                        index = i;
                        break;
                    }
                }
            }
        }
        if (index < 0) {
            toast("アルバムが見つかりませんでした");
            return;
        }
        hideKeyboardAndClearSearchFocus();
        // 検索で絞り込んだままだとアルバムの中身が欠けて見えるので外す。
        if (searchBox != null && searchBox.getText().length() > 0) {
            searchBox.setText("");
        }
        filterText = "";
        browseMode = MODE_ALBUMS;
        openPlaylist = null;
        openGroup = albumGroups.get(index);
        applyFilterAndSort();
        int currentIndex = visibleIndexOf(current);
        listView.setSelection(currentIndex >= 0 ? currentIndex : 0);
        hideSheetAnimated();
    }

    private void openSheetAnimated() {
        hideKeyboardAndClearSearchFocus();
        if (nowPlayingScreen.getVisibility() == View.VISIBLE
                && nowPlayingScreen.getTranslationY() == 0) {
            return;
        }
        boolean wasVisible = nowPlayingScreen.getVisibility() == View.VISIBLE;
        nowPlayingScreen.animate().cancel();
        // Position first, then reveal, so no frame shows the sheet in the
        // wrong place; requestLayout guarantees a full-size measure.
        if (!wasVisible) nowPlayingScreen.setTranslationY(sheetHeight());
        ensureSheetLaidOut();
        nowPlayingScreen.setVisibility(View.VISIBLE);
        updatePlayerUi();
        nowPlayingScreen.animate()
                .translationY(0)
                .setDuration(300)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void hideSheetAnimated() {
        if (nowPlayingScreen.getVisibility() != View.VISIBLE) return;
        nowPlayingScreen.animate().cancel();
        float distance = sheetHeight() - nowPlayingScreen.getTranslationY();
        long duration = Math.max(140, Math.min(320,
                (long) (300 * distance / Math.max(1, sheetHeight()))));
        nowPlayingScreen.animate()
                .translationY(sheetHeight())
                .setDuration(duration)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    if (nowPlayingScreen.getTranslationY() >= sheetHeight() - 1) {
                        // Park INVISIBLE below the screen, still laid out at
                        // full size, ready for the next drag/open.
                        nowPlayingScreen.setVisibility(View.INVISIBLE);
                        nowPlayingScreen.setTranslationY(sheetHeight());
                        updatePlayerUi();
                    }
                })
                .start();
    }

    private void settleSheetOpen() {
        nowPlayingScreen.animate().cancel();
        nowPlayingScreen.animate()
                .translationY(0)
                .setDuration(240)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    // Drag-down on the sheet: handled in dispatchTouchEvent so the sheet can
    // follow the finger even though children receive the initial DOWN.
    private float sheetDownX;
    private float sheetDownY;
    private float sheetStartTranslation;
    private boolean sheetDragging = false;
    private boolean sheetTouchActive = false;
    private boolean sheetDownOnInteractive = false;
    private VelocityTracker sheetVelocity;

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (nowPlayingScreen != null) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                sheetTouchActive =
                        nowPlayingScreen.getVisibility() == View.VISIBLE;
                if (!sheetTouchActive) return super.dispatchTouchEvent(event);
                sheetDownX = event.getX();
                sheetDownY = event.getY();
                sheetStartTranslation = nowPlayingScreen.getTranslationY();
                sheetDragging = false;
                sheetDownOnInteractive = isOnInteractive(event.getRawX(), event.getRawY());
                if (sheetVelocity != null) sheetVelocity.recycle();
                sheetVelocity = VelocityTracker.obtain();
                sheetVelocity.addMovement(event);
            } else if (action == MotionEvent.ACTION_MOVE && sheetTouchActive) {
                if (sheetVelocity != null) sheetVelocity.addMovement(event);
                float dx = event.getX() - sheetDownX;
                float dy = event.getY() - sheetDownY;
                int slop = ViewConfiguration.get(this).getScaledTouchSlop();
                if (!sheetDragging && !sheetDownOnInteractive
                        && dy > slop && dy > Math.abs(dx) * 1.2f) {
                    sheetDragging = true;
                    nowPlayingScreen.animate().cancel();
                }
                if (sheetDragging) {
                    float target = sheetStartTranslation + dy - slop;
                    target = Math.max(0, Math.min(sheetHeight(), target));
                    nowPlayingScreen.setTranslationY(target);
                    return true;
                }
            } else if ((action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) && sheetTouchActive) {
                sheetTouchActive = false;
                if (sheetDragging) {
                    float velocityY = 0;
                    if (sheetVelocity != null) {
                        sheetVelocity.addMovement(event);
                        sheetVelocity.computeCurrentVelocity(1000);
                        velocityY = sheetVelocity.getYVelocity();
                    }
                    sheetDragging = false;
                    float translation = nowPlayingScreen.getTranslationY();
                    boolean dismiss = action == MotionEvent.ACTION_UP
                            && (translation > sheetHeight() * 0.28f
                                || velocityY > dp(850));
                    if (dismiss) hideSheetAnimated();
                    else settleSheetOpen();
                    if (sheetVelocity != null) {
                        sheetVelocity.recycle();
                        sheetVelocity = null;
                    }
                    return true;
                }
                if (sheetVelocity != null) {
                    sheetVelocity.recycle();
                    sheetVelocity = null;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private boolean isOnInteractive(float rawX, float rawY) {
        Rect rect = new Rect();
        for (View view : npInteractive) {
            if (view.getVisibility() != View.VISIBLE) continue;
            view.getGlobalVisibleRect(rect);
            if (rect.contains((int) rawX, (int) rawY)) return true;
        }
        return false;
    }

    /** Drag up on the mini-player pulls the sheet up following the finger;
     *  a plain tap opens it with animation. */
    private void installMiniBarDrag(final LinearLayout bar) {
        final float[] down = new float[2];
        final boolean[] dragging = {false};
        final VelocityTracker[] tracker = {null};
        bar.setOnTouchListener((v, event) -> {
            int slop = ViewConfiguration.get(this).getScaledTouchSlop();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = event.getRawX();
                    down[1] = event.getRawY();
                    dragging[0] = false;
                    if (tracker[0] != null) tracker[0].recycle();
                    tracker[0] = VelocityTracker.obtain();
                    tracker[0].addMovement(event);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (tracker[0] != null) tracker[0].addMovement(event);
                    float dx = event.getRawX() - down[0];
                    float dy = event.getRawY() - down[1];
                    if (!dragging[0] && dy < -slop
                            && Math.abs(dy) > Math.abs(dx) * 1.2f) {
                        dragging[0] = true;
                        // シートを引っ張り上げ始めたらキーボードは閉じる。
                        // キーボードで縮んだ画面とシートが競合しないように。
                        hideKeyboardAndClearSearchFocus();
                        nowPlayingScreen.animate().cancel();
                        updatePlayerUi();
                    }
                    if (dragging[0]) {
                        float target = sheetHeight() + dy + slop;
                        target = Math.max(0, Math.min(sheetHeight(), target));
                        // Position first, then reveal (see openSheetAnimated).
                        ensureSheetLaidOut();
                        nowPlayingScreen.setTranslationY(target);
                        if (nowPlayingScreen.getVisibility() != View.VISIBLE) {
                            nowPlayingScreen.setVisibility(View.VISIBLE);
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float velocityY = 0;
                    if (tracker[0] != null) {
                        tracker[0].addMovement(event);
                        tracker[0].computeCurrentVelocity(1000);
                        velocityY = tracker[0].getYVelocity();
                        tracker[0].recycle();
                        tracker[0] = null;
                    }
                    if (dragging[0]) {
                        dragging[0] = false;
                        float translation = nowPlayingScreen.getTranslationY();
                        boolean open = event.getActionMasked() == MotionEvent.ACTION_UP
                                && (translation < sheetHeight() * 0.70f
                                    || velocityY < -dp(850));
                        if (open) settleSheetOpen();
                        else hideSheetAnimated();
                    } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        float dx = event.getRawX() - down[0];
                        float dy = event.getRawY() - down[1];
                        if (Math.abs(dx) < dp(24) && Math.abs(dy) < dp(24)) {
                            bar.performClick();
                        }
                    }
                    return true;
                }
                default:
                    return true;
            }
        });
    }

    // ---- player UI sync ----

    private void updatePlayerUi() {
        if (service == null) return;
        Song current = service.getCurrentSong();
        boolean playing = service.isPlaying();
        if (sheetLayout != null) {
            sheetLayout.setPlaying(playing && current != null);
        }

        if (current == null) {
            miniBar.setVisibility(View.GONE);
            return;
        }
        miniBar.setVisibility(View.VISIBLE);
        miniTitle.setText(current.title);
        miniArtist.setText(current.artist);
        miniPlayButton.setIconType(playing ? IconView.PAUSE : IconView.PLAY);
        if (service.getCurrentArt() != null) {
            miniArt.setImageBitmap(service.getCurrentArt());
        } else if (lastShownSongId != current.id) {
            loadArtInto(miniArt, current);
        }

        npTitle.setText(current.title);
        npArtist.setText(current.artist + " ›");
        npAlbum.setText(current.album + " ›");
        playButton.setIconType(playing ? IconView.PAUSE : IconView.PLAY);

        int rating = ratingOf(current);
        if (rating != lastShownRating || lastShownSongId != current.id) {
            lastShownRating = rating;
            for (int i = 0; i < 5; i++) {
                boolean filled = i < rating;
                // Rated: small solid gold, no glow. Unrated: faint outline.
                starButtons[i].setIcon(IconView.STAR,
                        filled ? COLOR_GOLD : COLOR_STAR_OFF, false, filled);
            }
        }

        int duration = service.getDuration();
        int position = service.getPosition();
        durationText.setText(Song.formatTime(duration));
        if (!userSeeking) {
            currentTimeText.setText(Song.formatTime(position));
            seekBar.setProgress(duration > 0
                    ? (int) ((long) position * 1000 / duration) : 0);
        }

        boolean shuffleOn = service.isShuffle();
        if (lastShuffleOn == null || lastShuffleOn != shuffleOn) {
            lastShuffleOn = shuffleOn;
            shuffleButton.setContentDescription(
                    shuffleOn ? "シャッフル オン" : "シャッフル オフ");
            styleToggle(shuffleButton, shuffleOn);
        }
        int repeat = service.getRepeatMode();
        if (lastRepeatMode == null || lastRepeatMode != repeat) {
            lastRepeatMode = repeat;
            repeatButton.setIconType(repeat == MusicService.REPEAT_ONE
                    ? IconView.REPEAT_ONE : IconView.REPEAT);
            repeatButton.setContentDescription(repeat == MusicService.REPEAT_ALL
                    ? "リピート 全曲"
                    : repeat == MusicService.REPEAT_ONE ? "リピート 1曲" : "リピート オフ");
            styleToggle(repeatButton, repeat != MusicService.REPEAT_OFF);
        }

        if (lastShownSongId != current.id) {
            lastShownSongId = current.id;
            lastHighlightedIndex = -2;
        }
        int highlight = visibleIndexOf(current);
        if (highlight != lastHighlightedIndex) {
            lastHighlightedIndex = highlight;
            adapter.notifyDataSetChanged();
        }
    }

    private int visibleIndexOf(Song song) {
        for (int i = 0; i < visibleSongs.size(); i++) {
            if (visibleSongs.get(i).id == song.id) return i;
        }
        return -1;
    }

    // ---- artwork ----

    private void loadArtInto(final ImageView imageView, final Song song) {
        Bitmap cached = artCache.get(song.albumId);
        if (cached != null) {
            imageView.setImageBitmap(cached);
            return;
        }
        imageView.setImageDrawable(roundedRect(COLOR_SURFACE2, 12));
        imageView.setTag(song.albumId);
        artExecutor.execute(() -> {
            Bitmap bmp = decodeArt(song);
            if (bmp != null) {
                synchronized (artCache) {
                    artCache.put(song.albumId, bmp);
                }
            }
            runOnUiThread(() -> {
                Object tag = imageView.getTag();
                if (bmp != null && tag instanceof Long
                        && (Long) tag == song.albumId) {
                    imageView.setImageBitmap(bmp);
                }
            });
        });
    }

    private Bitmap decodeArt(Song song) {
        try {
            return getContentResolver().loadThumbnail(
                    song.uri(), new Size(256, 256), null);
        } catch (Exception ignored) {
        }
        try {
            Uri artUri = ContentUris.withAppendedId(
                    Uri.parse("content://media/external/audio/albumart"), song.albumId);
            try (InputStream in = getContentResolver().openInputStream(artUri)) {
                if (in == null) return null;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 4;
                return BitmapFactory.decodeStream(in, null, options);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    // ---- song list ----

    private class SongAdapter extends BaseAdapter {
        private static final int TYPE_SONG = 0;
        private static final int TYPE_GROUP = 1;
        private static final int TYPE_PLAYLIST = 2;

        @Override public int getViewTypeCount() { return 3; }

        @Override
        public int getItemViewType(int position) {
            if (showingPlaylists()) return TYPE_PLAYLIST;
            return showingGroups() ? TYPE_GROUP : TYPE_SONG;
        }

        @Override
        public int getCount() {
            if (showingPlaylists()) return visiblePlaylists.size();
            return showingGroups() ? visibleGroups.size() : visibleSongs.size();
        }

        // Bounds-safe on purpose: when the visible list shrinks (e.g.
        // switching from thousands of songs to zero playlists), ListView
        // asks the adapter for the item/id at its previously selected
        // position during notifyDataSetChanged(), before it knows the new
        // count. Indexing the new, shorter list there crashed the app
        // (v0.3.2, tapping プレイリスト with no playlists). The same applied
        // to search filtering shrinking the song list.
        @Override
        public Object getItem(int position) {
            if (showingPlaylists()) {
                return position >= 0 && position < visiblePlaylists.size()
                        ? visiblePlaylists.get(position) : null;
            }
            if (showingGroups()) {
                return position >= 0 && position < visibleGroups.size()
                        ? visibleGroups.get(position) : null;
            }
            return position >= 0 && position < visibleSongs.size()
                    ? visibleSongs.get(position) : null;
        }

        @Override
        public long getItemId(int position) {
            if (showingPlaylists()) {
                return position >= 0 && position < visiblePlaylists.size()
                        ? visiblePlaylists.get(position).id : -1;
            }
            if (showingGroups()) return position;
            return position >= 0 && position < visibleSongs.size()
                    ? visibleSongs.get(position).id : -1;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (position < 0 || position >= getCount()) {
                // Should not happen once count is known, but never crash
                // the list over a stale position.
                return convertView != null ? convertView : new View(MainActivity.this);
            }
            if (showingPlaylists()) return getPlaylistView(position, convertView);
            if (showingGroups()) return getGroupView(position, convertView);
            return getSongView(position, convertView);
        }

        /** Shared folder-style row: icon holder, title/subtitle, chevron. */
        private LinearLayout makeFolderRow() {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(14), dp(10));
            row.setMinimumHeight(dp(72));

            FrameLayout iconHolder = new FrameLayout(MainActivity.this);
            ImageView art = new ImageView(MainActivity.this);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            roundCorners(art, 12);
            iconHolder.addView(art, new FrameLayout.LayoutParams(dp(56), dp(56)));
            TextView badge = makeText("✦", 22, COLOR_PINK, false, false);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(circleDrawable(COLOR_SURFACE2));
            iconHolder.addView(badge, new FrameLayout.LayoutParams(dp(56), dp(56)));
            row.addView(iconHolder, new LinearLayout.LayoutParams(dp(56), dp(56)));

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(14), 0, dp(8), 0);
            TextView title = makeText("", 17, COLOR_CREAM, true, true);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            TextView sub = makeText("", 13, COLOR_MUTED, false, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            sub.setPadding(0, dp(3), 0, 0);
            texts.addView(title);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView chevron = makeText("›", 22, COLOR_MUTED, false, false);
            row.addView(chevron);
            row.setBackground(roundedRectBorder(COLOR_SURFACE, 16, COLOR_BORDER));
            return row;
        }

        private boolean isFolderRow(View view) {
            return view instanceof LinearLayout
                    && ((LinearLayout) view).getChildCount() == 3
                    && ((LinearLayout) view).getChildAt(0) instanceof FrameLayout
                    && ((LinearLayout) view).getChildAt(1) instanceof LinearLayout;
        }

        private View getGroupView(int position, View convertView) {
            LinearLayout row = isFolderRow(convertView)
                    ? (LinearLayout) convertView : makeFolderRow();
            FrameLayout iconHolder = (FrameLayout) row.getChildAt(0);
            ImageView art = (ImageView) iconHolder.getChildAt(0);
            TextView badge = (TextView) iconHolder.getChildAt(1);
            LinearLayout texts = (LinearLayout) row.getChildAt(1);
            TextView title = (TextView) texts.getChildAt(0);
            TextView sub = (TextView) texts.getChildAt(1);

            Group group = visibleGroups.get(position);
            title.setText(group.name);
            badge.setText("✦");
            badge.setTextColor(COLOR_PINK);
            if (browseMode == MODE_ARTISTS) {
                sub.setText(group.songs.size() + "曲 ・ " + group.albumCount + "アルバム");
                art.setVisibility(View.GONE);
                badge.setVisibility(View.VISIBLE);
            } else {
                sub.setText((group.artist == null || group.artist.isEmpty()
                        ? "" : group.artist + " ・ ")
                        + group.songs.size() + "曲");
                badge.setVisibility(View.GONE);
                art.setVisibility(View.VISIBLE);
                if (!group.songs.isEmpty()) loadArtInto(art, group.songs.get(0));
            }
            return row;
        }

        private View getPlaylistView(int position, View convertView) {
            LinearLayout row = isFolderRow(convertView)
                    ? (LinearLayout) convertView : makeFolderRow();
            FrameLayout iconHolder = (FrameLayout) row.getChildAt(0);
            ImageView art = (ImageView) iconHolder.getChildAt(0);
            TextView badge = (TextView) iconHolder.getChildAt(1);
            LinearLayout texts = (LinearLayout) row.getChildAt(1);
            TextView title = (TextView) texts.getChildAt(0);
            TextView sub = (TextView) texts.getChildAt(1);

            Playlist playlist = visiblePlaylists.get(position);
            title.setText(playlist.name);
            int count = playlistResolvedCount(playlist);
            int missing = playlist.auto ? 0 : playlist.entries.size() - count;
            sub.setText((playlist.auto ? "自動 ・ " : "") + count + "曲"
                    + (missing > 0 ? "（見つからない曲 " + missing + "曲）" : ""));
            art.setVisibility(View.GONE);
            badge.setVisibility(View.VISIBLE);
            badge.setText(playlist.auto ? "★" : "✦");
            badge.setTextColor(COLOR_GOLD);
            return row;
        }

        private View getSongView(int position, View convertView) {
            LinearLayout row;
            ImageView art;
            TextView title;
            TextView sub;
            TextView ratingText;
            TextView duration;
            TextView star;
            if (convertView instanceof LinearLayout
                    && ((LinearLayout) convertView).getChildCount() == 4
                    && ((LinearLayout) convertView).getChildAt(0) instanceof ImageView
                    && ((LinearLayout) convertView).getChildAt(1) instanceof LinearLayout
                    && ((LinearLayout) ((LinearLayout) convertView).getChildAt(1))
                            .getChildCount() == 3) {
                row = (LinearLayout) convertView;
                art = (ImageView) row.getChildAt(0);
                LinearLayout texts = (LinearLayout) row.getChildAt(1);
                title = (TextView) texts.getChildAt(0);
                sub = (TextView) texts.getChildAt(1);
                ratingText = (TextView) texts.getChildAt(2);
                star = (TextView) row.getChildAt(2);
                duration = (TextView) row.getChildAt(3);
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(14), dp(10));

                art = new ImageView(MainActivity.this);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                roundCorners(art, 12);
                row.addView(art, new LinearLayout.LayoutParams(dp(56), dp(56)));

                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(14), 0, dp(8), 0);
                title = makeText("", 17, COLOR_CREAM, true, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                sub = makeText("", 13, COLOR_MUTED, false, false);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, dp(3), 0, 0);
                ratingText = makeText("", 12, COLOR_GOLD, false, false);
                ratingText.setPadding(0, dp(2), 0, 0);
                texts.addView(title);
                texts.addView(sub);
                texts.addView(ratingText);
                row.addView(texts, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                star = makeText("✦", 16, COLOR_PINK, false, false);
                star.setPadding(0, 0, dp(8), 0);
                row.addView(star);

                duration = makeText("", 13, COLOR_MUTED, false, false);
                row.addView(duration);
            }

            Song song = visibleSongs.get(position);
            Song current = service != null ? service.getCurrentSong() : null;
            boolean isCurrent = current != null && current.id == song.id;

            title.setText(song.title);
            title.setTextColor(isCurrent ? COLOR_PINK : COLOR_CREAM);
            sub.setText(song.artist + " ・ " + song.album);
            int rating = ratingOf(song);
            ratingText.setText(rating > 0 ? starsText(rating) : "");
            ratingText.setVisibility(rating > 0 ? View.VISIBLE : View.GONE);
            duration.setText(Song.formatTime(song.durationMs));
            star.setVisibility(isCurrent ? View.VISIBLE : View.INVISIBLE);
            row.setBackground(isCurrent
                    ? roundedRectBorder(COLOR_ROW_CURRENT, 16, COLOR_PINK)
                    : roundedRectBorder(COLOR_SURFACE, 16, COLOR_BORDER));
            loadArtInto(art, song);
            return row;
        }
    }

    // ---- drawn icons (no emoji): thin rounded lines matching the design ----

    static class IconView extends View {
        static final int SHUFFLE = 0;
        static final int REPEAT = 1;
        static final int REPEAT_ONE = 2;
        static final int PREV = 3;
        static final int NEXT = 4;
        static final int PLAY = 5;
        static final int PAUSE = 6;
        static final int PLUS = 7;
        static final int STAR = 8;

        private int type = PLAY;
        private int color = Color.WHITE;
        private boolean glow = false;
        private boolean filled = false;
        private float iconSizeDp = 32;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconView(Context context) {
            super(context);
            setClickable(true);
            setFocusable(true);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setIcon(int type, int color, boolean glow, boolean filled) {
            this.type = type;
            this.color = color;
            this.glow = glow;
            this.filled = filled;
            invalidate();
        }

        void setIconType(int type) {
            if (this.type != type) {
                this.type = type;
                invalidate();
            }
        }

        void setIconColor(int color, boolean glow) {
            if (this.color != color || this.glow != glow) {
                this.color = color;
                this.glow = glow;
                invalidate();
            }
        }

        void setIconSizeDp(float sizeDp) {
            this.iconSizeDp = sizeDp;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float s = iconSizeDp * density / 2f; // half-size of the glyph box
            if (glow) {
                // Soft halo: same glyph stroked thick and translucent beneath.
                paint.setColor(color);
                paint.setAlpha(70);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(7f * density);
                drawGlyph(canvas, cx, cy, s, density, true);
                paint.setAlpha(255);
            }
            paint.setColor(color);
            paint.setAlpha(255);
            drawGlyph(canvas, cx, cy, s, density, false);
        }

        private void strokePaint(float density, boolean halo) {
            paint.setStyle(Paint.Style.STROKE);
            if (!halo) paint.setStrokeWidth(2.2f * density);
        }

        private void drawGlyph(Canvas canvas, float cx, float cy, float s,
                               float density, boolean halo) {
            switch (type) {
                case SHUFFLE: drawShuffle(canvas, cx, cy, s, density, halo); break;
                case REPEAT: drawRepeat(canvas, cx, cy, s, density, halo, false); break;
                case REPEAT_ONE: drawRepeat(canvas, cx, cy, s, density, halo, true); break;
                case PREV: drawSkip(canvas, cx, cy, s, density, halo, -1); break;
                case NEXT: drawSkip(canvas, cx, cy, s, density, halo, 1); break;
                case PLAY: drawPlay(canvas, cx, cy, s, density, halo); break;
                case PAUSE: drawPause(canvas, cx, cy, s, density, halo); break;
                case PLUS: drawPlus(canvas, cx, cy, s, density, halo); break;
                case STAR: drawStar(canvas, cx, cy, s, density, halo); break;
            }
        }

        private void drawShuffle(Canvas canvas, float cx, float cy, float s,
                                 float density, boolean halo) {
            strokePaint(density, halo);
            for (int sign = -1; sign <= 1; sign += 2) {
                float y0 = cy + sign * -0.52f * s; // start side
                float y1 = cy + sign * 0.52f * s;  // arrow side
                Path path = new Path();
                path.moveTo(cx - 0.92f * s, y0);
                path.lineTo(cx - 0.52f * s, y0);
                path.cubicTo(cx + 0.02f * s, y0, cx + 0.02f * s, y1,
                        cx + 0.52f * s, y1);
                path.lineTo(cx + 0.68f * s, y1);
                canvas.drawPath(path, paint);
                // arrowhead
                Path head = new Path();
                head.moveTo(cx + 0.95f * s, y1);
                head.lineTo(cx + 0.62f * s, y1 - 0.30f * s);
                head.moveTo(cx + 0.95f * s, y1);
                head.lineTo(cx + 0.62f * s, y1 + 0.30f * s);
                canvas.drawPath(head, paint);
            }
        }

        private void drawRepeat(Canvas canvas, float cx, float cy, float s,
                                float density, boolean halo, boolean one) {
            strokePaint(density, halo);
            // top arrow, left to right
            Path top = new Path();
            top.moveTo(cx - 0.60f * s, cy + 0.08f * s);
            top.cubicTo(cx - 0.60f * s, cy - 0.52f * s,
                    cx - 0.22f * s, cy - 0.62f * s,
                    cx + 0.22f * s, cy - 0.62f * s);
            top.lineTo(cx + 0.52f * s, cy - 0.62f * s);
            canvas.drawPath(top, paint);
            Path topHead = new Path();
            topHead.moveTo(cx + 0.88f * s, cy - 0.62f * s);
            topHead.lineTo(cx + 0.56f * s, cy - 0.92f * s);
            topHead.moveTo(cx + 0.88f * s, cy - 0.62f * s);
            topHead.lineTo(cx + 0.56f * s, cy - 0.32f * s);
            canvas.drawPath(topHead, paint);
            // bottom arrow, right to left
            Path bottom = new Path();
            bottom.moveTo(cx + 0.60f * s, cy - 0.08f * s);
            bottom.cubicTo(cx + 0.60f * s, cy + 0.52f * s,
                    cx + 0.22f * s, cy + 0.62f * s,
                    cx - 0.22f * s, cy + 0.62f * s);
            bottom.lineTo(cx - 0.52f * s, cy + 0.62f * s);
            canvas.drawPath(bottom, paint);
            Path bottomHead = new Path();
            bottomHead.moveTo(cx - 0.88f * s, cy + 0.62f * s);
            bottomHead.lineTo(cx - 0.56f * s, cy + 0.92f * s);
            bottomHead.moveTo(cx - 0.88f * s, cy + 0.62f * s);
            bottomHead.lineTo(cx - 0.56f * s, cy + 0.32f * s);
            canvas.drawPath(bottomHead, paint);
            if (one && !halo) {
                paint.setStyle(Paint.Style.FILL);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextSize(1.05f * s);
                Paint.FontMetrics fm = paint.getFontMetrics();
                canvas.drawText("1", cx, cy - (fm.ascent + fm.descent) / 2f, paint);
            }
        }

        private void drawSkip(Canvas canvas, float cx, float cy, float s,
                              float density, boolean halo, int dir) {
            // bar + two triangles, filled with rounded joins
            paint.setStyle(halo ? Paint.Style.STROKE : Paint.Style.FILL_AND_STROKE);
            if (!halo) paint.setStrokeWidth(2.4f * density);
            float barX = cx + dir * 0.82f * s;
            RectF bar = new RectF(barX - 0.09f * s, cy - 0.62f * s,
                    barX + 0.09f * s, cy + 0.62f * s);
            canvas.drawRoundRect(bar, 0.09f * s, 0.09f * s, paint);
            for (int i = 0; i < 2; i++) {
                float tipX = cx + dir * (0.58f - i * 0.62f) * s;
                float baseX = tipX - dir * 0.58f * s;
                Path tri = new Path();
                tri.moveTo(tipX, cy);
                tri.lineTo(baseX, cy - 0.62f * s);
                tri.lineTo(baseX, cy + 0.62f * s);
                tri.close();
                canvas.drawPath(tri, paint);
            }
        }

        private void drawPlay(Canvas canvas, float cx, float cy, float s,
                              float density, boolean halo) {
            paint.setStyle(halo ? Paint.Style.STROKE : Paint.Style.FILL_AND_STROKE);
            if (!halo) paint.setStrokeWidth(2.6f * density);
            Path tri = new Path();
            tri.moveTo(cx - 0.48f * s, cy - 0.68f * s);
            tri.lineTo(cx + 0.72f * s, cy);
            tri.lineTo(cx - 0.48f * s, cy + 0.68f * s);
            tri.close();
            canvas.drawPath(tri, paint);
        }

        private void drawPause(Canvas canvas, float cx, float cy, float s,
                               float density, boolean halo) {
            paint.setStyle(halo ? Paint.Style.STROKE : Paint.Style.FILL);
            float w = 0.30f * s;
            float gap = 0.18f * s;
            float r = 0.12f * s;
            canvas.drawRoundRect(new RectF(cx - gap - w, cy - 0.66f * s,
                    cx - gap, cy + 0.66f * s), r, r, paint);
            canvas.drawRoundRect(new RectF(cx + gap, cy - 0.66f * s,
                    cx + gap + w, cy + 0.66f * s), r, r, paint);
        }

        private void drawPlus(Canvas canvas, float cx, float cy, float s,
                              float density, boolean halo) {
            strokePaint(density, halo);
            if (!halo) paint.setStrokeWidth(2.4f * density);
            canvas.drawLine(cx - 0.62f * s, cy, cx + 0.62f * s, cy, paint);
            canvas.drawLine(cx, cy - 0.62f * s, cx, cy + 0.62f * s, paint);
        }

        private void drawStar(Canvas canvas, float cx, float cy, float s,
                              float density, boolean halo) {
            Path star = new Path();
            double outer = 0.92 * s;
            double inner = 0.40 * s;
            for (int i = 0; i < 10; i++) {
                double radius = (i % 2 == 0) ? outer : inner;
                double angle = -Math.PI / 2 + i * Math.PI / 5;
                float x = cx + (float) (radius * Math.cos(angle));
                float y = cy + (float) (radius * Math.sin(angle));
                if (i == 0) star.moveTo(x, y);
                else star.lineTo(x, y);
            }
            star.close();
            if (filled && !halo) {
                paint.setStyle(Paint.Style.FILL_AND_STROKE);
                paint.setStrokeWidth(1.6f * density);
            } else {
                strokePaint(density, halo);
                if (!halo) paint.setStrokeWidth(1.9f * density);
            }
            canvas.drawPath(star, paint);
        }
    }

    // ---- starry background & constellation ----

    /**
     * The now-playing sheet itself: a vertical LinearLayout that paints the
     * starfield in onDraw (after its background, before its children), so
     * the sheet needs no nested container or sibling background view. The
     * view that gets translated during drags IS the content column.
     */
    /**
     * Now-playing sheet background stars. While music is playing and the
     * sheet is visible, stars twinkle (random phase/speed per star) and a
     * shooting star crosses every few to ~13 seconds. Paused or hidden:
     * static stars, no redraw loop, no battery cost. Drawn in onDraw, i.e.
     * behind all sheet children, so text and controls stay readable and
     * the sheet drag/animation is untouched.
     */
    private static class SheetLayout extends LinearLayout {
        private static final int STAR_COUNT = 140;
        private static final long FRAME_MS = 33;
        private final float[] xs = new float[STAR_COUNT];
        private final float[] ys = new float[STAR_COUNT];
        private final float[] radii = new float[STAR_COUNT];
        private final int[] alphas = new int[STAR_COUNT];
        private final float[] phases = new float[STAR_COUNT];
        private final float[] speeds = new float[STAR_COUNT];
        private final int[] colors = new int[STAR_COUNT];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Random random = new Random();

        private boolean playing;
        private boolean loopRunning;
        // Shooting star state.
        private long nextShootingAt;
        private long shootingStart;
        private long shootingDuration;
        private float shootingX;
        private float shootingY;
        private float shootingDx;
        private float shootingDy;

        SheetLayout(Context context) {
            super(context);
            Random seed = new Random(20261220L);
            int[] palette = {
                    Color.parseColor("#FFF3D6"), Color.parseColor("#FFF3D6"),
                    Color.parseColor("#FFF3D6"), Color.parseColor("#FFD98A"),
                    Color.parseColor("#F7A8B8"), Color.parseColor("#CFE4FF"),
                    Color.parseColor("#C9B8FF"), Color.parseColor("#A8E6CF")};
            for (int i = 0; i < STAR_COUNT; i++) {
                xs[i] = seed.nextFloat();
                ys[i] = seed.nextFloat();
                float grain = seed.nextFloat();
                radii[i] = 0.4f + grain * grain * 1.0f;
                alphas[i] = 36 + seed.nextInt(102);
                phases[i] = seed.nextFloat() * (float) (Math.PI * 2);
                // Twinkle period roughly 1.6-4.5 seconds.
                speeds[i] = (float) (Math.PI * 2)
                        / (1600f + seed.nextFloat() * 2900f);
                colors[i] = palette[seed.nextInt(palette.length)];
            }
        }

        void setPlaying(boolean playing) {
            if (this.playing == playing) {
                ensureLoop();
                return;
            }
            this.playing = playing;
            if (playing) {
                scheduleShootingStar(SystemClock.uptimeMillis(), true);
            } else {
                shootingStart = 0;
            }
            ensureLoop();
            invalidate();
        }

        private boolean shouldAnimate() {
            return playing && getVisibility() == View.VISIBLE
                    && getWindowVisibility() == View.VISIBLE;
        }

        private void ensureLoop() {
            if (shouldAnimate() && !loopRunning) {
                loopRunning = true;
                postInvalidateDelayed(FRAME_MS);
            }
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == View.VISIBLE) {
                if (playing) {
                    scheduleShootingStar(SystemClock.uptimeMillis(), true);
                }
                ensureLoop();
            }
            invalidate();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE) ensureLoop();
        }

        @Override
        protected void onDetachedFromWindow() {
            loopRunning = false;
            super.onDetachedFromWindow();
        }

        private void scheduleShootingStar(long now, boolean first) {
            // First one a little sooner so the effect is noticed;
            // afterwards every 4-13 seconds.
            long delay = first ? 1500 + random.nextInt(2500)
                    : 4000 + random.nextInt(9000);
            nextShootingAt = now + delay;
            shootingStart = 0;
        }

        private void startShootingStar(long now) {
            shootingStart = now;
            shootingDuration = 900 + random.nextInt(500);
            boolean leftToRight = random.nextBoolean();
            shootingX = leftToRight ? 0.05f + random.nextFloat() * 0.35f
                    : 0.60f + random.nextFloat() * 0.35f;
            shootingY = 0.04f + random.nextFloat() * 0.30f;
            double angle = Math.toRadians(24 + random.nextInt(22));
            shootingDx = (float) Math.cos(angle) * (leftToRight ? 1 : -1);
            shootingDy = (float) Math.sin(angle);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float density = getResources().getDisplayMetrics().density;
            boolean animate = shouldAnimate();
            long now = SystemClock.uptimeMillis();

            for (int i = 0; i < STAR_COUNT; i++) {
                float alpha = alphas[i];
                float radius = radii[i];
                if (animate) {
                    double wave = 0.5 + 0.5 * Math.sin(
                            now * speeds[i] + phases[i]);
                    alpha = alphas[i] * (0.45f + 0.85f * (float) wave);
                    radius = radii[i] * (0.85f + 0.35f * (float) wave);
                }
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(colors[i]);
                paint.setAlpha(Math.max(0, Math.min(255, (int) alpha)));
                canvas.drawCircle(xs[i] * w, ys[i] * h, radius * density,
                        paint);
            }

            if (animate) {
                if (shootingStart == 0 && now >= nextShootingAt) {
                    startShootingStar(now);
                }
                if (shootingStart != 0) {
                    float progress = (now - shootingStart)
                            / (float) shootingDuration;
                    if (progress >= 1f) {
                        scheduleShootingStar(now, false);
                    } else {
                        drawShootingStar(canvas, w, h, density, progress);
                    }
                }
                postInvalidateDelayed(FRAME_MS);
            } else {
                loopRunning = false;
            }
        }

        private void drawShootingStar(Canvas canvas, int w, int h,
                                      float density, float progress) {
            float travel = 0.55f * Math.min(w, h) * 1.6f;
            float headX = shootingX * w + shootingDx * travel * progress;
            float headY = shootingY * h + shootingDy * travel * progress;
            float tailLength = 110f * density;
            float fade = (float) Math.sin(Math.PI * progress);
            int segments = 14;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < segments; i++) {
                float t0 = i / (float) segments;
                float t1 = (i + 1) / (float) segments;
                paint.setColor(Color.parseColor("#FFF3D6"));
                paint.setAlpha((int) (200 * fade * (1f - t0)));
                paint.setStrokeWidth((1.6f - 1.25f * t0) * density);
                canvas.drawLine(
                        headX - shootingDx * tailLength * t0,
                        headY - shootingDy * tailLength * t0,
                        headX - shootingDx * tailLength * t1,
                        headY - shootingDy * tailLength * t1,
                        paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.parseColor("#FFD98A"));
            paint.setAlpha((int) (70 * fade));
            canvas.drawCircle(headX, headY, 4.5f * density, paint);
            paint.setColor(Color.parseColor("#FFF3D6"));
            paint.setAlpha((int) (255 * fade));
            canvas.drawCircle(headX, headY, 1.5f * density, paint);
        }
    }

    private static class StarfieldView extends View {
        private static final int STAR_COUNT = 140;
        private final float[] xs = new float[STAR_COUNT];
        private final float[] ys = new float[STAR_COUNT];
        private final float[] radii = new float[STAR_COUNT];
        private final int[] alphas = new int[STAR_COUNT];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        StarfieldView(Context context) {
            super(context);
            Random random = new Random(20261220L);
            for (int i = 0; i < STAR_COUNT; i++) {
                xs[i] = random.nextFloat();
                ys[i] = random.nextFloat();
                float grain = random.nextFloat();
                radii[i] = 0.4f + grain * grain * 1.0f;
                alphas[i] = 36 + random.nextInt(102);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            float density = getResources().getDisplayMetrics().density;
            paint.setColor(Color.parseColor("#FFF3D6"));
            for (int i = 0; i < STAR_COUNT; i++) {
                paint.setAlpha(alphas[i]);
                canvas.drawCircle(xs[i] * w, ys[i] * h, radii[i] * density, paint);
            }
        }
    }
}
