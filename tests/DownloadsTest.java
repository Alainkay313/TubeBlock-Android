package com.tubeblock.app;

import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.stream.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.*;

public final class DownloadsTest {
    private static int count;
    private static final String MEDIA = "https://rr1---sn-example.googlevideo.com/videoplayback?itag=18";
    private static void check(boolean ok, String name) {
        count++;
        if (!ok) throw new AssertionError(name);
    }
    private interface Checked { void run() throws Exception; }
    private static void fails(Checked code, String name) throws Exception {
        try { code.run(); } catch (IOException expected) { check(true, name); return; }
        throw new AssertionError("Expected failure: " + name);
    }
    public static void main(String[] args) throws Exception {
        check(DownloadRules.isAudioPreroll(false, 0, -21_333), "Leading AAC encoder delay");
        check(!DownloadRules.isAudioPreroll(false, 0, 0), "Keep the first audible packet");
        check(!DownloadRules.isAudioPreroll(true, 0, -21_333), "Never discard a video keyframe");
        check(!DownloadRules.isAudioPreroll(false, 1, -21_333), "Reject negative time mid-track");
        check(!DownloadRules.isAudioPreroll(false, 0, -100_001), "Reject implausible preroll");
        for (String url : new String[]{MEDIA, "https://googlevideo.com/file", "https://RR1.GOOGLEVIDEO.COM:443/file"})
            check(DownloadRules.allowedUrl(url, true), "Valid media host");
        for (String url : new String[]{null, "http://rr1.googlevideo.com/file", "https://googlevideo.com.evil.test/f",
                "https://evilgooglevideo.com/f", "https://127.0.0.1/f", "file:///tmp/movie.mp4", "https://[::1]/f",
                "https://googlevideo.com@evil.test/f", "https://user@rr1.googlevideo.com/f", "https://rr1.googlevideo.com:80/f",
                "https://www.youtube.com/watch?v=123", "https://rr1.googlevideo.com\\@evil.test/f", "https://rr1.googlevideo.com./f"})
            check(!DownloadRules.allowedUrl(url, true), "Reject unsafe media host");
        check(DownloadRules.allowedUrl("https://www.youtube.com/s/player/base.js", false), "Player metadata host");
        check(DownloadRules.allowedUrl("https://youtubei.googleapis.com/youtubei/v1/player", false), "Player API host");
        check(!DownloadRules.allowedUrl("https://storage.googleapis.com/private", false), "Unrelated Google API rejected");
        check(DownloadRules.resolutionHeight("720p60") == 720, "60 fps resolution");
        check(DownloadRules.resolutionHeight("360p") == 360, "Standard resolution");
        check(DownloadRules.resolutionHeight("garbage") == 0, "Unknown resolution");
        check(DownloadRules.resolutionHeight("9999999999999999999p") == 0, "Overflow resolution");
        String safe = DownloadRules.filename("../folder\\evil\u202E\n:title?", "AbC_def-123");
        check(!safe.contains("/") && !safe.contains("\\") && !safe.contains("\u202E") && !safe.contains(":"), "Safe filename");
        check(safe.endsWith("-AbC_def-123.mp4"), "Real extension and stable id");
        check(DownloadRules.filename("..", null).equals("TubeBlock.mp4"), "Empty title fallback");
        check(DownloadRules.filename("پادکست فارسی", null).contains("پادکست"), "Persian filename preserved");
        check(DownloadRules.filename(String.join("", Collections.nCopies(100, "🎧")), null).codePointCount(0,
                DownloadRules.filename(String.join("", Collections.nCopies(100, "🎧")), null).length()) == 74, "Unicode-safe length");
        check(DownloadRules.percent(5, 10) == 50 && DownloadRules.percent(1, -1) == -1
                && DownloadRules.percent(Long.MAX_VALUE, Long.MAX_VALUE) == 100, "Progress without overflow");
        check(Arrays.equals(MediaTransfer.parseRange("bytes 5-9/10", 5, 20), new long[]{5, 10}), "Valid range");
        for (String range : new String[]{"bytes 6-9/10", "bytes 5-10/10", "bytes 5-4/10", "bytes 5-9/*",
                "bytes 5-9/9999999999999999999999999", "bytes 5-9/3000000000", "bytes 5-19/30", "", "bytes -5-9/10"})
            fails(() -> MediaTransfer.parseRange(range, 5, 15), "Bad/oversize range");
        testSelection();
        testTransfer();
        testStorage();
        System.out.println("Download regression tests: " + count + " passed");
    }

