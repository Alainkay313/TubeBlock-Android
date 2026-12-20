package com.tubeblock.app;

import android.content.Context;

/** Process-local snapshots contain no Activity, player, or signed stream URL. */
final class PlaybackStore {
    static final class Status {
        final boolean active;
        final String phase, title, source, error, details;
        final boolean local;
        final long position, duration;
        final float speed;
        Status(boolean active, String phase, String title, String source, boolean local,
               long position, long duration, float speed, String error, String details) {
            this.active = active; this.phase = phase; this.title = title; this.source = source;
            this.local = local; this.position = position; this.duration = duration;
            this.error = error; this.details = details;
            this.speed = speed;
        }
        boolean busy() { return phase.equals("RESOLVING") || phase.equals("PREPARING") || phase.equals("SEEKING") || phase.equals("BUFFERING"); }
        boolean playing() { return phase.equals("PLAYING"); }
    }
    static volatile Status current = new Status(false, "IDLE", "", "", false, 0, 0, 1f, "", "");
    static float offlineSpeed(Context context) {
        return PlaybackSpeed.validOrNormal(context.getSharedPreferences("audio_options", Context.MODE_PRIVATE)
                .getFloat("offline_speed", 1f));
    }
    static void offlineSpeed(Context context, float speed) {
        context.getSharedPreferences("audio_options", Context.MODE_PRIVATE).edit()
                .putFloat("offline_speed", PlaybackSpeed.validOrNormal(speed)).apply();
    }
    static boolean autoEnabled(Context context) {
        return context.getSharedPreferences("audio_options", Context.MODE_PRIVATE).getBoolean("auto_background", true);
    }
    static void autoEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("audio_options", Context.MODE_PRIVATE).edit().putBoolean("auto_background", enabled).apply();
    }
    static String message(Context context, Status status) {
        if (status.error.equals("FOCUS")) return context.getString(R.string.audio_focus_wait);
        if (status.error.equals("SPEED")) return context.getString(R.string.audio_speed_unavailable, PlaybackSpeed.label(status.speed));
        switch (status.phase) {
            case "RESOLVING": case "PREPARING": case "SEEKING": case "BUFFERING": return context.getString(R.string.audio_loading);
            case "PLAYING": return context.getString(R.string.audio_playing);
            case "PAUSED": return context.getString(R.string.audio_paused);
            case "ENDED": return context.getString(R.string.audio_ended);
            case "ERROR": return context.getString(status.error.equals("START")
                    ? R.string.audio_start_error : R.string.audio_playback_error);
            default: return context.getString(R.string.audio_stopped);
        }
    }
}
