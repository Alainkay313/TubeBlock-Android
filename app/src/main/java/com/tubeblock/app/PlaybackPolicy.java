package com.tubeblock.app;

/** Pure playback intent state. Async results can never revive a stopped/replaced track. */
final class PlaybackPolicy {
    private long generation;
    boolean prepared, wantsPlay, resumeOnFocus;

    long begin() {
        generation++;
        prepared = false;
        wantsPlay = true;
        resumeOnFocus = false;
        return generation;
    }
    boolean current(long token) { return token == generation; }
    boolean prepared(long token) {
        if (!current(token)) return false;
        prepared = true;
        return true;
    }
    void play() { wantsPlay = true; resumeOnFocus = false; }
    void pause() { wantsPlay = false; resumeOnFocus = false; }
    void focusLost(boolean temporary) {
        resumeOnFocus = temporary && (resumeOnFocus || wantsPlay);
        wantsPlay = false;
    }
    boolean focusGained() {
        if (resumeOnFocus) wantsPlay = true;
        resumeOnFocus = false;
        return prepared && wantsPlay;
    }
    void stop() { generation++; prepared = false; pause(); }

    static long position(long requested, long duration) {
        long cap = duration > 0 ? Math.max(0, duration - 1) : Integer.MAX_VALUE - 1L;
        return Math.max(0, Math.min(requested, cap));
    }
    static long fromSeconds(double seconds) {
        return Double.isFinite(seconds) && seconds > 0
                ? (long) Math.min(seconds * 1000, Integer.MAX_VALUE - 1L) : 0;
    }
}