    private static VideoStream video(String resolution, boolean only, MediaFormat format) {
        return new VideoStream.Builder().setId("test").setContent(MEDIA, true).setMediaFormat(format)
                .setResolution(resolution).setIsVideoOnly(only).build();
    }
    private static AudioStream audio(MediaFormat format, AudioTrackType type) {
        return new AudioStream.Builder().setId("test").setContent(MEDIA, true).setMediaFormat(format)
                .setAverageBitrate(128).setAudioTrackType(type).build();
    }
    private static void testSelection() {
        VideoStream v360 = video("360p", false, MediaFormat.MPEG_4);
        VideoStream v720 = video("720p", true, MediaFormat.MPEG_4);
        VideoStream v1080 = video("1080p", true, MediaFormat.MPEG_4);
        List<VideoStream> list = Arrays.asList(v1080, v720, v360);
        check(Mp4Resolver.chooseVideo(list, 360, true) == v360, "Respect data-saving cap");
        check(Mp4Resolver.chooseVideo(list, 720, true) == v720, "Pair adaptive video with audio");
        check(Mp4Resolver.chooseVideo(list, 720, false) == v360, "Never pick silent video");
        check(Mp4Resolver.chooseVideo(Collections.singletonList(v720), 720, false) == null, "No silent fallback");
        check(Mp4Resolver.chooseVideo(Collections.singletonList(v1080), 360, true) == null, "No unexpected large fallback");
        check(Mp4Resolver.chooseVideo(Collections.singletonList(video("720p", false, MediaFormat.WEBM)), 720, true) == null,
                "Do not rename WebM to MP4");
        VideoStream combined = video("720p", false, MediaFormat.MPEG_4);
        check(Mp4Resolver.chooseVideo(Arrays.asList(v720, combined), 720, true) == combined, "Prefer combined at equal quality");
        AudioStream original = audio(MediaFormat.M4A, AudioTrackType.ORIGINAL);
        check(Mp4Resolver.chooseAudio(Arrays.asList(audio(MediaFormat.M4A, AudioTrackType.DUBBED), original)) == original,
                "Original podcast language");
        check(Mp4Resolver.chooseAudio(Collections.singletonList(audio(MediaFormat.WEBMA_OPUS, AudioTrackType.ORIGINAL))) == null,
                "Unsupported audio container rejected");
        check(Mp4Resolver.chooseAudio(Collections.singletonList(audio(MediaFormat.M4A, AudioTrackType.DESCRIPTIVE))) == null,
                "No silent switch to descriptive audio");
    }

    private static final class FakeNetwork extends ExtractorNetwork {
        final byte[] data = new byte[111];
        final String mode;
        int requests;
        FakeNetwork(String mode) { this.mode = mode; new Random(5).nextBytes(data); }
        @Override HttpURLConnection connect(String url, String method, Map<String, List<String>> headers,
                                              byte[] body, boolean mediaOnly) throws IOException {
            checkCancelled();
            requests++;
            String range = headers.get("Range").get(0);
            int start = Integer.parseInt(range.substring(6, range.indexOf('-')));
            boolean full = mode.equals("full") || mode.equals("unknown");
            int end = full ? data.length - 1 : Math.min(start + 16, data.length - 1);
            byte[] response = Arrays.copyOfRange(data, start, end + 1);
            return new HttpURLConnection(new URL(MEDIA)) {
                @Override public void disconnect() { }
                @Override public boolean usingProxy() { return false; }
                @Override public void connect() { }
                @Override public int getResponseCode() { return mode.equals("denied") ? 403 : full ? 200 : 206; }
                @Override public String getContentType() { return mode.equals("html") ? "text/html" : "video/mp4"; }
                @Override public String getContentEncoding() { return mode.equals("encoded") ? "gzip" : null; }
                @Override public long getContentLengthLong() { return mode.equals("unknown") ? -1 : response.length; }
                @Override public String getHeaderField(String name) {
                    return "Content-Range".equals(name) ? "bytes " + (mode.equals("gap") ? start + 1 : start) + "-" + end + "/" + data.length : null;
                }
                @Override public InputStream getInputStream() {
                    return new ByteArrayInputStream(mode.equals("truncated") ? Arrays.copyOf(response, response.length - 1) : response);
                }
            };
        }
    }

