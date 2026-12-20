package com.tubeblock.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.UUID;
import java.util.HashSet;

final class DownloadStore {
    private static final String SESSION = UUID.randomUUID().toString();

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("mp4_downloads", Context.MODE_PRIVATE);
    }

    static boolean active(Context context) {
        SharedPreferences prefs = prefs(context);
        return prefs.getBoolean("active", false) && SESSION.equals(prefs.getString("session", ""));
    }

    static synchronized String begin(Context context, Uri destination, String title) {
        if (active(context)) return null;
        String id = UUID.randomUUID().toString();
        if (!prefs(context).edit().putString("job", id).putString("session", SESSION)
                .putBoolean("active", true).putString("state", "PREPARING").putInt("progress", -1)
                .putString("title", title).putString("pending_uri", destination.toString())
                .putString("error", "").remove("details").commit()) {
            prefs(context).edit().putBoolean("active", false).putString("state", "FAILED")
                    .putString("error", "SPACE").remove("pending_uri").apply();
            return null;
        }
        return id;
    }

    static void progress(Context context, String job, String state, int percent, String title) {
        SharedPreferences prefs = prefs(context);
        if (!job.equals(prefs.getString("job", ""))) return;
        prefs.edit().putString("state", state).putInt("progress", percent).putString("title", title).apply();
    }

    static synchronized void finish(Context context, String job, String state, String error,
                                    Uri saved, String title) {
        finish(context, job, state, error, saved, title, "");
    }

    static synchronized void finish(Context context, String job, String state, String error,
                                    Uri saved, String title, String details) {
        SharedPreferences prefs = prefs(context);
        if (!job.equals(prefs.getString("job", ""))) return;
        SharedPreferences.Editor edit = prefs.edit().putBoolean("active", false).putString("state", state)
                .putString("error", error).putString("title", title).remove("pending_uri").putInt("progress", -1)
                .putString("details", details.isEmpty() ? "" : version(context) + details);
        if (saved != null) {
            try {
                JSONArray entries = history(context);
                JSONArray updated = new JSONArray();
                HashSet<String> seen = new HashSet<>();
                seen.add(saved.toString());
                updated.put(new JSONObject().put("uri", saved.toString()).put("title", title)
                        .put("time", System.currentTimeMillis()));
                for (int i = 0; i < entries.length(); i++) {
                    JSONObject entry = entries.optJSONObject(i);
                    if (entry == null) continue;
                    String link = entry.optString("uri", "");
                    if (link.isEmpty() || !seen.add(link)) continue;
                    if (updated.length() < 50) updated.put(entry);
                    else release(context, Uri.parse(link));
                }
                edit.putString("history", updated.toString());
            } catch (org.json.JSONException ignored) { }
        }
        edit.commit();
        // Playback needs read access only. Drop the persisted write grant after export.
        if (saved != null) release(context, saved, Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    }

    static JSONArray history(Context context) {
        try { return new JSONArray(prefs(context).getString("history", "[]")); }
        catch (org.json.JSONException ignored) { return new JSONArray(); }
    }

    static boolean contains(Context context, Uri uri) {
        JSONArray entries = history(context);
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry != null && uri.toString().equals(entry.optString("uri"))) return true;
        }
        return false;
    }

    /** Only unlink a history record. The user's MP4 always stays in the chosen folder. */
    static synchronized boolean forget(Context context, Uri uri) {
        SharedPreferences prefs = prefs(context);
        if (uri.toString().equals(prefs.getString("pending_uri", ""))) return false;
        JSONArray entries = history(context);
        JSONArray updated = new JSONArray();
        boolean removed = false, latest = false;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            if (uri.toString().equals(entry.optString("uri"))) {
                removed = true;
                if (i == 0) latest = true;
            } else updated.put(entry);
        }
        if (!removed) return false;
        SharedPreferences.Editor edit = prefs.edit().putString("history", updated.toString());
        if (latest && "COMPLETE".equals(prefs.getString("state", ""))) {
            edit.remove("title").putString("state", "IDLE");
            DownloadService.clearNotice(context);
        }
        boolean persisted = edit.commit();
        release(context, uri);
        return persisted;
    }

    private static String version(Context context) {
        String name = "unknown";
        try { name = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        return "TubeBlock " + name + "\nAndroid API: " + android.os.Build.VERSION.SDK_INT
                + "\nExtractor: v0.26.5\n";
    }

    static synchronized void recoverInterrupted(Context context) {
        SharedPreferences prefs = prefs(context);
        if (!prefs.getBoolean("active", false) || SESSION.equals(prefs.getString("session", ""))) return;
        String uri = prefs.getString("pending_uri", "");
        String oldJob = prefs.getString("job", "");
        prefs.edit().putBoolean("active", false).putString("state", "FAILED")
                .putString("error", "INTERRUPTED").putString("details", version(context)
                        + "Stage: PROCESS_EXIT\nError: INTERRUPTED").remove("pending_uri").commit();
        // A nonempty document could have finished saving just before process death.
        // Leave those in the user's folder, even if no history entry was committed.
        Context application = context.getApplicationContext();
        new Thread(() -> {
            if (!uri.isEmpty()) discard(application, Uri.parse(uri));
            if (oldJob.matches("[a-f0-9-]{36}")) {
                java.io.File directory = new java.io.File(new java.io.File(application.getNoBackupFilesDir(), "mp4_work"), oldJob);
                for (String name : new String[]{"video.part", "audio.part", "ready.mp4"}) new java.io.File(directory, name).delete();
                directory.delete();
            }
        }, "TubeBlock-recover").start();
    }

    static boolean discard(Context context, Uri uri) {
        return discard(context, uri, false);
    }

    static boolean discard(Context context, Uri uri, boolean wrotePartial) {
        if (uri == null || !"content".equals(uri.getScheme())) return false;
        if (contains(context, uri)) return false;
        boolean removed = false;
        try {
            if (!wrotePartial) {
                try (ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
                    if (file == null || file.getStatSize() != 0) return false;
                }
            }
            removed = DocumentsContract.deleteDocument(context.getContentResolver(), uri);
        }
        catch (Exception ignored) { }
        finally { release(context, uri); }
        return removed;
    }

    private static void release(Context context, Uri uri) {
        release(context, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    }

    private static void release(Context context, Uri uri, int flags) {
        try { context.getContentResolver().releasePersistableUriPermission(uri, flags); }
        catch (SecurityException | IllegalArgumentException ignored) { }
    }

    static String status(Context context) {
        SharedPreferences prefs = prefs(context);
        String state = prefs.getString("state", "IDLE");
        int resource;
        switch (state) {
            case "PREPARING": resource = R.string.download_preparing; break;
            case "VIDEO": resource = R.string.download_video; break;
            case "AUDIO": resource = R.string.download_audio; break;
            case "MUXING": resource = R.string.download_muxing; break;
            case "SAVING": resource = R.string.download_saving; break;
            case "COMPLETE": resource = R.string.download_complete; break;
            case "CANCELLED": resource = R.string.download_cancelled; break;
            case "FAILED": return context.getString(errorResource(prefs.getString("error", "")));
            default: resource = R.string.download_idle;
        }
        int progress = prefs.getInt("progress", -1);
        return context.getString(resource) + (active(context) && progress >= 0 ? " · " + progress + "%" : "");
    }

    private static int errorResource(String error) {
        if (error.startsWith("HTTP_")) return R.string.download_error_server;
        switch (error) {
            case "ACCESS": return R.string.download_error_access;
            case "LIVE": return R.string.download_error_live;
            case "NO_MP4": case "TRACKS": return R.string.download_error_format;
            case "SPACE": case "SIZE": return R.string.download_error_space;
            case "INCOMPLETE": return R.string.download_error_incomplete;
            case "SAVE": return R.string.download_error_save;
            case "INTERRUPTED": case "TIMEOUT": return R.string.download_error_interrupted;
            case "CLEANUP": return R.string.download_error_cleanup;
            case "DNS": return R.string.download_error_dns;
            case "TLS": return R.string.download_error_tls;
            case "CONNECTION_TIMEOUT": return R.string.download_error_timeout;
            case "CONNECTION": return R.string.download_error_connection;
            case "EXTRACTION": case "RESPONSE_FORMAT": case "RESPONSE_SIZE":
                return R.string.download_error_extraction;
            case "COMPATIBILITY": case "INTERNAL": return R.string.download_error_internal;
            case "UNSAFE_URL": case "REDIRECT": return R.string.download_error_endpoint;
            case "VIDEO_URL": return R.string.download_no_video;
            default: return R.string.download_error_network;
        }
    }
}
