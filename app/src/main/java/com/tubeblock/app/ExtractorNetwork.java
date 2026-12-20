package com.tubeblock.app;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** HTTPS only, default certificate verification, no WebView cookies/account credentials. */
class ExtractorNetwork extends Downloader {
    // NewPipe parses desktop WEB metadata. Match its downloader's default rather than requesting
    // mobile HTML; player-specific User-Agent headers still override this value below.
    static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) "
            + "Gecko/20100101 Firefox/140.0";
    final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile HttpURLConnection active;
    private final ArrayDeque<String> requests = new ArrayDeque<>();

    private synchronized void record(String entry) {
        if (requests.size() == 10) requests.removeFirst();
        requests.addLast(entry);
    }

    synchronized String requestSummary() { return String.join("\n", requests); }

    static String endpoint(String value, String method) {
        String verb = "GET".equals(method) || "POST".equals(method) || "HEAD".equals(method) ? method : "OTHER";
        if (!DownloadRules.allowedUrl(value, false)) return verb + " UNAPPROVED_ENDPOINT";
        try {
            URL url = new URL(value);
            String host = url.getHost().toLowerCase(java.util.Locale.ROOT);
            if (host.equals("googlevideo.com") || host.endsWith(".googlevideo.com")) return verb + " MEDIA";
            String path = url.getPath();
            String category;
            if (path.equals("/youtubei/v1/visitor_id")) category = "VISITOR";
            else if (path.equals("/youtubei/v1/reel/reel_item_watch")) category = "PLAYER_REEL";
            else if (path.equals("/youtubei/v1/player")) category = "PLAYER";
            else if (path.equals("/youtubei/v1/next")) category = "NEXT";
            else if (path.equals("/sw.js")) category = "WEB_VERSION";
            else if (path.equals("/results")) category = "WEB_SEARCH";
            else if (path.startsWith("/s/player/")) category = "PLAYER_SCRIPT";
            else category = "METADATA";
            return verb + " " + (host.equals("youtubei.googleapis.com") ? "GOOGLE_API/" : "YOUTUBE/") + category;
        } catch (Exception ignored) { return verb + " UNKNOWN_ENDPOINT"; }
    }

    // Injectable connection factory for transport regression tests; URL checks stay in connect().
    HttpURLConnection openConnection(URL url) throws IOException { return (HttpURLConnection) url.openConnection(); }

    void cancel() {
        cancelled.set(true);
        HttpURLConnection connection = active;
        if (connection != null) connection.disconnect();
    }

    void checkCancelled() throws IOException {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new IOException("CANCELLED");
    }

    HttpURLConnection connect(String url, String method, Map<String, List<String>> headers,
                              byte[] body, boolean mediaOnly) throws IOException {
        boolean changedHost = false;
        for (int redirect = 0; redirect <= 3; redirect++) {
            checkCancelled();
            String label = endpoint(url, method);
            if (!DownloadRules.allowedUrl(url, mediaOnly)) {
                record(label + " REJECTED");
                throw new IOException("UNSAFE_URL");
            }
            record(label + " CONNECT");
            HttpURLConnection connection = openConnection(new URL(url));
            active = connection;
            try {
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(30000);
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setRequestMethod(method);
                connection.setRequestProperty("User-Agent", USER_AGENT);
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (headers != null) for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                    // Header overrides matter: player clients have their own User-Agent.
                    // Only extractor-generated headers are used; no browser cookies are imported.
                    String key = entry.getKey();
                    if ("Authorization".equalsIgnoreCase(key) || "Proxy-Authorization".equalsIgnoreCase(key)
                            || "Host".equalsIgnoreCase(key)) continue;
                    // An allowed redirect host still must not receive another host's cookies,
                    // referrer or extractor-specific headers. Preserve range requests for media.
                    if (changedHost && !"Range".equalsIgnoreCase(key)) continue;
                    connection.setRequestProperty(entry.getKey(), String.join(
                            entry.getKey().equalsIgnoreCase("Cookie") ? "; " : ", ", entry.getValue()));
                }
                connection.setRequestProperty("Accept-Encoding", "identity");
                if (body != null) {
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(body.length);
                    try (OutputStream out = connection.getOutputStream()) { out.write(body); }
                }
                int code = connection.getResponseCode();
                record(label + " HTTP_" + code);
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || !"GET".equals(method) && !"HEAD".equals(method))
                        throw new IOException("REDIRECT");
                    URL previous = new URL(url);
                    URL next = new URL(previous, location);
                    changedHost |= !previous.getHost().equalsIgnoreCase(next.getHost());
                    url = next.toString();
                    connection.disconnect();
                    continue;
                }
                checkCancelled();
                return connection;
            } catch (IOException | RuntimeException failure) {
                connection.disconnect();
                throw failure;
            }
        }
        throw new IOException("REDIRECT");
    }

    @Override public Response execute(Request request) throws IOException, ReCaptchaException {
        HttpURLConnection connection = connect(request.url(), request.httpMethod(), request.headers(),
                request.dataToSend(), false);
        try {
            int code = connection.getResponseCode();
            if (code == 429) throw new ReCaptchaException("YouTube requires verification", request.url());
            if (code == 401 || code == 403) throw new IOException("ACCESS");
            if (code >= 400) throw new IOException("HTTP_" + code);
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            if (!"HEAD".equals(request.httpMethod())) {
                String encoding = connection.getContentEncoding();
                if (encoding != null && !"identity".equalsIgnoreCase(encoding)
                        && !"gzip".equalsIgnoreCase(encoding)) throw new IOException("RESPONSE_FORMAT");
                try (InputStream raw = connection.getInputStream();
                     InputStream input = "gzip".equalsIgnoreCase(encoding)
                        ? new GZIPInputStream(raw) : raw) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        checkCancelled();
                        if (result.size() + read > 16 * 1024 * 1024) throw new IOException("RESPONSE_SIZE");
                        result.write(buffer, 0, read);
                    }
                }
            }
            return new Response(code, connection.getResponseMessage(), connection.getHeaderFields(),
                    result.toString(StandardCharsets.UTF_8.name()), connection.getURL().toString());
        } finally { connection.disconnect(); }
    }
}
