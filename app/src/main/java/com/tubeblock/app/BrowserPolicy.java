package com.tubeblock.app;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Main-frame navigation and script permissions are narrower than media subresource access. */
final class BrowserPolicy {
    private BrowserPolicy() {}

    static String httpsHost(String url) {
        if (url == null || url.length() > 16384 || url.indexOf('\\') >= 0) return null;
        try {
            URI target = new URI(url);
            String host = target.getHost();
            if (!"https".equalsIgnoreCase(target.getScheme()) || host == null
                    || target.getRawUserInfo() != null) return null;
            // Reject malformed authorities, encoded host characters and non-standard ports.
            String authority = target.getRawAuthority();
            if (!host.equalsIgnoreCase(authority) && !(host + ":443").equalsIgnoreCase(authority)) return null;
            return host.toLowerCase(Locale.ROOT);
        } catch (URISyntaxException badAddress) {
            return null;
        }
    }

    static boolean youtubePage(String url) {
        return youtubeHost(httpsHost(url));
    }

    private static boolean youtubeHost(String host) {
        return "youtube.com".equals(host) || "www.youtube.com".equals(host)
                || "m.youtube.com".equals(host) || "music.youtube.com".equals(host)
                || "youtu.be".equals(host);
    }

    static boolean inBrowser(String url) {
        String host = httpsHost(url);
        return "consent.youtube.com".equals(host) || "consent.google.com".equals(host)
                || youtubeHost(host);
    }

    static boolean offerExternal(String url, boolean mainFrame, boolean gesture, boolean redirect) {
        return mainFrame && gesture && !redirect && httpsHost(url) != null && !inBrowser(url);
    }
}
