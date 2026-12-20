package com.tubeblock.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.io.IOException;
import java.util.Map;
import org.json.JSONArray;

/** Native audio ownership lives here, never in an Activity or an off-screen WebView. */
public final class AudioPlaybackService extends Service {
    static final String START = "com.tubeblock.app.AUDIO_START";
    static final String PLAY = "com.tubeblock.app.AUDIO_PLAY";
    static final String PAUSE = "com.tubeblock.app.AUDIO_PAUSE";
    static final String STOP = "com.tubeblock.app.AUDIO_STOP";
    static final String SEEK = "com.tubeblock.app.AUDIO_SEEK";
    static final String SPEED = "com.tubeblock.app.AUDIO_SPEED";
    private static final String BACK = "com.tubeblock.app.AUDIO_BACK";
    private static final String FORWARD = "com.tubeblock.app.AUDIO_FORWARD";
    private static final String CHANNEL = "background_audio";
    private static final int NOTIFICATION = 31;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PlaybackPolicy policy = new PlaybackPolicy();
    private final PlaybackSpeed speed = new PlaybackSpeed();
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private PowerManager.WakeLock preparingLock;
    private WifiManager.WifiLock wifiLock;
    private ExtractorNetwork network;
    private Thread resolver;
    private boolean focusHeld, focusRequested, foreground, alive, destroyed, local, seeking;
    private String source = "", title = "TubeBlock", phase = "IDLE", error = "", details = "";
    private long position, duration;
    private final AudioAttributes attributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    private final Runnable loadTimeout = () -> fail(new IOException("CONNECTION_TIMEOUT"), "TIMEOUT");
    private final Runnable seekTimeout = () -> fail(new IOException("TIMEOUT"), "SEEK_TIMEOUT");
    private final Runnable idleTimeout = () -> finish("STOPPED");
    private final Runnable pulse = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            position = currentPosition();
            publish(false);
            handler.postDelayed(this, 1000);
        }
    };
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) pauseByUser();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.audio_channel), NotificationManager.IMPORTANCE_LOW));
        audioManager = getSystemService(AudioManager.class);
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(this::onFocusChange, handler).build();
        session = new MediaSession(this, "TubeBlockAudio");
        session.setPlaybackToLocal(attributes);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { requestPlay(); }
            @Override public void onPause() { pauseByUser(); }
            @Override public void onStop() { finish("STOPPED"); }
            @Override public void onSeekTo(long value) { seek(value); }
            @Override public void onRewind() { seek(currentPosition() - 15000); }
            @Override public void onFastForward() { seek(currentPosition() + 15000); }
            @Override public void onSetPlaybackSpeed(float value) { changeSpeed(value); }
            @Override public void onCustomAction(String action, android.os.Bundle extras) {
                if (BACK.equals(action)) seek(currentPosition() - 15000);
                else if (FORWARD.equals(action)) seek(currentPosition() + 15000);
                else if (STOP.equals(action)) finish("STOPPED");
            }
        }, handler);
        session.setSessionActivity(openApp());
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplugged, filter);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        String action = intent.getAction();
        if (START.equals(action)) {
            String input = intent.getStringExtra("source");
            boolean isLocal = intent.getBooleanExtra("local", false);
            String checked = isLocal ? allowedLocal(input) : YouTubeLinks.canonicalVideoUrl(input);
            if (checked == null) { if (!alive) stopSelf(); return START_NOT_STICKY; }
            startTrack(checked, isLocal, intent.getStringExtra("title"), intent.getLongExtra("position", 0));
        } else if (!alive) stopSelf();
        else if (PLAY.equals(action)) requestPlay();
        else if (PAUSE.equals(action)) pauseByUser();
        else if (STOP.equals(action)) finish("STOPPED");
        else if (SEEK.equals(action)) seek(intent.getLongExtra("position", position));
        else if (SPEED.equals(action) && source.equals(intent.getStringExtra("source")))
            changeSpeed(intent.getFloatExtra("speed", Float.NaN));
        else if (BACK.equals(action)) seek(currentPosition() - 15000);
        else if (FORWARD.equals(action)) seek(currentPosition() + 15000);
        return START_NOT_STICKY;
    }

    private String allowedLocal(String uri) {
        if (uri == null || !"content".equals(Uri.parse(uri).getScheme())) return null;
        // Only files successfully saved by this app are accepted. No arbitrary file/URI input.
        JSONArray history = DownloadStore.history(this);
        for (int i = 0; i < history.length(); i++)
            if (history.optJSONObject(i) != null && uri.equals(history.optJSONObject(i).optString("uri"))) return uri;
        return null;
    }

    private void startTrack(String input, boolean isLocal, String name, long requestedPosition) {
        releaseTrack();
        long token = policy.begin();
        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(change -> {
                    if (policy.current(token)) onFocusChange(change);
                }, handler).build();
        alive = true;
        local = isLocal;
        speed.reset(local ? PlaybackStore.offlineSpeed(this) : 1f);
        source = input;
        title = name == null || name.isBlank() ? "TubeBlock" : name.substring(0, Math.min(250, name.length()));
        position = PlaybackPolicy.position(requestedPosition, 0);
        duration = 0;
        error = details = "";
        phase = local ? "PREPARING" : "RESOLVING";
        session.setActive(true);
        metadata();
        publish(true);
        try { ensureForeground(); }
        catch (RuntimeException failure) { fail(failure, "START"); return; }
        preparingLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TubeBlock:audio-prepare");
        preparingLock.setReferenceCounted(false);
        preparingLock.acquire(125000);
        handler.postDelayed(loadTimeout, 120000);
        handler.post(pulse);
        if (local) { prepare(input, token); return; }
        network = new ExtractorNetwork();
        ExtractorNetwork transport = network;
        resolver = new Thread(() -> {
            try {
                Mp4Resolver.AudioResult result = Mp4Resolver.resolveAudio(input, transport);
                handler.post(() -> {
                    if (!alive || !policy.current(token) || destroyed) return;
                    title = result.title;
                    duration = PlaybackPolicy.fromSeconds(result.durationSeconds);
                    metadata();
                    prepare(result.url, token);
                });
            } catch (Exception | LinkageError failure) {
                handler.post(() -> {
                    if (alive && policy.current(token) && !destroyed) fail(failure, DownloadFailure.code(failure, "PREPARING"));
                });
            }
        }, "TubeBlock-audio-resolve");
        resolver.start();
    }

    private void prepare(String media, long token) {
        if (!alive || !policy.current(token)) return;
        phase = "PREPARING";
        publish(true);
        try {
            if (!local && !DownloadRules.allowedUrl(media, true)) throw new IOException("UNSAFE_URL");
            player = new MediaPlayer();
            MediaPlayer preparing = player;
            player.setAudioAttributes(attributes);
            player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            player.setOnPreparedListener(mp -> {
                if (mp != player || !alive || !policy.prepared(token)) return;
                handler.removeCallbacks(loadTimeout);
                int nativeDuration = mp.getDuration();
                if (nativeDuration > 0) duration = nativeDuration;
                metadata();
                if (position > 0) seek(position); else playIfWanted();
            });
            player.setOnSeekCompleteListener(mp -> {
                if (mp != player || !policy.current(token) || !alive) return;
                seeking = false;
                handler.removeCallbacks(seekTimeout);
                releasePreparingLock();
                position = currentPosition();
                playIfWanted();
            });
            player.setOnCompletionListener(mp -> { if (mp == player && alive && policy.current(token)) finish("ENDED"); });
            player.setOnErrorListener((mp, what, extra) -> {
                if (mp == player && alive && policy.current(token)) {
                    fail(new IOException("MEDIA_PLAYER"), "MEDIA_" + what + "_" + extra);
                }
                return true;
            });
            player.setOnInfoListener((mp, what, extra) -> {
                if (mp != player || !alive || !policy.current(token) || !policy.prepared || seeking) return false;
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START && policy.wantsPlay) {
                    phase = "BUFFERING"; publish(true);
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                    phase = policy.wantsPlay ? "PLAYING" : "PAUSED"; publish(true);
                }
                return false;
            });
            if (local) preparing.setDataSource(this, Uri.parse(media));
            else {
                setWifiHeld(true);
                preparing.setDataSource(this, Uri.parse(media),
                        Map.of("User-Agent", ExtractorNetwork.USER_AGENT, "Accept-Encoding", "identity"));
            }
            preparing.prepareAsync();
        } catch (IOException | RuntimeException failure) { fail(failure, local ? "FILE" : DownloadFailure.code(failure, "PREPARING")); }
    }

    private void requestPlay() {
        if (!alive) return;
        policy.play();
        error = "";
        handler.removeCallbacks(idleTimeout);
        if (policy.prepared) playIfWanted();
        else { phase = player == null ? "RESOLVING" : "PREPARING"; publish(true); }
    }

    private void playIfWanted() {
        if (!alive || !policy.prepared || player == null || seeking) return;
        releasePreparingLock();
        if (!policy.wantsPlay) { phase = "PAUSED"; setWifiHeld(false); publish(true); scheduleIdle(); return; }
        try {
            // Target 35 requires foreground status before requesting focus from a locked screen.
            ensureForeground();
            if (!focusHeld) {
                focusHeld = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
                focusRequested = focusHeld;
            }
            if (!focusHeld) {
                policy.pause(); error = "FOCUS"; phase = "PAUSED";
                setWifiHeld(false); publish(true); scheduleIdle(); return;
            }
            handler.removeCallbacks(idleTimeout);
            // Non-zero PlaybackParams can start native playback; focus and user intent are checked above.
            boolean rateAccepted = applySpeed(true);
            player.start();
            setWifiHeld(!local);
            phase = "PLAYING";
            error = rateAccepted ? "" : "SPEED";
            position = currentPosition();
            publish(true);
        } catch (RuntimeException failure) { fail(failure, "PLAYER"); }
    }

    private boolean applySpeed(boolean starting) {
        float previous = speed.selected();
        boolean accepted = speed.applyWhilePlaying(local && alive && policy.prepared && policy.wantsPlay
                && focusHeld && !seeking && player != null && (starting || phase.equals("PLAYING")), value -> player.setPlaybackParams(
                        new PlaybackParams().allowDefaults().setPitch(1f).setSpeed(value)
                                .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_FAIL)));
        if (local && previous != speed.selected()) PlaybackStore.offlineSpeed(this, speed.selected());
        return accepted;
    }

    private void changeSpeed(float value) {
        if (!alive || !local || !speed.select(value)) return;
        try {
            boolean accepted = applySpeed(false);
            PlaybackStore.offlineSpeed(this, speed.selected());
            if (!accepted) error = "SPEED";
            else if (error.equals("SPEED")) error = "";
            position = currentPosition();
            publish(true);
        } catch (RuntimeException failure) { fail(failure, "PLAYER"); }
    }

    private void pauseByUser() {
        if (!alive) return;
        policy.pause();
        pausePlayer();
        abandonFocus();
    }

    private void pausePlayer() {
        if (player != null && policy.prepared) {
            try { position = player.getCurrentPosition(); if (player.isPlaying()) player.pause(); }
            catch (IllegalStateException ignored) { }
        }
        setWifiHeld(false);
        phase = "PAUSED";
        publish(true);
        scheduleIdle();
    }

    private void onFocusChange(int change) {
        if (!alive || !focusRequested) return;
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            focusHeld = true;
            if (policy.focusGained()) playIfWanted();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            focusHeld = false;
            policy.focusLost(change != AudioManager.AUDIOFOCUS_LOSS);
            pausePlayer();
            if (change == AudioManager.AUDIOFOCUS_LOSS) abandonFocus();
        }
    }

    private void seek(long value) {
        if (!alive || !policy.prepared || player == null) return;
        try {
            position = PlaybackPolicy.position(value, duration);
            seeking = true;
            if (preparingLock == null) {
                preparingLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TubeBlock:audio-seek");
                preparingLock.setReferenceCounted(false);
            }
            preparingLock.acquire(45000);
            handler.removeCallbacks(seekTimeout);
            handler.postDelayed(seekTimeout, 45000);
            if (player.isPlaying()) player.pause();
            phase = "SEEKING";
            publish(true);
            player.seekTo(position, MediaPlayer.SEEK_CLOSEST);
        } catch (RuntimeException failure) { fail(failure, "SEEK"); }
    }

    private long currentPosition() {
        if (player != null && policy.prepared && !seeking) {
            try { return Math.max(0, player.getCurrentPosition()); }
            catch (IllegalStateException ignored) { }
        }
        return position;
    }

    private void scheduleIdle() {
        handler.removeCallbacks(idleTimeout);
        // No CPU/Wi-Fi locks while paused; release the idle service after ten minutes.
        handler.postDelayed(idleTimeout, 10 * 60 * 1000L);
    }

    private void ensureForeground() {
        if (foreground) return;
        Notification notification = notification();
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(NOTIFICATION, notification);
        foreground = true;
    }

    private void metadata() {
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "TubeBlock")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration).build());
    }

    private void publish(boolean updateNotification) {
        PlaybackStore.current = new PlaybackStore.Status(alive, phase, title, source, local, position, duration, speed.selected(), error, details);
        if (!updateNotification) return;
        int state;
        switch (phase) {
            case "PLAYING": state = PlaybackState.STATE_PLAYING; break;
            case "PAUSED": state = PlaybackState.STATE_PAUSED; break;
            case "RESOLVING": case "PREPARING": case "SEEKING": case "BUFFERING": state = PlaybackState.STATE_BUFFERING; break;
            case "ERROR": state = PlaybackState.STATE_ERROR; break;
            default: state = PlaybackState.STATE_STOPPED;
        }
        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND;
        if (local && Build.VERSION.SDK_INT >= 31) actions |= PlaybackState.ACTION_SET_PLAYBACK_SPEED;
        PlaybackState.Builder playback = new PlaybackState.Builder().setActions(actions)
                .setState(state, currentPosition(), phase.equals("PLAYING") ? speed.applied() : 0f);
        // Android 13+ builds media controls from the session rather than notification actions.
        playback.addCustomAction(BACK, getString(R.string.audio_rewind), android.R.drawable.ic_media_rew)
                .addCustomAction(FORWARD, getString(R.string.audio_forward), android.R.drawable.ic_media_ff)
                .addCustomAction(STOP, getString(R.string.audio_stop), android.R.drawable.ic_menu_close_clear_cancel);
        if (state == PlaybackState.STATE_ERROR) playback.setErrorMessage(getString(R.string.audio_playback_error));
        session.setPlaybackState(playback.build());
        if (foreground) {
            try { getSystemService(NotificationManager.class).notify(NOTIFICATION, notification()); }
            catch (SecurityException ignored) { }
        }
    }

    private PendingIntent openApp() {
        Intent open = new Intent(this, MainActivity.class).putExtra("show_audio", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 30, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent command(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, AudioPlaybackService.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification() {
        boolean wants = policy.wantsPlay;
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_audio)
                .setContentTitle(title).setContentText(PlaybackStore.message(this, PlaybackStore.current))
                .setContentIntent(openApp()).setOnlyAlertOnce(true).setShowWhen(false)
                .setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(wants).setDeleteIntent(command(STOP, 35))
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_rew),
                        getString(R.string.audio_rewind), command(BACK, 32)).build())
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this,
                        wants ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play),
                        getString(wants ? R.string.audio_pause : R.string.audio_play), command(wants ? PAUSE : PLAY, 33)).build())
                .addAction(new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                        getString(R.string.audio_stop), command(STOP, 34)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    @SuppressWarnings("deprecation")
    private void setWifiHeld(boolean hold) {
        if (hold && !local && wifiLock == null) {
            WifiManager manager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (manager != null) {
                wifiLock = manager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TubeBlock:audio");
                wifiLock.setReferenceCounted(false);
            }
        }
        if (wifiLock != null) {
            try {
                if (hold && !wifiLock.isHeld()) wifiLock.acquire();
                else if (!hold && wifiLock.isHeld()) wifiLock.release();
            } catch (SecurityException ignored) { }
        }
    }

    private void abandonFocus() {
        focusRequested = false;
        audioManager.abandonAudioFocusRequest(focusRequest);
        focusHeld = false;
    }
    private void releasePreparingLock() {
        if (preparingLock != null && preparingLock.isHeld()) preparingLock.release();
        preparingLock = null;
    }
    private void releaseTrack() {
        handler.removeCallbacks(loadTimeout);
        handler.removeCallbacks(seekTimeout);
        handler.removeCallbacks(idleTimeout);
        handler.removeCallbacks(pulse);
        policy.stop();
        if (network != null) network.cancel();
        if (resolver != null) resolver.interrupt();
        resolver = null;
        network = null;
        if (player != null) {
            MediaPlayer old = player;
            player = null;
            old.setOnPreparedListener(null); old.setOnCompletionListener(null); old.setOnErrorListener(null);
            old.setOnSeekCompleteListener(null); old.setOnInfoListener(null);
            old.release();
        }
        seeking = false;
        releasePreparingLock();
        setWifiHeld(false);
        abandonFocus();
    }

    private void fail(Throwable failure, String code) {
        if (!alive) return;
        error = code;
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        details = "TubeBlock " + version + "\nAndroid API: " + Build.VERSION.SDK_INT + "\n"
                + DownloadFailure.describe(failure, phase, code, network == null ? "" : network.requestSummary());
        position = currentPosition();
        releaseTrack();
        alive = false;
        phase = "ERROR";
        publish(true);
        session.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        // Keep a tappable failure notice when the screen is locked, with no misleading playing state.
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION, new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_audio).setContentTitle(title).setContentText(getString(R.string.audio_playback_error))
                    .setContentIntent(openApp()).setAutoCancel(true).build());
        } catch (SecurityException ignored) { }
        stopSelf();
    }

    private void finish(String state) {
        if (!alive) { stopSelf(); return; }
        position = currentPosition();
        releaseTrack();
        alive = false;
        phase = state;
        error = details = "";
        publish(true);
        session.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        stopSelf();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        // Swiping the Activity away does not terminate active/background audio.
        if (alive && !policy.wantsPlay && !policy.resumeOnFocus) finish("STOPPED");
    }
    @Override public void onDestroy() {
        destroyed = true;
        if (alive) {
            position = currentPosition(); alive = false; phase = "STOPPED";
            publish(false);
        }
        releaseTrack();
        handler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(unplugged); } catch (IllegalArgumentException ignored) { }
        session.setActive(false);
        session.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
