package com.tubeblock.app;

import java.lang.reflect.Modifier;
import java.util.List;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.VideoStream;

public final class PlaybackTest {
    private static int count;
    private static final String URL = "https://www.youtube.com/watch?v=aqz-KE-bpKQ";
    private static void check(boolean value, String name) { count++; if (!value) throw new AssertionError(name); }
    public static void main(String[] args) throws Exception {
        browserChecks();
        speedChecks();
        PlaybackPolicy policy = new PlaybackPolicy();
        long first = policy.begin();
        check(policy.wantsPlay && !policy.prepared, "Start requests asynchronous preparation");
        policy.pause();
        check(policy.prepared(first) && !policy.wantsPlay, "Pause during loading must not autoplay when ready");
        policy.play();
        policy.focusLost(true);
        check(!policy.wantsPlay && policy.resumeOnFocus, "Pause on transient focus loss");
        policy.focusLost(true);
        check(policy.focusGained() && policy.wantsPlay, "Repeated transient loss retains resume intent");
        policy.focusLost(true);
        policy.pause();
        check(!policy.focusGained() && !policy.wantsPlay, "User pause cancels focus resume");
        policy.play();
        policy.focusLost(false);
        check(!policy.focusGained() && !policy.wantsPlay, "Other media app takes permanent focus without auto-resume");
        long second = policy.begin();
        check(!policy.current(first) && !policy.prepared(first), "Replaced resolver/prepared callback cannot revive old audio");
        check(policy.current(second), "New generation is current");
        policy.stop();
        check(!policy.current(second) && !policy.prepared(second) && !policy.wantsPlay, "Stop invalidates delayed completion");
        check(!policy.focusGained(), "Late focus gain after stop cannot play");
        check(PlaybackPolicy.position(-1, 100) == 0, "Rewind at start");
        check(PlaybackPolicy.position(200, 100) == 99, "Seek capped to end");
        check(PlaybackPolicy.position(Long.MAX_VALUE, 0) == Integer.MAX_VALUE - 1L, "Unknown duration seek bounded");
        check(PlaybackPolicy.fromSeconds(12.345) == 12345, "Seconds to milliseconds");
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -3, 0})
            check(PlaybackPolicy.fromSeconds(invalid) == 0, "Invalid page position rejected");
        check(PlaybackPolicy.fromSeconds(1e20) == Integer.MAX_VALUE - 1L, "Overflow position capped");
        String json = "{\"url\":\"" + URL + "\",\"position\":12.5,\"playing\":true}";
        WebPlaybackSnapshot snapshot = WebPlaybackSnapshot.parse(json, URL);
        check(snapshot != null && snapshot.position == 12500 && snapshot.playing, "Current playing video snapshot");
        snapshot = WebPlaybackSnapshot.parse("\"" + json.replace("\"", "\\\"") + "\"", URL);
        check(snapshot != null && snapshot.playing, "Decode WebView string result");
        check(WebPlaybackSnapshot.parse(json, "https://m.youtube.com/") == null, "Home cannot reuse a previous video");
        check(WebPlaybackSnapshot.parse(json, "https://www.youtube.com/watch?v=AbC_def-123") == null, "SPA changed video rejected");
        check(WebPlaybackSnapshot.parse(json, "https://evil.test/watch?v=aqz-KE-bpKQ") == null, "Untrusted page cannot control player");
        for (String flag : List.of("ad", "muted", "live", "ended")) {
            snapshot = WebPlaybackSnapshot.parse(json.replace("}", ",\"" + flag + "\":true}"), URL);
            check(snapshot != null && !snapshot.playing, "No background transfer for " + flag);
            if (flag.equals("ended")) check(snapshot.position == 0, "Explicit replay restarts finished video");
            if (flag.equals("ad")) check(snapshot.position == 0, "Ad playback time is not used as the content offset");
        }
        snapshot = WebPlaybackSnapshot.parse(json.replace("true", "false"), URL);
        check(snapshot != null && !snapshot.playing, "User pause respected");
        for (String invalid : new String[]{null, "null", "[]", "17", "not JSON", "\"bad\"", "{}", "a".repeat(5000)})
            check(WebPlaybackSnapshot.parse(invalid, URL) == null, "Invalid callback ignored");
        check(Modifier.isSynchronized(Mp4Resolver.class.getDeclaredMethod("resolve", String.class, int.class,
                ExtractorNetwork.class).getModifiers()), "Download extraction holds global NewPipe lock");
        check(Modifier.isSynchronized(Mp4Resolver.class.getDeclaredMethod("resolveAudio", String.class,
                ExtractorNetwork.class).getModifiers()), "Playback extraction holds same global NewPipe lock");
        AudioStream audio = new AudioStream.Builder().setId("140").setContent("https://rr1.googlevideo.com/play", true)
                .setMediaFormat(MediaFormat.M4A).setAudioTrackType(AudioTrackType.ORIGINAL).setAverageBitrate(128).build();
        VideoStream combined = new VideoStream.Builder().setId("18").setContent("https://rr1.googlevideo.com/play", true)
                .setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(false).setResolution("360p").build();
        ExtractorNetwork network = new ExtractorNetwork();
        check(Mp4Resolver.selectListeningStream(() -> List.of(audio), () -> { throw new AssertionError("Unused video parsed"); }, network)
                == audio, "Prefer audio-only stream without fetching video");
        check(Mp4Resolver.selectListeningStream(List::of, () -> List.of(combined), network) == combined, "Combined MP4 fallback has sound");
        check(Mp4Resolver.selectListeningStream(() -> { throw new ParsingException("changed audio"); }, () -> List.of(combined), network)
                == combined, "Audio parse failure can use already supported combined MP4");
        try {
            Mp4Resolver.selectListeningStream(() -> { throw new ContentNotAvailableException("restricted"); },
                    () -> { throw new AssertionError("Access denial retried"); }, network);
            throw new AssertionError("Access denial ignored");
        } catch (ContentNotAvailableException expected) { check(true, "Access restriction stops audio extraction"); }
        try {
            Mp4Resolver.selectListeningStream(() -> { throw new ParsingException("wrapped I/O", new java.net.UnknownHostException()); },
                    () -> { throw new AssertionError("Network error swallowed"); }, network);
            throw new AssertionError("Network error ignored");
        } catch (ParsingException expected) { check(true, "Network failure preserved"); }
        System.out.println("Playback policy/snapshot regression tests: " + count + " passed");
    }

    private static void browserChecks() {
        for (String address : List.of(URL, "https://M.YouTube.Com:443/", "HTTPS://youtube.com/",
                "https://music.youtube.com/", "https://youtu.be/aqz-KE-bpKQ")) {
            check(BrowserPolicy.youtubePage(address) && BrowserPolicy.inBrowser(address),
                    "YouTube page accepted " + address);
            check(!BrowserPolicy.offerExternal(address, true, true, false), "YouTube remains in the app");
        }
        for (String address : List.of("https://consent.google.com/", "https://consent.youtube.com/")) {
            check(BrowserPolicy.inBrowser(address) && !BrowserPolicy.youtubePage(address),
                    "Consent allowed without playback/filter scripts");
        }
        for (String address : new String[]{null, "", "https://", "https://www.youtube.com:/",
                "https://example.org@youtube.com/", "https://youtube.com@external.example/",
                "https://www.youtube.com:8080/watch", "https://%79outube.com/",
                "https://www.youtube.com\\@example.org/", "https://youtube.com/" + "x".repeat(17000),
                "file:///path", "content://example", "intent://example", "data:text/plain,hello",
                "javascript:alert(1)", "http://www.youtube.com/"}) {
            check(!BrowserPolicy.inBrowser(address), "Unsupported main-frame navigation");
            check(!BrowserPolicy.offerExternal(address, true, true, false), "Unsupported external navigation");
        }
        String external = "https://www.youtube.com.example.org/watch?v=aqz-KE-bpKQ";
        check(!BrowserPolicy.inBrowser(external), "Lookalike has no in-app access");
        check(!BrowserPolicy.offerExternal(external, false, true, false), "No iframe launches");
        check(!BrowserPolicy.offerExternal(external, true, false, false), "No automatic launches");
        check(!BrowserPolicy.offerExternal(external, true, true, true), "No redirect launches");
        check(BrowserPolicy.offerExternal(external, true, true, false), "Show external confirmation for taps");
    }

    private static void speedChecks() {
        PlaybackSpeed speed = new PlaybackSpeed();
        PlaybackPolicy policy = new PlaybackPolicy();
        long token = policy.begin();
        final float[] nativeSpeed = {1f};
        final int[] changes = {0};
        PlaybackSpeed.Applier nativePlayer = value -> { nativeSpeed[0] = value; changes[0]++; };
        speed.reset(1.75f);
        check(speed.selected() == 1.75f && speed.applied() == 1f, "Restore offline preference without starting native media");
        speed.applyWhilePlaying(policy.prepared && policy.wantsPlay, nativePlayer);
        check(changes[0] == 0, "Remembered speed waits for asynchronous preparation");
        policy.pause();
        policy.prepared(token);
        speed.select(2f);
        speed.applyWhilePlaying(policy.prepared && policy.wantsPlay, nativePlayer);
        check(changes[0] == 0 && speed.selected() == 2f, "Selecting speed while paused cannot call autoplaying native API");
        policy.play();
        check(speed.applyWhilePlaying(policy.prepared && policy.wantsPlay, nativePlayer)
                && nativeSpeed[0] == 2f, "Explicit resume applies deferred speed");
        check("1×".equals(PlaybackSpeed.label(Float.NaN)), "Unknown speed label defaults to normal");
        for (float rate : new float[]{.75f, 1f, 1.25f, 1.5f, 1.75f, 2f}) {
            check(PlaybackSpeed.value(PlaybackSpeed.index(rate)) == rate
                    && Float.parseFloat(PlaybackSpeed.label(rate).replace("×", "")) == rate,
                    "Offline speed and displayed label match " + rate);
            check(speed.select(rate) && speed.applyWhilePlaying(true, nativePlayer)
                    && nativeSpeed[0] == rate && speed.applied() == rate, "Apply supported rate " + rate);
        }
        int before = changes[0];
        speed.applyWhilePlaying(true, nativePlayer);
        check(changes[0] == before, "Resume/seek without speed change avoids resetting native params");
        policy.focusLost(true);
        speed.select(1.5f);
        speed.applyWhilePlaying(policy.wantsPlay, nativePlayer);
        check(changes[0] == before && nativeSpeed[0] == 2f, "No native speed call during audio-focus interruption");
        policy.pause();
        policy.focusGained();
        speed.applyWhilePlaying(policy.wantsPlay, nativePlayer);
        check(changes[0] == before, "Focus gain cannot apply speed after explicit pause");
        policy.play();
        speed.applyWhilePlaying(policy.wantsPlay, nativePlayer);
        check(nativeSpeed[0] == 1.5f, "Manual resume preserves most recent speed choice");
        speed.select(1.75f);
        check(!speed.applyWhilePlaying(true, value -> { throw new IllegalArgumentException("unsupported"); })
                && speed.selected() == 1.5f && speed.applied() == 1.5f,
                "Unsupported codec rate retains last working speed and reports failure");
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -1f, 1.1f, 3f})
            check(!speed.select(invalid) && speed.selected() == 1.5f, "Invalid rate cannot alter playback " + invalid);
        speed.reset(2f);
        check(speed.selected() == 2f && speed.applied() == 1f, "New local player reapplies remembered speed");
        speed.reset(1f);
        check(speed.selected() == 1f && speed.applied() == 1f, "Online player starts at normal speed");
        speed.reset(Float.NaN);
        check(speed.selected() == 1f && speed.applied() == 1f, "Corrupt preference falls back to normal");
        speed.select(2f);
        try {
            speed.applyWhilePlaying(true, value -> { throw new IllegalStateException("released"); });
            throw new AssertionError("Broken player was ignored");
        } catch (IllegalStateException expected) { check(true, "Player lifecycle errors reach service error handler"); }
    }
}
