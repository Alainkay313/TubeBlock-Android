package com.tubeblock.app;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

/** Small, validated snapshot; no JavaScript bridge is exposed to web pages. */
final class WebPlaybackSnapshot {
    final String url;
    final long position;
    final boolean playing;
    WebPlaybackSnapshot(String url, long position, boolean playing) {
        this.url = url; this.position = position; this.playing = playing;
    }

    static WebPlaybackSnapshot parse(String raw, String currentUrl) {
        if (raw == null || raw.length() > 4096) return null;
        try {
            Object value = JsonParser.any().from(raw);
            if (value instanceof String) value = JsonParser.any().from((String) value);
            if (!(value instanceof JsonObject)) return null;
            JsonObject object = (JsonObject) value;
            String current = YouTubeLinks.canonicalVideoUrl(currentUrl);
            String candidate = YouTubeLinks.canonicalVideoUrl(object.getString("url"));
            if (current == null || !current.equals(candidate)) return null;
            // Never transfer ads, muted previews, live content, ended or explicitly paused video.
            boolean playing = object.getBoolean("playing") && !object.getBoolean("ended") && !object.getBoolean("ad")
                    && !object.getBoolean("muted") && !object.getBoolean("live");
            return new WebPlaybackSnapshot(current, object.getBoolean("ended") || object.getBoolean("ad") ? 0
                    : PlaybackPolicy.fromSeconds(object.getDouble("position", 0)), playing);
        } catch (Exception ignored) { return null; }
    }
}
