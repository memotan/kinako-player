package com.kinako.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MusicService extends Service {
    private static final String TAG = "KinakoPlayer";
    private static final String CHANNEL_ID = "playback";
    private static final int NOTIFICATION_ID = 1;

    public static final String ACTION_PLAY_PAUSE = "com.kinako.player.PLAY_PAUSE";
    public static final String ACTION_NEXT = "com.kinako.player.NEXT";
    public static final String ACTION_PREVIOUS = "com.kinako.player.PREVIOUS";
    public static final String ACTION_STOP = "com.kinako.player.STOP";

    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    public interface Listener {
        void onStateChanged();
    }

    public class LocalBinder extends Binder {
        public MusicService getService() {
            return MusicService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean resumeOnFocusGain = false;
    private boolean hasFocus = false;

    private final List<Song> queue = new ArrayList<>();
    private int index = -1;
    private boolean prepared = false;
    private boolean playWhenReady = false;
    private int pendingSeekMs = 0;
    private boolean shuffle = false;
    private int repeatMode = REPEAT_OFF;
    private final Random random = new Random();

    private Bitmap currentArt = null;
    private long currentArtSongId = -1;
    private final ExecutorService artExecutor = Executors.newSingleThreadExecutor();
    private Listener listener;
    private BroadcastReceiver noisyReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        player = new MediaPlayer();
        player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        player.setOnPreparedListener(mp -> {
            prepared = true;
            if (pendingSeekMs > 0) {
                try { mp.seekTo(pendingSeekMs); } catch (Exception ignored) {}
                pendingSeekMs = 0;
            }
            if (playWhenReady) {
                startPlayback();
            }
            updateAll();
        });
        player.setOnCompletionListener(mp -> onTrackCompleted());
        player.setOnErrorListener((mp, what, extra) -> {
            Log.w(TAG, "MediaPlayer error what=" + what + " extra=" + extra);
            prepared = false;
            playWhenReady = false;
            updateAll();
            return true;
        });

        session = new MediaSession(this, "KinakoPlayer");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(true); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            @Override public void onStop() { stopPlayback(); }
        });
        session.setActive(true);

        noisyReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                    pause();
                }
            }
        };
        registerReceiver(noisyReceiver,
                new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));

        createNotificationChannel();
        restoreState();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_PLAY_PAUSE: togglePlayPause(); break;
                case ACTION_NEXT: next(true); break;
                case ACTION_PREVIOUS: previous(); break;
                case ACTION_STOP: stopPlayback(); break;
                default: break;
            }
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (!isPlaying()) {
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        saveState();
        if (noisyReceiver != null) {
            try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
        }
        abandonFocus();
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        if (player != null) {
            player.release();
            player = null;
        }
        artExecutor.shutdownNow();
        super.onDestroy();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    // ---- queue / transport ----

    public void playQueue(List<Song> songs, int startIndex) {
        queue.clear();
        queue.addAll(songs);
        index = startIndex;
        loadTrack(true, 0);
        saveState();
    }

    public Song getCurrentSong() {
        if (index >= 0 && index < queue.size()) return queue.get(index);
        return null;
    }

    public int getIndex() { return index; }
    public List<Song> getQueue() { return queue; }
    public boolean isShuffle() { return shuffle; }
    public int getRepeatMode() { return repeatMode; }
    public Bitmap getCurrentArt() { return currentArt; }

    public boolean isPlaying() {
        try {
            return player != null && prepared && player.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public int getPosition() {
        try {
            if (player != null && prepared) return player.getCurrentPosition();
        } catch (Exception ignored) {}
        return pendingSeekMs;
    }

    public int getDuration() {
        Song s = getCurrentSong();
        try {
            if (player != null && prepared) {
                int d = player.getDuration();
                if (d > 0) return d;
            }
        } catch (Exception ignored) {}
        return s != null ? (int) s.durationMs : 0;
    }

    public void togglePlayPause() {
        if (isPlaying() || playWhenReady) pause(); else play();
    }

    public void play() {
        if (getCurrentSong() == null) return;
        if (!prepared) {
            playWhenReady = true;
            updateAll();
            return;
        }
        startPlayback();
        updateAll();
    }

    public void pause() {
        playWhenReady = false;
        resumeOnFocusGain = false;
        try {
            if (player != null && prepared && player.isPlaying()) player.pause();
        } catch (Exception ignored) {}
        saveState();
        updateAll();
    }

    public void next(boolean manual) {
        if (queue.isEmpty()) return;
        if (shuffle && queue.size() > 1) {
            int nextIndex;
            do {
                nextIndex = random.nextInt(queue.size());
            } while (nextIndex == index);
            index = nextIndex;
        } else {
            index = index + 1;
            if (index >= queue.size()) index = 0;
        }
        loadTrack(true, 0);
        saveState();
    }

    public void previous() {
        if (queue.isEmpty()) return;
        if (getPosition() > 3000) {
            seekTo(0);
            if (!isPlaying()) play();
            return;
        }
        index = index - 1;
        if (index < 0) index = queue.size() - 1;
        loadTrack(true, 0);
        saveState();
    }

    public void seekTo(int positionMs) {
        if (prepared) {
            try { player.seekTo(positionMs); } catch (Exception ignored) {}
        } else {
            pendingSeekMs = positionMs;
        }
        saveState();
        updateAll();
    }

    public void setShuffle(boolean shuffle) {
        this.shuffle = shuffle;
        saveState();
        notifyListener();
    }

    public void cycleRepeat() {
        repeatMode = (repeatMode + 1) % 3;
        saveState();
        notifyListener();
    }

    public void stopPlayback() {
        pause();
        stopForeground(true);
        updateAll();
    }

    private void onTrackCompleted() {
        if (repeatMode == REPEAT_ONE) {
            seekTo(0);
            play();
            return;
        }
        boolean isLast = !shuffle && index >= queue.size() - 1;
        if (isLast && repeatMode == REPEAT_OFF) {
            playWhenReady = false;
            try { player.seekTo(0); } catch (Exception ignored) {}
            pendingSeekMs = 0;
            saveState();
            updateAll();
            return;
        }
        next(false);
    }

    private void loadTrack(boolean autoplay, int seekMs) {
        Song song = getCurrentSong();
        if (song == null || player == null) return;
        playWhenReady = autoplay;
        pendingSeekMs = seekMs;
        prepared = false;
        currentArt = null;
        currentArtSongId = -1;
        try {
            player.reset();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            player.setDataSource(this, song.uri());
            player.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "loadTrack failed", e);
            playWhenReady = false;
        }
        loadArtAsync(song);
        updateAll();
    }

    private void startPlayback() {
        if (!requestFocus()) {
            playWhenReady = false;
            return;
        }
        try {
            player.setVolume(1f, 1f);
            player.start();
            playWhenReady = true;
        } catch (Exception e) {
            Log.w(TAG, "start failed", e);
            playWhenReady = false;
        }
    }

    // ---- audio focus ----

    private boolean requestFocus() {
        if (hasFocus) return true;
        if (focusRequest == null) {
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setOnAudioFocusChangeListener(change -> {
                        switch (change) {
                            case AudioManager.AUDIOFOCUS_LOSS:
                                hasFocus = false;
                                pause();
                                break;
                            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                                if (isPlaying()) {
                                    resumeOnFocusGain = true;
                                    playWhenReady = false;
                                    try { player.pause(); } catch (Exception ignored) {}
                                    updateAll();
                                }
                                break;
                            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                                try { player.setVolume(0.3f, 0.3f); } catch (Exception ignored) {}
                                break;
                            case AudioManager.AUDIOFOCUS_GAIN:
                                hasFocus = true;
                                try { player.setVolume(1f, 1f); } catch (Exception ignored) {}
                                if (resumeOnFocusGain) {
                                    resumeOnFocusGain = false;
                                    play();
                                }
                                break;
                            default:
                                break;
                        }
                    })
                    .build();
        }
        int result = audioManager.requestAudioFocus(focusRequest);
        hasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return hasFocus;
    }

    private void abandonFocus() {
        if (focusRequest != null && audioManager != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        }
        hasFocus = false;
    }

    // ---- artwork ----

    private void loadArtAsync(final Song song) {
        artExecutor.execute(() -> {
            Bitmap bmp = null;
            try {
                bmp = getContentResolver().loadThumbnail(
                        song.uri(), new Size(512, 512), null);
            } catch (Exception ignored) {
            }
            final Bitmap result = bmp;
            new android.os.Handler(getMainLooper()).post(() -> {
                Song current = getCurrentSong();
                if (current != null && current.id == song.id) {
                    currentArt = result;
                    currentArtSongId = song.id;
                    updateAll();
                }
            });
        });
    }

    // ---- notification / session state ----

    private void createNotificationChannel() {
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "再生中", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("曲の再生状態と操作ボタン");
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent intent = new Intent(this, MusicService.class);
        intent.setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        Song song = getCurrentSong();
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(song != null ? song.title : "きなこプレイヤー")
                .setContentText(song != null ? song.artist : "")
                .setContentIntent(contentIntent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(isPlaying())
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "前へ",
                        serviceIntent(ACTION_PREVIOUS, 1)).build())
                .addAction(new Notification.Action.Builder(
                        isPlaying() ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        isPlaying() ? "一時停止" : "再生",
                        serviceIntent(ACTION_PLAY_PAUSE, 2)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "次へ",
                        serviceIntent(ACTION_NEXT, 3)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        if (currentArt != null) builder.setLargeIcon(currentArt);
        return builder.build();
    }

    private void updateAll() {
        Song song = getCurrentSong();
        if (session != null) {
            MediaMetadata.Builder meta = new MediaMetadata.Builder();
            if (song != null) {
                meta.putString(MediaMetadata.METADATA_KEY_TITLE, song.title);
                meta.putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist);
                meta.putString(MediaMetadata.METADATA_KEY_ALBUM, song.album);
                meta.putLong(MediaMetadata.METADATA_KEY_DURATION, getDuration());
                if (currentArt != null) {
                    meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, currentArt);
                }
            }
            session.setMetadata(meta.build());

            int state = isPlaying() ? PlaybackState.STATE_PLAYING
                    : (song != null ? PlaybackState.STATE_PAUSED
                    : PlaybackState.STATE_STOPPED);
            long actions = PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_STOP;
            session.setPlaybackState(new PlaybackState.Builder()
                    .setState(state, getPosition(), isPlaying() ? 1f : 0f)
                    .setActions(actions)
                    .build());
        }

        if (song != null) {
            Notification notification = buildNotification();
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(NOTIFICATION_ID, notification);
                }
            } catch (RuntimeException e) {
                // Android 12+ forbids starting a foreground service from the
                // background (e.g. AUDIO_BECOMING_NOISY pause). Keep the
                // notification visible without crashing.
                NotificationManager manager =
                        (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (manager != null) manager.notify(NOTIFICATION_ID, notification);
            }
        }
        notifyListener();
    }

    private void notifyListener() {
        if (listener != null) listener.onStateChanged();
    }

    // ---- persistence ----

    public void saveState() {
        try {
            JSONArray array = new JSONArray();
            for (Song s : queue) array.put(s.toJson());
            getSharedPreferences("player", MODE_PRIVATE).edit()
                    .putString("queue", array.toString())
                    .putInt("index", index)
                    .putInt("position", getPosition())
                    .putBoolean("shuffle", shuffle)
                    .putInt("repeat", repeatMode)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private void restoreState() {
        SharedPreferences prefs = getSharedPreferences("player", MODE_PRIVATE);
        shuffle = prefs.getBoolean("shuffle", false);
        repeatMode = prefs.getInt("repeat", REPEAT_OFF);
        String queueJson = prefs.getString("queue", null);
        if (queueJson == null) return;
        try {
            JSONArray array = new JSONArray(queueJson);
            queue.clear();
            for (int i = 0; i < array.length(); i++) {
                queue.add(Song.fromJson(array.getJSONObject(i)));
            }
            index = prefs.getInt("index", -1);
            int position = prefs.getInt("position", 0);
            if (index >= 0 && index < queue.size()) {
                loadTrack(false, position);
            } else {
                queue.clear();
                index = -1;
            }
        } catch (JSONException ignored) {
            queue.clear();
            index = -1;
        }
    }
}
