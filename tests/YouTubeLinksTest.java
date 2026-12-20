package com.tubeblock.app;

import java.util.Random;

/** Dependency-free URL tests; runs on a host JVM, not a device. */
public final class YouTubeLinksTest {
    private static int count;
    private static final String ID = "AbC_def-123";
    private static final String EXPECTED = "https://www.youtube.com/watch?v=" + ID;

    public static void main(String[] args) {
        String[] valid = {
            "https://www.youtube.com/watch?v=" + ID,
            "https://m.youtube.com/watch?v=" + ID + "&list=PLtest&index=2",
            "https://youtube.com/watch?feature=share&v=" + ID,
            "https://music.youtube.com/watch?v=" + ID + "&si=tracking",
            "https://youtu.be/" + ID + "?si=tracking&t=120",
            "https://youtu.be/" + ID + "/",
            "https://www.youtube.com/shorts/" + ID,
            "https://m.youtube.com/shorts/" + ID + "/?feature=share",
            "https://www.youtube.com/live/" + ID,
            "https://www.youtube.com/embed/" + ID,
            "HTTPS://WWW.YOUTUBE.COM/watch?v=" + ID,
            "http://youtube.com/watch?v=" + ID,
            "https://youtube.com:443/watch?v=" + ID,
            "http://youtube.com:80/watch?v=" + ID,
            "  https://youtube.com/watch?v=" + ID + "  ",
            "https://youtube.com/watch/?v=" + ID,
            "https://youtube.com/watch?v=%41bC_def-123#t=10",
            "https://youtube.com/watch?%76=" + ID,
            "https://youtube.com/watch?unused&v=" + ID,
            "https://youtube.com/watch?v=" + ID + "&unused=https%3A%2F%2Fexample.org"
        };
        for (String url : valid) equal(EXPECTED, YouTubeLinks.canonicalVideoUrl(url), url);
        String[] invalid = {
            null, "", "not a url", ID, "//youtube.com/watch?v=" + ID,
            "javascript:alert(1)", "intent://youtube.com/watch?v=" + ID,
            "file:///youtube.com/watch?v=" + ID, "ftp://youtube.com/watch?v=" + ID,
            "https://youtube.com/", "https://youtube.com/results?search_query=podcast",
            "https://youtube.com/playlist?list=PLtest", "https://youtube.com/@channel/live",
            "https://youtube.com/watch", "https://youtube.com/watch?v=",
            "https://youtube.com/watch?v=short", "https://youtube.com/watch?v=" + ID + "x",
            "https://youtube.com/watch?v=" + ID + "&v=" + ID,
            "https://youtube.com/watch?v=&v=" + ID,
            "https://youtube.com/watch?v=" + ID + "&v=other",
            "https://youtube.com/watch?V=" + ID,
            "https://youtube.com/watch?v=AbC%20def1234",
            "https://youtube.com/watch?v=AbC+def1234",
            "https://youtube.com/watch?v=%zz", "https://youtube.com/watch?v=%",
            "https://youtube.com/watch?v=AbC_def-123%0A",
            "https://youtube.com/watch#v=" + ID,
            "https://notyoutube.com/watch?v=" + ID,
            "https://youtube.com.evil.example/watch?v=" + ID,
            "https://evil.example/youtube.com/watch?v=" + ID,
            "https://youtube.com@evil.example/watch?v=" + ID,
            "https://user:password@youtube.com/watch?v=" + ID,
            "https://evil.example@youtube.com/watch?v=" + ID,
            "https://studio.youtube.com/watch?v=" + ID,
            "https://youtube.com:444/watch?v=" + ID,
            "https://youtube.com/watch?v=" + ID + "\nheader",
            "https://youtube.com\\@evil.example/watch?v=" + ID,
            "https://youtu.be/" + ID + "/extra",
            "https://youtube.com/shorts/" + ID + "/extra",
            "https://youtube.com/shorts/", "https://youtu.be/",
            "https://youtube.com/redirect?q=https://youtube.com/watch?v=" + ID,
            "https://youtube.com/embed/videoseries?list=PLtest",
            "https://youtube.com/embed/videoseries/?list=PLtest",
            "https://youtube.com/embed/live_stream?channel=test",
            "https://youtube.com/embed/live_stream/?channel=test",
            "https://youtube.com/%2Fwatch?v=" + ID,
            "https://youtube.com/watch/extra?v=" + ID,
            new String(new char[8193]).replace('\0', 'a')
        };
        for (String url : invalid) equal(null, YouTubeLinks.canonicalVideoUrl(url), url);
        equal("com.google.android.youtube", YouTubeLinks.OFFICIAL_PACKAGE, "explicit package");
        equal("https://www.youtube.com/", YouTubeLinks.OFFICIAL_HOME, "offline help destination");

        // Seeded fuzzing: malformed text cannot crash or produce a non-canonical handoff URL.
        Random random = new Random(1701L);
        for (int i = 0; i < 3000; i++) {
            StringBuilder url = new StringBuilder(i % 2 == 0 ? "https://youtube.com/watch?v=" : "");
            for (int j = 0, length = random.nextInt(160); j < length; j++) {
                url.append((char) random.nextInt(512));
            }
            String result = YouTubeLinks.canonicalVideoUrl(url.toString());
            if (result != null && !result.matches("https://www\\.youtube\\.com/watch\\?v=[A-Za-z0-9_-]{11}")) {
                throw new AssertionError("Non-canonical output");
            }
            count++;
        }
        System.out.println("PASS: " + count + " URL/package/fuzz checks (host JVM only).");
    }

    private static void equal(String expected, String actual, String label) {
        count++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }
}