    private static void testStorage() throws Exception {
        byte[] sample = new byte[1234];
        File tight = new File(".") {
            @Override public long getUsableSpace() { return DownloadRules.SPACE_RESERVE + sample.length; }
        };
        ExtractorNetwork network = new ExtractorNetwork();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MediaTransfer.Progress ignore = (done, total) -> { };
        check(MediaTransfer.copy(new ByteArrayInputStream(sample), out, 0, sample.length, sample.length,
                tight, false, network, ignore) == sample.length, "A local copy needs space for one file");
        out.reset();
        fails(() -> MediaTransfer.copy(new ByteArrayInputStream(sample), out, 0, -1, -1,
                tight, true, network, ignore), "Unknown response must leave room for remuxing");
        check(out.size() == 0, "Insufficient space detected before first write");
        fails(() -> MediaTransfer.copy(new ByteArrayInputStream(sample), out, 0, -1, Long.MAX_VALUE,
                tight, false, network, ignore), "Impossible length rejected without overflow");
        byte[] bytes = new byte[1_500_000];
        // No read ends on the exact 1 MiB boundary. Recheck once it is crossed.
        InputStream partial = new ByteArrayInputStream(bytes) {
            @Override public int read(byte[] b, int offset, int len) {
                return super.read(b, offset, Math.min(17003, len));
            }
        };
        File filling = new File(".") {
            int calls;
            @Override public long getUsableSpace() { return calls++ == 0 ? Long.MAX_VALUE : 0; }
        };
        fails(() -> MediaTransfer.copy(partial, out, 0, -1, -1, filling, false, network, ignore),
                "Unknown length short reads recheck storage");
        check(out.size() >= 1024 * 1024 && out.size() < bytes.length, "Copy stopped at next free space check");
    }

    private static void testTransfer() throws Exception {
        File directory = Files.createTempDirectory("tubeblock-test-").toFile();
        File output = new File(directory, "test.part");
        try {
            for (String mode : new String[]{"ranges", "full", "unknown"}) {
                FakeNetwork network = new FakeNetwork(mode);
                MediaTransfer.download(MEDIA, mode.equals("unknown") ? -1 : network.data.length, output, network, (done, total) -> { });
                check(Arrays.equals(network.data, Files.readAllBytes(output.toPath())), "Complete transfer: " + mode);
                if (mode.equals("ranges")) check(network.requests == 7, "All validated ranges joined");
            }
            for (String mode : new String[]{"denied", "html", "encoded", "gap", "truncated"}) {
                FakeNetwork network = new FakeNetwork(mode);
                fails(() -> MediaTransfer.download(MEDIA, network.data.length, output, network, (done, total) -> { }),
                        "Reject failed response: " + mode);
            }
            FakeNetwork mismatch = new FakeNetwork("ranges");
            fails(() -> MediaTransfer.download(MEDIA, 112, output, mismatch, (done, total) -> { }), "Expected size mismatch");
            FakeNetwork cancelled = new FakeNetwork("ranges");
            cancelled.cancel();
            Files.write(output.toPath(), new byte[]{5});
            fails(() -> MediaTransfer.download(MEDIA, 111, output, cancelled, (done, total) -> { }), "Cancellation");
            check(output.length() == 1 && cancelled.requests == 0, "Pre-cancelled job does not open output or network");
            FakeNetwork finalCancel = new FakeNetwork("full");
            fails(() -> MediaTransfer.download(MEDIA, 111, output, finalCancel, (done, total) -> finalCancel.cancel()),
                    "Cancellation during final write");
            FakeNetwork midCancel = new FakeNetwork("ranges");
            fails(() -> MediaTransfer.download(MEDIA, 111, output, midCancel, (done, total) -> midCancel.cancel()), "Mid-download cancellation");
        } finally { output.delete(); directory.delete(); }
    }
}
