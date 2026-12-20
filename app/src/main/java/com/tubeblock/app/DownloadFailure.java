package com.tubeblock.app;

import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import javax.net.ssl.SSLException;

/** Error classification inspects wrapped causes; reports never include exception messages or URLs. */
final class DownloadFailure {
    private DownloadFailure() { }

    static String code(Throwable failure, String phase) {
        boolean extraction = false;
        boolean io = false;
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.size() < 12 && seen.add(cause);
             cause = cause.getCause()) {
            if (cause instanceof ReCaptchaException || cause instanceof ContentNotAvailableException) return "ACCESS";
            if (cause instanceof LinkageError) return "COMPATIBILITY";
            if (cause instanceof UnknownHostException) return "DNS";
            if (cause instanceof SSLException) return "TLS";
            if (cause instanceof SocketTimeoutException) return "CONNECTION_TIMEOUT";
            if (cause instanceof ConnectException || cause instanceof NoRouteToHostException) return "CONNECTION";
            if (cause instanceof SecurityException) return "SAVING".equals(phase) ? "SAVE" : "COMPATIBILITY";
            // Only our fixed error tokens can become UI/diagnostic codes. Never echo arbitrary messages.
            if (cause instanceof IOException) {
                String token = cause.getMessage();
                if (knownToken(token)) return token;
                io = true;
            }
            extraction |= cause instanceof ExtractionException;
        }
        if ("SAVING".equals(phase)) return "SAVE";
        if (extraction) return "EXTRACTION";
        return io ? "NETWORK" : "INTERNAL";
    }

    static boolean knownToken(String token) {
        if (token == null) return false;
        if (token.matches("HTTP_[1-5][0-9]{2}")) return true;
        switch (token) {
            case "ACCESS": case "LIVE": case "NO_MP4": case "TRACKS": case "SPACE": case "SIZE":
            case "INCOMPLETE": case "SAVE": case "INTERRUPTED": case "TIMEOUT": case "CLEANUP":
            case "CANCELLED": case "UNSAFE_URL": case "VIDEO_URL": case "REDIRECT":
            case "RESPONSE_SIZE": case "RESPONSE_FORMAT": return true;
            default: return false;
        }
    }

    static String describe(Throwable failure, String phase, String error, String requests) {
        StringBuilder report = new StringBuilder("Stage: ").append(safeToken(phase))
                .append("\nError: ").append(safeToken(error));
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.size() < 8 && seen.add(cause);
             cause = cause.getCause()) {
            report.append("\nCause: ").append(safeToken(cause.getClass().getName()));
            StackTraceElement[] stack = cause.getStackTrace();
            if (stack.length > 0) report.append("\n  at ").append(safeToken(stack[0].getClassName()))
                    .append('.').append(safeToken(stack[0].getMethodName())).append(':').append(stack[0].getLineNumber());
        }
        if (requests != null && !requests.isEmpty()) report.append("\nRequests (no URLs or cookies):\n").append(requests);
        return report.toString();
    }

    private static String safeToken(String value) {
        if (value == null) return "UNKNOWN";
        return value.matches("[A-Za-z0-9_.$<>-]{1,180}") ? value : "UNKNOWN";
    }
}
