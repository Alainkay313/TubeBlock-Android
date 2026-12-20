package com.tubeblock.app;

import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.VideoStream;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.SSLHandshakeException;

public final class DownloadFailuresTest {
    private static int count;
    private static final String METADATA = "https://youtubei.googleapis.com/youtubei/v1/player?id=private-video-id";
    private static void check(boolean ok, String description) {
        count++;
        if (!ok) throw new AssertionError(description);
    }
    private interface Checked { void run() throws Exception; }
    private static void fails(String code, Checked operation) throws Exception {
        try { operation.run(); }
        catch (Exception failure) {
            check(code.equals(DownloadFailure.code(failure, "PREPARING")), "Expected " + code + ", got " + failure.getClass());
            return;
        }
        throw new AssertionError("Expected failure: " + code);
    }

    public static void main(String[] args) throws Exception {
        classification();
        transport();
        optionalFormats();
        System.out.println("Download failure/transport regression tests: " + count + " passed");
    }

    private static void classification() {
        Throwable[] causes = {new UnknownHostException("private.host"), new SSLHandshakeException("certificate"),
                new SocketTimeoutException("private URL"), new ConnectException(), new IOException("HTTP_503"),
                new ContentNotAvailableException("private title"), new NoSuchMethodError("private details"),
                new ReCaptchaException("challenge", METADATA)};
        String[] codes = {"DNS", "TLS", "CONNECTION_TIMEOUT", "CONNECTION", "HTTP_503", "ACCESS", "COMPATIBILITY", "ACCESS"};
        for (int i = 0; i < causes.length; i++) {
            Throwable wrapped = new ParsingException("Cannot parse metadata", causes[i]);
            check(codes[i].equals(DownloadFailure.code(wrapped, "PREPARING")), "Preserve nested " + codes[i]);
        }
        check("EXTRACTION".equals(DownloadFailure.code(new ParsingException("changed response"), "PREPARING")), "Parsing is not connectivity");
        check("SAVE".equals(DownloadFailure.code(new IOException("SAVE", new IOException("provider")), "SAVING")), "Save context retained");
        check("INTERNAL".equals(DownloadFailure.code(new IllegalStateException(), "PREPARING")), "Runtime failure is not connectivity");
        check("NETWORK".equals(DownloadFailure.code(new IOException("unexpected"), "PREPARING")), "Unclassified I/O remains I/O");
        Exception a = new Exception("a"), b = new Exception("b");
        a.initCause(b); b.initCause(a);
        check("INTERNAL".equals(DownloadFailure.code(a, "PREPARING")), "Cyclic cause chain terminates");
        String report = DownloadFailure.describe(new ParsingException(
                "https://example.test/?token=secret /storage/emulated/0/private.mp4 Cookie: account-secret",
                new IOException("private title")), "PREPARING", "EXTRACTION", "");
        check(!report.contains("secret") && !report.contains("private") && !report.contains("https:")
                && !report.contains("/storage/"), "No exception messages/URLs/file paths in report");
        check(report.contains("ParsingException") && report.contains("IOException") && report.contains("PREPARING"), "Useful cause/stage retained");
    }

    private static final class Connection extends HttpURLConnection {
        final byte[] body;
        final int code;
        final Map<String, List<String>> responseHeaders = new LinkedHashMap<>();
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        boolean disconnected;
        Connection(URL url, int code, byte[] body) { super(url); this.code = code; this.body = body; }
        @Override public void connect() { }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public int getResponseCode() { return code; }
        @Override public String getResponseMessage() { return "Test response"; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        @Override public OutputStream getOutputStream() { return sent; }
        @Override public Map<String, List<String>> getHeaderFields() { return responseHeaders; }
        @Override public String getHeaderField(String key) {
            return responseHeaders.entrySet().stream().filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(key))
                    .map(e -> e.getValue().get(0)).findFirst().orElse(null);
        }
    }

    private static final class Network extends ExtractorNetwork {
        final ArrayDeque<Connection> queue = new ArrayDeque<>();
        int opened;
        @Override HttpURLConnection openConnection(URL url) throws IOException {
            opened++;
            if (queue.isEmpty()) throw new IOException("Unexpected test request");
            Connection next = queue.removeFirst();
            check(url.toExternalForm().equals(next.getURL().toExternalForm()), "Expected request destination");
            return next;
        }
        Connection add(String url, int code, byte[] body) throws Exception {
            Connection next = new Connection(new URL(url), code, body);
            queue.add(next);
            return next;
        }
    }

