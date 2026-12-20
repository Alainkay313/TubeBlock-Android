package com.tubeblock.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.util.Locale;
import java.util.function.Consumer;

final class AudioController {
    private final Activity activity;
    private final WebView web;
    private final String script;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Button listen;
    private final TextView status;
    private final Runnable closeTools;
    private boolean resumed, stopped, destroyed, held, pending, enteringPip, dragging, suppressNextPause;
    private int handoffToken;
    private long requestedUntil, snapshotAt;
    private WebPlaybackSnapshot snapshot;
    private Runnable pendingDone;
    private AlertDialog controls;
    private AlertDialog speedChoices;
    private TextView controlStatus;
    private SeekBar seekBar;
    private Button toggle, rewind, forward, stop, video, details, speedButton;
    private String resumeUrl;
    private boolean resumeNavigationSent;
    private long resumePosition, resumeDeadline;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed || destroyed) return;
            refresh();
            if (PlaybackStore.current.active || SystemClock.elapsedRealtime() < requestedUntil) holdBrowser();
            else releaseBrowser();
            if (!held && PlaybackStore.autoEnabled(activity)) {
                capture(value -> {
                    if (resumed && !destroyed && !held) {
                        snapshot = value;
                        snapshotAt = SystemClock.elapsedRealtime();
                    }
                });
            }
            resumeVideoIfReady();
            handler.postDelayed(this, 500);
        }
    };

    AudioController(Activity activity, WebView web, String script, Runnable closeTools) {
        this.activity = activity; this.web = web; this.script = script;
        this.closeTools = closeTools;
        listen = activity.findViewById(R.id.audio_button);
        status = activity.findViewById(R.id.audio_status);
        listen.setOnClickListener(view -> listenToPage());
        status.setOnClickListener(view -> showControls());
        activity.findViewById(R.id.audio_options).setOnClickListener(this::showOptions);
    }

    private void capture(Consumer<WebPlaybackSnapshot> callback) {
        if (destroyed || !BrowserPolicy.youtubePage(web.getUrl())
                || YouTubeLinks.canonicalVideoUrl(web.getUrl()) == null) { callback.accept(null); return; }
        web.evaluateJavascript("window.__tubeAudio ? window.__tubeAudio.sample() : null", raw -> {
            if (!destroyed) callback.accept(WebPlaybackSnapshot.parse(raw, web.getUrl()));
        });
    }

    private void listenToPage() {
        closeTools.run();
        String url = YouTubeLinks.canonicalVideoUrl(web.getUrl());
        PlaybackStore.Status current = PlaybackStore.current;
        if (current.active && (url == null || url.equals(current.source))) { showControls(); return; }
        if (url == null) { Toast.makeText(activity, R.string.audio_no_video, Toast.LENGTH_LONG).show(); return; }
        if (pending || SystemClock.elapsedRealtime() < requestedUntil) return;
        capture(value -> {
            if (destroyed || !resumed || !url.equals(YouTubeLinks.canonicalVideoUrl(web.getUrl()))) return;
            if (start(url, false, web.getTitle(), value == null ? 0 : value.position)) showControls();
        });
    }

    void listenToSaved(Uri uri, String title) {
        PlaybackStore.Status current = PlaybackStore.current;
        if (current.active && current.local && uri.toString().equals(current.source)) {
            showControls();
            return;
        }
        if (start(uri.toString(), true, title, 0)) showControls();
    }

    private boolean start(String source, boolean local, String title, long position) {
        Intent intent = new Intent(activity, AudioPlaybackService.class).setAction(AudioPlaybackService.START)
                .putExtra("source", source).putExtra("local", local).putExtra("title", title).putExtra("position", position);
        try {
            activity.startForegroundService(intent);
            resumeUrl = null;
            snapshot = null;
            requestedUntil = SystemClock.elapsedRealtime() + 1500;
            holdBrowser();
            return true;
        } catch (RuntimeException failure) {
            PlaybackStore.current = new PlaybackStore.Status(false, "ERROR", title == null ? "TubeBlock" : title,
                    source, local, position, 0, local ? PlaybackStore.offlineSpeed(activity) : 1f, "START",
                    "Android API: " + Build.VERSION.SDK_INT + "\n" + DownloadFailure.describe(failure, "START_SERVICE", "START", ""));
            refresh();
            return false;
        }
    }

    // Run while leaving the visible Activity. A fresh JS sample preserves an explicit pause;
    // a very recent cached sample is used only if the renderer stops answering during screen lock.
    private void handoff(Runnable after) {
        if (pending) { after.run(); return; }
        if (!PlaybackStore.autoEnabled(activity) || PlaybackStore.current.active || enteringPip
                || activity.isInPictureInPictureMode() || activity.isChangingConfigurations()) { after.run(); return; }
        pending = true;
        pendingDone = after;
        final int token = ++handoffToken;
        capture(value -> completeHandoff(token, value));
        handler.postDelayed(() -> {
            WebPlaybackSnapshot recent = SystemClock.elapsedRealtime() - snapshotAt <= 1000 ? snapshot : null;
            completeHandoff(token, recent);
        }, 180);
    }

    private void completeHandoff(int token, WebPlaybackSnapshot value) {
        if (!pending || token != handoffToken || destroyed) return;
        pending = false;
        if (value != null && value.playing && value.url.equals(YouTubeLinks.canonicalVideoUrl(web.getUrl()))
                && !PlaybackStore.current.active && SystemClock.elapsedRealtime() >= requestedUntil) {
            start(value.url, false, web.getTitle(), value.position);
        }
        Runnable after = pendingDone;
        pendingDone = null;
        if (after != null) after.run();
        if (stopped && !activity.isInPictureInPictureMode()) pauseWebView();
    }

    // Going to another page is not a request to keep playing the previous video.
    void navigating() {
        resumeUrl = null;
        resumeNavigationSent = false;
        snapshot = null;
        pending = false;
        pendingDone = null;
        handoffToken++;
    }
    void beforeExit(Runnable exit) { resumeUrl = null; handoff(exit); }

    void resume() {
        resumed = true; stopped = false; enteringPip = false; suppressNextPause = false;
        pending = false; pendingDone = null; handoffToken++;
        handler.removeCallbacks(tick); tick.run();
    }
    void pause() {
        resumed = false;
        handler.removeCallbacks(tick);
        if (suppressNextPause) { suppressNextPause = false; return; }
        handoff(() -> { });
    }
    void stopped() {
        stopped = true;
        if (!pending && !activity.isInPictureInPictureMode()) pauseWebView();
    }
    void enteringPip() { enteringPip = true; }
    void pipChanged(boolean pip) {
        enteringPip = pip;
        activity.findViewById(R.id.audio_actions).setVisibility(pip ? View.GONE : View.VISIBLE);
        if (pip) status.setVisibility(View.GONE);
        else if (!stopped) refresh();
    }
    private void pauseWebView() {
        if (destroyed) return;
        web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause();})", null);
        web.onPause();
    }
    void pageReady() {
        held = false;
        if (!BrowserPolicy.youtubePage(web.getUrl())) return;
        web.evaluateJavascript(script, ignored -> {
            if (destroyed) return;
            if (PlaybackStore.current.active || SystemClock.elapsedRealtime() < requestedUntil) holdBrowser();
            else { held = true; releaseBrowser(); }
            resumeVideoIfReady();
        });
    }
    void pageStarted() { snapshot = null; held = false; }
    private void holdBrowser() {
        if (held || destroyed) return;
        held = true;
        web.getSettings().setMediaPlaybackRequiresUserGesture(true);
        if (BrowserPolicy.youtubePage(web.getUrl())) web.evaluateJavascript(
                script + "\nif (window.__tubeAudio) window.__tubeAudio.hold()", null);
    }
    private void releaseBrowser() {
        if (!held || destroyed) return;
        held = false;
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        if (BrowserPolicy.youtubePage(web.getUrl())) {
            web.evaluateJavascript("if(window.__tubeAudio) window.__tubeAudio.release()", null);
        }
    }
    void stopForExternalVideo() {
        suppressNextPause = true;
        resumeUrl = null;
        requestedUntil = 0;
        activity.stopService(new Intent(activity, AudioPlaybackService.class));
        snapshot = null;
        releaseBrowser();
        web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause();})", null);
    }

    private void command(String action) {
        if (!PlaybackStore.current.active) return;
        try { activity.startService(new Intent(activity, AudioPlaybackService.class).setAction(action)); }
        catch (RuntimeException ignored) { Toast.makeText(activity, R.string.audio_start_error, Toast.LENGTH_LONG).show(); }
    }
    private void seek(long value) {
        if (!PlaybackStore.current.active) return;
        try { activity.startService(new Intent(activity, AudioPlaybackService.class).setAction(AudioPlaybackService.SEEK)
                .putExtra("position", value)); }
        catch (RuntimeException ignored) { }
    }

    void showControls() {
        closeTools.run();
        if (destroyed || activity.isFinishing() || controls != null && controls.isShowing()) return;
        dragging = false;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (16 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        controlStatus = new TextView(activity);
        controlStatus.setTextSize(15);
        content.addView(controlStatus);
        seekBar = new SeekBar(activity);
        seekBar.setContentDescription(activity.getString(R.string.audio_seek));
        seekBar.setMax(1000);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                PlaybackStore.Status current = PlaybackStore.current;
                long target = current.duration * progress / 1000;
                // Keyboard and accessibility changes do not trigger the touch callbacks.
                if (!dragging) seek(target);
                else controlStatus.setText(current.title + "\n" + time(target) + " / " + time(current.duration));
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                seek(PlaybackStore.current.duration * bar.getProgress() / 1000);
            }
        });
        content.addView(seekBar);
        LinearLayout transport = new LinearLayout(activity);
        rewind = button(transport, R.string.audio_rewind, view -> seek(PlaybackStore.current.position - 15000), true);
        toggle = button(transport, R.string.audio_pause, view -> {
            PlaybackStore.Status now = PlaybackStore.current;
            if (now.active) command(now.phase.equals("PAUSED") ? AudioPlaybackService.PLAY : AudioPlaybackService.PAUSE);
            else if (!now.source.isEmpty()) start(now.source, now.local, now.title, now.phase.equals("ENDED") ? 0 : now.position);
        }, true);
        forward = button(transport, R.string.audio_forward, view -> seek(PlaybackStore.current.position + 15000), true);
        content.addView(transport);
        speedButton = button(content, R.string.audio_speed, view -> showSpeedChoices(), false);
        stop = button(content, R.string.audio_stop, view -> {
            command(AudioPlaybackService.STOP); requestedUntil = 0;
            if (controls != null) controls.dismiss();
        }, false);
        video = button(content, R.string.audio_back_video, view -> backToVideo(), false);
        details = button(content, R.string.download_details, view -> showError(), false);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        controls = new AlertDialog.Builder(activity).setTitle(R.string.audio_controls).setView(scroll)
                .setPositiveButton(android.R.string.ok, null).create();
        controls.setOnDismissListener(dialog -> { if (speedChoices != null) speedChoices.dismiss(); });
        controls.show();
        refresh();
    }

    private void showSpeedChoices() {
        PlaybackStore.Status current = PlaybackStore.current;
        if (!current.active || !current.local || speedChoices != null && speedChoices.isShowing()) return;
        String source = current.source;
        speedChoices = new AlertDialog.Builder(activity).setTitle(R.string.audio_speed)
                .setSingleChoiceItems(PlaybackSpeed.labels(), PlaybackSpeed.index(current.speed), (dialog, which) -> {
                    PlaybackStore.Status now = PlaybackStore.current;
                    if (now.active && now.local && source.equals(now.source)) {
                        try {
                            activity.startService(new Intent(activity, AudioPlaybackService.class)
                                    .setAction(AudioPlaybackService.SPEED).putExtra("source", source)
                                    .putExtra("speed", PlaybackSpeed.value(which)));
                        } catch (RuntimeException ignored) {
                            Toast.makeText(activity, R.string.audio_start_error, Toast.LENGTH_LONG).show();
                        }
                    }
                    dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel, null).create();
        speedChoices.show();
    }

    private Button button(LinearLayout parent, int label, View.OnClickListener action, boolean weighted) {
        Button button = new Button(activity);
        button.setText(label); button.setAllCaps(false); button.setOnClickListener(action);
        parent.addView(button, weighted ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(-1, -2));
        return button;
    }
    private void backToVideo() {
        PlaybackStore.Status current = PlaybackStore.current;
        if (current.local || current.source.isEmpty()) return;
        resumeUrl = current.source;
        resumeNavigationSent = false;
        resumePosition = current.position;
        resumeDeadline = SystemClock.elapsedRealtime() + 15000;
        command(AudioPlaybackService.STOP);
        requestedUntil = 0;
        snapshot = null;
        if (controls != null) controls.dismiss();
        // The UI loop waits for the service to release audio focus before restarting the WebView.
        handler.postDelayed(this::resumeVideoIfReady, 100);
    }
    private void resumeVideoIfReady() {
        if (resumeUrl == null || !resumed || destroyed || PlaybackStore.current.active) return;
        if (SystemClock.elapsedRealtime() >= resumeDeadline) {
            resumeUrl = null;
            Toast.makeText(activity, R.string.audio_manual_resume, Toast.LENGTH_LONG).show();
            return;
        }
        releaseBrowser();
        String target = resumeUrl;
        String page = web.getUrl();
        if (!BrowserPolicy.youtubePage(page) || !target.equals(YouTubeLinks.canonicalVideoUrl(page))) {
            if (!resumeNavigationSent) {
                resumeNavigationSent = true;
                web.loadUrl(target + "&t=" + resumePosition / 1000);
            }
            return;
        }
        web.evaluateJavascript("window.__tubeAudio && window.__tubeAudio.resumeAt("
                + (resumePosition / 1000.0) + ", " + JSONObject.quote(page) + ")", result -> {
            if ("true".equals(result) && target.equals(resumeUrl)) resumeUrl = null;
        });
    }
    private void showError() {
        String report = PlaybackStore.current.details;
        new AlertDialog.Builder(activity).setTitle(R.string.download_details)
                .setMessage(activity.getString(R.string.download_details_intro) + "\n\n" + report)
                .setPositiveButton(R.string.download_copy_details, (dialog, which) -> {
                    activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("TubeBlock audio", report));
                    Toast.makeText(activity, R.string.download_details_copied, Toast.LENGTH_SHORT).show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void refresh() {
        if (destroyed) return;
        PlaybackStore.Status current = PlaybackStore.current;
        String page = YouTubeLinks.canonicalVideoUrl(web.getUrl());
        listen.setText(current.active && (page == null || page.equals(current.source))
                ? R.string.audio_controls : R.string.audio_listen);
        View controlsButton = activity.findViewById(R.id.audio_controls_button);
        controlsButton.setVisibility(current.active && (page == null || page.equals(current.source)) ? View.GONE : View.VISIBLE);
        controlsButton.setEnabled(!current.source.isEmpty());
        controlsButton.setAlpha(current.source.isEmpty() ? .4f : 1f);
        status.setText(PlaybackStore.message(activity, current));
        status.setVisibility(current.phase.equals("IDLE") || current.phase.equals("STOPPED")
                || activity.isInPictureInPictureMode() ? View.GONE : View.VISIBLE);
        if (controls == null || !controls.isShowing()) return;
        if (!dragging) controlStatus.setText(current.title + "\n" + PlaybackStore.message(activity, current)
                + "\n" + time(current.position) + " / " + time(current.duration));
        boolean seekable = current.active && current.duration > 0 && !current.busy();
        seekBar.setEnabled(seekable);
        if (!dragging) seekBar.setProgress(current.duration > 0 ? (int) (current.position * 1000 / current.duration) : 0);
        rewind.setEnabled(seekable); forward.setEnabled(seekable);
        toggle.setText(current.active && !current.phase.equals("PAUSED") ? R.string.audio_pause : R.string.audio_play);
        toggle.setEnabled(!current.source.isEmpty());
        stop.setEnabled(current.active);
        speedButton.setVisibility(current.local ? View.VISIBLE : View.GONE);
        speedButton.setEnabled(current.active);
        speedButton.setText(activity.getString(R.string.audio_speed_value, PlaybackSpeed.label(current.speed)));
        video.setVisibility(!current.local && !current.source.isEmpty() ? View.VISIBLE : View.GONE);
        details.setVisibility(current.details.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private static String time(long milliseconds) {
        long seconds = Math.max(0, milliseconds / 1000);
        return seconds >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }
    private void showOptions(View anchor) {
        PopupMenu menu = new PopupMenu(activity, anchor);
        menu.getMenu().add(0, 1, 0, R.string.audio_auto).setCheckable(true).setChecked(PlaybackStore.autoEnabled(activity));
        menu.getMenu().add(0, 2, 1, R.string.audio_controls);
        menu.getMenu().add(0, 3, 2, R.string.audio_help);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) PlaybackStore.autoEnabled(activity, !item.isChecked());
            else if (item.getItemId() == 2) showControls();
            else {
                closeTools.run();
                new AlertDialog.Builder(activity).setTitle(R.string.audio_help).setMessage(R.string.audio_help_text)
                        .setPositiveButton(android.R.string.ok, null).show();
            }
            return true;
        });
        menu.show();
    }
    void handleIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra("show_audio", false)) {
            intent.removeExtra("show_audio"); showControls();
        }
    }
    void destroy() {
        if (pending) completeHandoff(handoffToken, SystemClock.elapsedRealtime() - snapshotAt <= 1000 ? snapshot : null);
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        if (controls != null) controls.dismiss();
        if (speedChoices != null) speedChoices.dismiss();
        // Closing/destroying the UI deliberately does not stop the playback service.
    }
}
