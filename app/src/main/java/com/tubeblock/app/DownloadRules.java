package com.tubeblock.app;

import java.net.URI;
import java.util.Locale;

/** Pure rules shared by the downloader and host-side regression tests. */
final class DownloadRules {
    static final long MAX_STREAM_BYTES = 2L * 1024 * 1024 * 1024;
    static final long SPACE_RESERVE = 32L * 1024 * 1024;

    private DownloadRules() { }

    // An MP4 edit list can put AAC encoder priming frames before presentation time zero.
    static boolean isAudioPreroll(boolean video, long written, long timeUs) {
        return !video && written == 0 && timeUs < 0 && timeUs >= -100_000L;
    }

    static boolean allowedUrl(String value, boolean mediaOnly) {
        if (value == null || value.length() > 32768) return false;
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            if (host.equals("googlevideo.com") || host.endsWith(".googlevideo.com")) return true;
            return !mediaOnly && (host.equals("youtube.com") || host.endsWith(".youtube.com")
                    || host.equals("youtubei.googleapis.com")
                    || host.equals("ytimg.com") || host.endsWith(".ytimg.com"));
        } catch (Exception ignored) { return false; }
    }

    static int resolutionHeight(String resolution) {
        if (resolution == null || !resolution.matches("[1-9][0-9]{1,3}p(?:[0-9]{2,3})?")) return 0;
        return Integer.parseInt(resolution.substring(0, resolution.indexOf('p')));
    }

    static String filename(String title, String id) {
        String clean = title == null ? "" : title.replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\:*?\"<>|]", " ")
                .replaceAll("\\s+", " ").trim().replaceAll("^\\.+|\\.+$", "");
        if (clean.isEmpty()) clean = "TubeBlock";
        if (clean.codePointCount(0, clean.length()) > 70)
            clean = clean.substring(0, clean.offsetByCodePoints(0, 70)).trim();
        String suffix = id != null && id.matches("[A-Za-z0-9_-]{11}") ? "-" + id : "";
        return clean + suffix + ".mp4";
    }

    static void checkLength(long bytes) throws java.io.IOException {
        if (bytes <= 0 || bytes > MAX_STREAM_BYTES) throw new java.io.IOException("SIZE");
    }

    static int percent(long done, long total) {
        if (total <= 0) return -1;
        return (int) Math.max(0, Math.min(100, (double) done * 100 / total));
    }
}