    private static void transport() throws Exception {
        byte[] json = "{\"test\":\"فارسی\"}".getBytes(StandardCharsets.UTF_8);
        Network network = new Network();
        Connection connection = network.add(METADATA, 200, json);
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("User-Agent", List.of("player-specific-agent"));
        headers.put("Cookie", List.of("SOCS=CAE=", "consent-test=value"));
        headers.put("Authorization", List.of("private-account-token"));
        headers.put("Proxy-Authorization", List.of("private-proxy-token"));
        headers.put("Host", List.of("unrelated.example"));
        headers.put("Accept-Encoding", List.of("br"));
        Response response = network.execute(Request.newBuilder().post(METADATA, json).headers(headers).build());
        check(Arrays.equals(connection.sent.toByteArray(), json), "POST body intact");
        check("player-specific-agent".equals(connection.getRequestProperty("User-Agent")), "Player headers override default UA");
        check(connection.getRequestProperty("Authorization") == null, "Do not send account authorization");
        check(connection.getRequestProperty("Proxy-Authorization") == null
                && connection.getRequestProperty("Host") == null, "Do not override host or send proxy credentials");
        check("SOCS=CAE=; consent-test=value".equals(connection.getRequestProperty("Cookie")), "Consent headers use cookie separator");
        check("identity".equals(connection.getRequestProperty("Accept-Encoding")), "Never request unsupported compression");
        check(response.responseBody().contains("فارسی") && connection.disconnected, "UTF-8 preserved and connection closed");
        String report = network.requestSummary();
        check(report.contains("GOOGLE_API/PLAYER HTTP_200") && !report.contains("private-video-id")
                && !report.contains("account-token") && !report.contains("consent-test"), "Request trace contains no queries or credentials");

        Network desktop = new Network();
        Connection web = desktop.add("https://www.youtube.com/sw.js", 200, json);
        desktop.get("https://www.youtube.com/sw.js");
        check(web.getRequestProperty("User-Agent").contains("Windows NT")
                && !web.getRequestProperty("User-Agent").contains("Mobile"), "Metadata default matches desktop parser");

        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) { gzip.write(json); }
        Network gzip = new Network();
        Connection gz = gzip.add(METADATA, 200, compressed.toByteArray());
        gz.responseHeaders.put("Content-Encoding", List.of("gzip"));
        check(gzip.get(METADATA).responseBody().contains("فارسی"), "Gzip fallback decoded");
        Network unsupported = new Network();
        Connection encoded = unsupported.add(METADATA, 200, json);
        encoded.responseHeaders.put("Content-Encoding", List.of("br"));
        fails("RESPONSE_FORMAT", () -> unsupported.get(METADATA));

