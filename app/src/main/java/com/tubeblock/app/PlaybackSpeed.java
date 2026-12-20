package com.tubeblock.app;

/** Desired rate is separate from the applied rate: setting MediaPlayer params can start audio. */
final class PlaybackSpeed {
    private static final float[] VALUES = {.75f, 1f, 1.25f, 1.5f, 1.75f, 2f};
    private static final String[] LABELS = {"0.75×", "1×", "1.25×", "1.5×", "1.75×", "2×"};
    private float selected = 1f, applied = 1f;

    interface Applier { void apply(float value); }

    static int index(float value) {
        for (int i = 0; i < VALUES.length; i++) if (value == VALUES[i]) return i;
        return -1;
    }
    static float value(int index) { return VALUES[index]; }
    static String[] labels() { return LABELS.clone(); }
    static String label(float value) { return LABELS[index(validOrNormal(value))]; }
    static float validOrNormal(float value) { return index(value) < 0 ? 1f : value; }
    float selected() { return selected; }
    float applied() { return applied; }
    void reset(float remembered) { selected = validOrNormal(remembered); applied = 1f; }
    boolean select(float value) {
        if (index(value) < 0) return false;
        selected = value;
        return true;
    }
    boolean applyWhilePlaying(boolean safeToPlay, Applier player) {
        // Never touch native params while paused, preparing, seeking, or without focus.
        if (!safeToPlay || selected == applied) return true;
        try {
            player.apply(selected);
            applied = selected;
            return true;
        } catch (IllegalArgumentException unsupported) {
            selected = applied;
            return false;
        }
    }
}
