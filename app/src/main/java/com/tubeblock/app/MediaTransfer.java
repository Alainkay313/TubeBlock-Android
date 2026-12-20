package com.tubeblock.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.Collections;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validated range downloads; a truncated response is never accepted as a complete stream. */
final class MediaTransfer {
    interface Progress { void update(long done, long total) throws IOException; }
    static final long CHUNK = 4L * 1024 * 1024;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");

    static long[] parseRange(String header, long start, long requestedEnd) throws IOException {
        Matcher match = CONTENT_RANGE.matcher(header == null ? "" : header);
        if (!match.matches()) throw new IOException("INCOMPLETE");
        try {
            long first = Long.parseLong(match.group(1));
            long last = Long.parseLong(match.group(2));
            long total = Long.parseLong(match.group(3));
            DownloadRules.checkLength(total);
            if (first != start || last < first || last >= total || last > requestedEnd)
                throw new IOException("INCOMPLETE");
            return new long[]{last - first + 1, total};
        } catch (NumberFormatException failure) { throw new IOException("INCOMPLETE", failure); }
    }

    static void download(String url, long expected, File file, ExtractorNetwork network,
                         Progress progress) throws IOException {
        network.checkCancelled();
        if (expected > 0) DownloadRules.checkLength(expected);
        long done = 0;
        long total = expected;
        try (FileOutputStream out = new FileOutputStream(file)) {
            do {
                network.checkCancelled();
                long end = total > 0 ? Math.min(done + CHUNK - 1, total - 1) : done + CHUNK - 1;
                HttpURLConnection connection = network.connect(url, "GET",
                        Collections.singletonMap("Range", Collections.singletonList("bytes=" + done + "-" + end)),
                        null, true);
                try {
                    int code = connection.getResponseCode();
                    if (code == 401 || code == 403 || code == 429) throw new IOException("ACCESS");
                    if (code != 200 && code != 206) throw new IOException("HTTP_" + code);
                    String type = connection.getContentType();
                    if (type != null && (type.toLowerCase(Locale.ROOT).startsWith("text/")
                            || type.toLowerCase(Locale.ROOT).contains("json"))) throw new IOException("NO_MP4");
                    String encoding = connection.getContentEncoding();
                    if (encoding != null && !encoding.equalsIgnoreCase("identity")) throw new IOException("INCOMPLETE");
                    long responseLength = connection.getContentLengthLong();
                    if (code == 206) {
                        long[] range = parseRange(connection.getHeaderField("Content-Range"), done, end);
                        if (total > 0 && total != range[1] || responseLength >= 0 && responseLength != range[0])
                            throw new IOException("INCOMPLETE");
                        responseLength = range[0];
                        total = range[1];
                    } else {
                        if (done != 0 || responseLength == 0) throw new IOException("INCOMPLETE");
                        if (responseLength > 0 && total > 0 && responseLength != total) throw new IOException("INCOMPLETE");
                        if (responseLength > 0) total = responseLength;
                        else if (total > 0) responseLength = total;
                    }
                    try (InputStream input = connection.getInputStream()) {
                        done = copy(input, out, done, responseLength, total, file.getParentFile(), true, network, progress);
                    }
                    if (code == 200) {
                        if (total > 0 && done != total) throw new IOException("INCOMPLETE");
                        total = done;
                    }
                } finally { connection.disconnect(); }
            } while (total <= 0 || done < total);
            out.getFD().sync();
        }
        DownloadRules.checkLength(file.length());
        if (file.length() != total) throw new IOException("INCOMPLETE");
    }

    /** Copy one response or local file. Providers may return short reads and no length. */
    static long copy(InputStream input, OutputStream out, long start, long length, long total,
                     File directory, boolean remux, ExtractorNetwork network, Progress progress) throws IOException {
        network.checkCancelled();
        if (total > 0) DownloadRules.checkLength(total);
        byte[] buffer = new byte[65536];
        long done = start;
        long nextSpaceCheck = start;
        int read;
        while ((read = input.read(buffer)) != -1) {
            network.checkCancelled();
            if (read == 0 || (length >= 0 && done - start + read > length)) throw new IOException("INCOMPLETE");
            DownloadRules.checkLength(done + read);
            if (done >= nextSpaceCheck) {
                // Unknown totals still need room for incoming bytes and an eventual remux.
                long estimated = Math.max(total, done + read);
                long required = estimated - done + (remux ? estimated : 0);
                if (directory.getUsableSpace() < required + DownloadRules.SPACE_RESERVE)
                    throw new IOException("SPACE");
                nextSpaceCheck = done + 1024 * 1024;
            }
            out.write(buffer, 0, read);
            done += read;
            progress.update(done, total);
        }
        network.checkCancelled();
        if (done == start || length >= 0 && done - start != length) throw new IOException("INCOMPLETE");
        return done;
    }
}