        for (int code : new int[]{401, 403, 429, 500}) {
            Network failed = new Network();
            Connection error = failed.add(METADATA, code, json);
            fails(code == 500 ? "HTTP_500" : "ACCESS", () -> failed.get(METADATA));
            check(failed.opened == 1 && error.disconnected, "Denial/server error is closed and not retried");
        }
        Network redirected = new Network();
        Connection redirect = redirected.add("https://www.youtube.com/old", 302, new byte[0]);
        redirect.responseHeaders.put("Location", List.of("/sw.js"));
        redirected.add("https://www.youtube.com/sw.js", 200, json);
        check(redirected.get("https://www.youtube.com/old").latestUrl().equals("https://www.youtube.com/sw.js"), "Valid redirect updates response URL");
        Network crossHost = new Network();
        headers.put("Range", List.of("bytes=0-1023"));
        headers.put("Referer", List.of("https://www.youtube.com/watch?v=private-id"));
        headers.put("X-Visitor", List.of("private-visitor"));
        Connection origin = crossHost.add(METADATA, 302, new byte[0]);
        origin.responseHeaders.put("Location", List.of("https://www.youtube.com/page"));
        Connection page = crossHost.add("https://www.youtube.com/page", 200, json);
        crossHost.connect(METADATA, "GET", headers, null, false).disconnect();
        check(origin.disconnected && page.disconnected, "All connections closed across hosts");
        check(page.getRequestProperty("Cookie") == null && page.getRequestProperty("Referer") == null
                && page.getRequestProperty("X-Visitor") == null, "Strip per-host request headers on redirect");
        check("bytes=0-1023".equals(page.getRequestProperty("Range")), "Range preserved across hosts");
        Network sameHost = new Network();
        Connection old = sameHost.add(METADATA, 307, new byte[0]);
        old.responseHeaders.put("Location", List.of("/new"));
        Connection moved = sameHost.add("https://youtubei.googleapis.com/new", 200, json);
        sameHost.connect(METADATA, "GET", headers, null, false).disconnect();
        check("private-visitor".equals(moved.getRequestProperty("X-Visitor")), "Same-host headers retained");
        Network unsafe = new Network();
        Connection bad = unsafe.add(METADATA, 302, new byte[0]);
        bad.responseHeaders.put("Location", List.of("https://evil.test/?token=secret"));
        fails("UNSAFE_URL", () -> unsafe.get(METADATA));
        check(unsafe.opened == 1 && !unsafe.requestSummary().contains("secret")
                && !unsafe.requestSummary().contains("evil.test"), "Redirect checked before connection and redacted");
        Network cancelled = new Network();
        cancelled.cancel();
        fails("CANCELLED", () -> cancelled.get(METADATA));
        check(cancelled.opened == 0, "Cancellation stops before network");
    }

    private static VideoStream video(String resolution, boolean only) {
        return new VideoStream.Builder().setId("18").setContent("https://rr1.googlevideo.com/videoplayback", true)
                .setMediaFormat(MediaFormat.MPEG_4).setResolution(resolution).setIsVideoOnly(only).build();
    }
    private static void optionalFormats() throws Exception {
        VideoStream combined = video("360p", false), adaptive = video("720p", true);
        Mp4Resolver.Formats<VideoStream> brokenVideo = () -> { throw new ParsingException("optional format changed"); };
        Mp4Resolver.Formats<AudioStream> brokenAudio = () -> { throw new AssertionError("Unused audio parsed"); };
        ExtractorNetwork network = new ExtractorNetwork();
        Mp4Resolver.Selection small = Mp4Resolver.selectFormats(() -> List.of(combined), brokenVideo, brokenAudio, 360, network);
        check(small.video == combined && small.audio == null, "360p combined MP4 succeeds without optional audio extraction");
        Mp4Resolver.Selection fallback = Mp4Resolver.selectFormats(() -> List.of(combined), brokenVideo, brokenAudio, 720, network);
        check(fallback.video == combined && fallback.audio == null, "Optional format parse failure retains combined MP4");
        AudioStream audio = new AudioStream.Builder().setId("140").setContent("https://rr1.googlevideo.com/videoplayback", true)
                .setMediaFormat(MediaFormat.M4A).setAudioTrackType(AudioTrackType.ORIGINAL).setAverageBitrate(128).build();
        Mp4Resolver.Selection high = Mp4Resolver.selectFormats(() -> List.of(combined), () -> List.of(adaptive),
                () -> List.of(audio), 720, network);
        check(high.video == adaptive && high.audio == audio, "720p pairs original audio");
        Mp4Resolver.Selection noAudio = Mp4Resolver.selectFormats(() -> List.of(combined), () -> List.of(adaptive),
                List::of, 720, network);
        check(noAudio.video == combined && noAudio.audio == null, "Missing audio uses combined stream, never silent adaptive");
        fails("NO_MP4", () -> Mp4Resolver.selectFormats(List::of, () -> List.of(adaptive), List::of, 720, network));
        fails("ACCESS", () -> Mp4Resolver.selectFormats(() -> List.of(combined),
                () -> { throw new ContentNotAvailableException("restricted"); }, brokenAudio, 720, network));
        fails("DNS", () -> Mp4Resolver.selectFormats(() -> List.of(combined),
                () -> { throw new ParsingException("wrapped network failure", new UnknownHostException()); }, brokenAudio, 720, network));
        network.cancel();
        fails("CANCELLED", () -> Mp4Resolver.selectFormats(() -> List.of(combined), brokenVideo, brokenAudio, 360, network));
    }
}
