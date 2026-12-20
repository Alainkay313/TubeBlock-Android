package com.tubeblock.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;

final class DownloadController {
    private static final int CREATE_MP4 = 502;
    private final Activity activity;
    private final WebView web;
    private final AudioController audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Button download;
    private final TextView status;
    private final Runnable closeTools;
    private String pendingUrl, pendingTitle;
    private int pendingHeight = 360;
    private boolean pickerPending;
    private AlertDialog downloadsDialog;
    private TextView dialogStatus;
    private Button cancel;
    private Button details;
    private LinearLayout historyList;
    private String shownHistory = "";
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); handler.postDelayed(this, 1000); }
    };

    DownloadController(Activity activity, WebView web, AudioController audio, Runnable closeTools) {
        this.activity = activity; this.web = web;
        this.audio = audio;
        this.closeTools = closeTools;
        DownloadStore.recoverInterrupted(activity.getApplicationContext());
        download = activity.findViewById(R.id.offline_button);
        status = activity.findViewById(R.id.download_status);
        download.setOnClickListener(view -> requestDownload());
        activity.findViewById(R.id.offline_help_button).setOnClickListener(view -> showDownloads());
        status.setOnClickListener(view -> showDownloads());
    }

    private void requestDownload() {
        closeTools.run();
        if (DownloadStore.active(activity)) { showDownloads(); return; }
        if (pickerPending) return;
        String url = YouTubeLinks.canonicalVideoUrl(web.getUrl());
        if (url == null) { Toast.makeText(activity, R.string.download_no_video, Toast.LENGTH_LONG).show(); return; }
        int[] height = {360};
        new AlertDialog.Builder(activity).setTitle(R.string.download_button)
                .setSingleChoiceItems(new String[]{activity.getString(R.string.download_quality_360),
                        activity.getString(R.string.download_quality_720)}, 0,
                        (dialog, which) -> height[0] = which == 0 ? 360 : 720)
                .setPositiveButton(R.string.download_choose_location, (dialog, which) -> {
                    pendingUrl = url;
                    pendingTitle = web.getTitle();
                    pendingHeight = height[0];
                    String id = url.substring(url.indexOf("v=") + 2);
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("video/mp4").putExtra(Intent.EXTRA_TITLE, DownloadRules.filename(pendingTitle, id))
                            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    try { pickerPending = true; activity.startActivityForResult(create, CREATE_MP4); }
                    catch (ActivityNotFoundException | SecurityException failure) {
                        pickerPending = false;
                        Toast.makeText(activity, R.string.download_error_picker, Toast.LENGTH_LONG).show();
                    }
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != CREATE_MP4 || !pickerPending) return;
        pickerPending = false;
        String url = pendingUrl;
        String title = pendingTitle == null ? "TubeBlock" : pendingTitle;
        pendingUrl = null;
        pendingTitle = null;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) return;
        if (DownloadStore.contains(activity, uri) || uri.toString().equals(DownloadStore.prefs(activity).getString("pending_uri", ""))) {
            Toast.makeText(activity, R.string.download_error_save, Toast.LENGTH_LONG).show();
            return;
        }
        if (url == null || DownloadStore.active(activity)) {
            discardAsync(uri);
            return;
        }
        final int grants = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            if ((data.getFlags() & grants) == grants) {
                activity.getContentResolver().takePersistableUriPermission(uri, grants);
            } else if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                activity.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
        } catch (SecurityException ignored) { /* The picker still grants this session access. */ }
        String job = DownloadStore.begin(activity, uri, title);
        if (job == null) { discardAsync(uri); return; }
        Intent start = new Intent(activity, DownloadService.class).putExtra("job", job)
                .putExtra("url", url).putExtra("uri", uri.toString())
                .putExtra("height", pendingHeight).putExtra("title", title);
        try { activity.startForegroundService(start); }
        catch (RuntimeException failure) {
            DownloadStore.finish(activity, job, "FAILED", "INTERRUPTED", null, title,
                    DownloadFailure.describe(failure, "START_SERVICE", "INTERRUPTED", ""));
            discardAsync(uri);
            refresh();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 503);
        }
        refresh();
        Toast.makeText(activity, R.string.download_started, Toast.LENGTH_LONG).show();
    }

    private void discardAsync(Uri uri) {
        android.content.Context context = activity.getApplicationContext();
        new Thread(() -> DownloadStore.discard(context, uri), "TubeBlock-discard").start();
    }

    void showDownloads() {
        closeTools.run();
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (downloadsDialog != null && downloadsDialog.isShowing()) return;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding / 2, padding, padding / 2);
        dialogStatus = new TextView(activity);
        dialogStatus.setTextSize(15);
        content.addView(dialogStatus);
        cancel = new Button(activity);
        cancel.setText(R.string.download_cancel);
        cancel.setOnClickListener(view -> {
            if (!DownloadStore.active(activity)) return;
            activity.startService(new Intent(activity, DownloadService.class).setAction(DownloadService.CANCEL)
                    .putExtra("job", DownloadStore.prefs(activity).getString("job", "")));
            cancel.setEnabled(false);
        });
        content.addView(cancel);
        details = new Button(activity);
        details.setText(R.string.download_details);
        details.setOnClickListener(view -> showErrorDetails());
        content.addView(details);
        historyList = new LinearLayout(activity);
        historyList.setOrientation(LinearLayout.VERTICAL);
        content.addView(historyList);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        shownHistory = "";
        downloadsDialog = new AlertDialog.Builder(activity).setTitle(R.string.downloads_button).setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.download_help, (dialog, which) -> new AlertDialog.Builder(activity)
                        .setTitle(R.string.download_button).setMessage(R.string.download_help_text)
                        .setPositiveButton(android.R.string.ok, null).show()).create();
        downloadsDialog.show();
        refresh();
    }

    private void refresh() {
        boolean active = DownloadStore.active(activity);
        download.setText(active ? R.string.download_busy : R.string.download_button);
        download.setEnabled(!pickerPending);
        String message = DownloadStore.status(activity);
        status.setText(message);
        status.setVisibility("IDLE".equals(DownloadStore.prefs(activity).getString("state", "IDLE"))
                || activity.isInPictureInPictureMode() ? View.GONE : View.VISIBLE);
        if (downloadsDialog == null || !downloadsDialog.isShowing()) return;
        String title = DownloadStore.prefs(activity).getString("title", "");
        dialogStatus.setText(title.isEmpty() ? message : title + "\n" + message);
        cancel.setVisibility(active ? View.VISIBLE : View.GONE);
        details.setVisibility(!active && !DownloadStore.prefs(activity).getString("details", "").isEmpty()
                ? View.VISIBLE : View.GONE);
        JSONArray entries = DownloadStore.history(activity);
        if (shownHistory.equals(entries.toString())) return;
        shownHistory = entries.toString();
        historyList.removeAllViews();
        if (entries.length() == 0) {
            TextView empty = new TextView(activity);
            empty.setText(R.string.download_no_saved);
            empty.setPadding(0, 20, 0, 20);
            historyList.addView(empty);
        }
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            Uri uri = Uri.parse(entry.optString("uri"));
            Button open = new Button(activity);
            open.setText(entry.optString("title", "MP4"));
            open.setAllCaps(false);
            open.setOnClickListener(view -> new AlertDialog.Builder(activity).setTitle(entry.optString("title", "MP4"))
                    .setItems(new String[]{activity.getString(R.string.download_open), activity.getString(R.string.audio_saved),
                                    activity.getString(R.string.download_forget)},
                            (dialog, which) -> {
                                if (which == 0) openSaved(uri);
                                else if (which == 1) audio.listenToSaved(uri, entry.optString("title", "MP4"));
                                else confirmForget(uri);
                            }).show());
            historyList.addView(open);
        }
    }

    private void confirmForget(Uri uri) {
        new AlertDialog.Builder(activity).setTitle(R.string.download_forget)
                .setMessage(R.string.download_forget_hint)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.download_forget, (dialog, which) -> {
                    android.content.Context context = activity.getApplicationContext();
                    new Thread(() -> {
                        boolean removed = DownloadStore.forget(context, uri);
                        handler.post(() -> {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            refresh();
                            Toast.makeText(activity, removed ? R.string.download_forgotten :
                                    R.string.download_forget_failed, Toast.LENGTH_SHORT).show();
                        });
                    }, "TubeBlock-forget").start();
                }).show();
    }

    private void showErrorDetails() {
        String report = DownloadStore.prefs(activity).getString("details", "");
        TextView text = new TextView(activity);
        int padding = (int) (20 * activity.getResources().getDisplayMetrics().density);
        text.setPadding(padding, padding, padding, padding);
        text.setText(activity.getString(R.string.download_details_intro) + "\n\n" + report);
        text.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(text);
        new AlertDialog.Builder(activity).setTitle(R.string.download_details).setView(scroll)
                .setPositiveButton(R.string.download_copy_details, (dialog, which) -> {
                    activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("TubeBlock", report));
                    Toast.makeText(activity, R.string.download_details_copied, Toast.LENGTH_SHORT).show();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void openSaved(Uri uri) {
        audio.stopForExternalVideo();
        web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause();})", null);
        Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { activity.startActivity(Intent.createChooser(open, activity.getString(R.string.download_open))); }
        catch (ActivityNotFoundException | SecurityException ignored) {
            Toast.makeText(activity, R.string.download_error_open, Toast.LENGTH_LONG).show();
        }
    }

    void handleIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra("show_downloads", false)) {
            intent.removeExtra("show_downloads");
            showDownloads();
        }
    }
    void restore(Bundle state) {
        if (state == null) return;
        pendingUrl = state.getString("mp4_pending_url");
        pendingTitle = state.getString("mp4_pending_title");
        pendingHeight = state.getInt("mp4_pending_height", 360);
        pickerPending = state.getBoolean("mp4_picker_pending", false);
    }
    void save(Bundle state) {
        state.putString("mp4_pending_url", pendingUrl);
        state.putString("mp4_pending_title", pendingTitle);
        state.putInt("mp4_pending_height", pendingHeight);
        state.putBoolean("mp4_picker_pending", pickerPending);
    }
    void resume() { handler.removeCallbacks(tick); tick.run(); }
    void pause() { handler.removeCallbacks(tick); }
    void destroy() { pause(); if (downloadsDialog != null) downloadsDialog.dismiss(); }
}
