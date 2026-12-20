package com.tubeblock.app;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Pattern;

/** Converts video page URLs to a minimal, trusted URL for an official-app handoff. */
final class YouTubeLinks {
    static final String OFFICIAL_PACKAGE = "com.google.android.youtube";
    static final String OFFICIAL_HOME = "https://www.youtube.com/";
    static final String STORE_URL =
            "https://play.google.com/store/apps/details?id=com.google.android.youtube";
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");

    private YouTubeLinks() { }

    static String canonicalVideoUrl(String input) {
        if (input == null || input.length() > 8192) return null;
        try {
            URI uri = new URI(input.trim());
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                return null;
            }
            if (uri.getHost() == null || uri.getRawUserInfo() != null) return null;
            int standardPort = "https".equalsIgnoreCase(scheme) ? 443 : 80;
            if (uri.getPort() != -1 && uri.getPort() != standardPort) return null;

            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getRawPath();
            String videoId = null;
            if ("youtu.be".equals(host)) {
                videoId = singlePathId(path, "/");
            } else if ("youtube.com".equals(host) || "www.youtube.com".equals(host)
                    || "m.youtube.com".equals(host) || "music.youtube.com".equals(host)) {
                if ("/watch".equals(path) || "/watch/".equals(path)) {
                    videoId = videoIdFromQuery(uri.getRawQuery());
                } else {
                    if ("/embed/videoseries".equals(path) || "/embed/videoseries/".equals(path)
                            || "/embed/live_stream".equals(path) || "/embed/live_stream/".equals(path)) {
                        return null; // These are playlist/channel routes, not individual IDs.
                    }
                    for (String prefix : new String[]{"/shorts/", "/live/", "/embed/"}) {
                        videoId = singlePathId(path, prefix);
                        if (videoId != null) break;
                    }
                }
            }
            if (videoId == null || !VIDEO_ID.matcher(videoId).matches()) return null;
            // Do not forward tracking parameters, credentials, fragments or redirect URLs.
            return "https://www.youtube.com/watch?v=" + videoId;
        } catch (URISyntaxException | IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String singlePathId(String path, String prefix) {
        if (path == null || !path.startsWith(prefix)) return null;
        String value = path.substring(prefix.length());
        if (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return VIDEO_ID.matcher(value).matches() ? value : null;
    }

    private static String videoIdFromQuery(String query) {
        if (query == null) return null;
        String value = null;
        for (String field : query.split("&")) {
            int equals = field.indexOf('=');
            if (equals < 0) continue;
            String key = decode(field.substring(0, equals));
            if ("v".equals(key)) {
                if (value != null) return null; // Reject ambiguous duplicate IDs.
                value = decode(field.substring(equals + 1));
            }
        }
        return value;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
