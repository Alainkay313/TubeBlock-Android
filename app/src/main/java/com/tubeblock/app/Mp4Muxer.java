package com.tubeblock.app;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Remuxes compressed AVC/AAC without quality loss; validates that both tracks are complete. */
final class Mp4Muxer {
    private static final class Track {
        final int outputIndex;
        final boolean video;
        long lastTime = -1;
        long samples;
        Track(int outputIndex, boolean video) { this.outputIndex = outputIndex; this.video = video; }
    }
    private static final class Source {
        final MediaExtractor extractor = new MediaExtractor();
        final Map<Integer, Track> tracks = new HashMap<>();
    }

    static void mux(File video, File audio, File output, long expectedSeconds,
                    ExtractorNetwork network, MediaTransfer.Progress progress) throws IOException {
        List<Source> sources = new ArrayList<>();
        List<Track> tracks = new ArrayList<>();
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            requireMp4(video);
            if (audio != null) requireMp4(audio);
            // Input lengths may have been unknown when the transfer started.
            long inputs = video.length() + (audio == null ? 0 : audio.length());
            if (output.getParentFile().getUsableSpace() < inputs + DownloadRules.SPACE_RESERVE)
                throw new IOException("SPACE");
            muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            Source picture = open(video, sources);
            addTrack(picture, muxer, tracks, true);
            Source sound = audio == null ? picture : open(audio, sources);
            addTrack(sound, muxer, tracks, false);
            muxer.start();
            started = true;
            ByteBuffer buffer = ByteBuffer.allocateDirect(8 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long maxTime = 0;
            while (true) {
                network.checkCancelled();
                Source next = null;
                for (Source source : sources) {
                    if (source.extractor.getSampleTrackIndex() >= 0
                            && (next == null || source.extractor.getSampleTime() < next.extractor.getSampleTime())) next = source;
                }
                if (next == null) break;
                MediaExtractor extractor = next.extractor;
                Track track = next.tracks.get(extractor.getSampleTrackIndex());
                if (track == null) throw new IOException("TRACKS");
                int flags = extractor.getSampleFlags();
                if ((flags & (MediaExtractor.SAMPLE_FLAG_ENCRYPTED | MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)) != 0)
                    throw new IOException("NO_MP4");
                if (Build.VERSION.SDK_INT >= 28) {
                    long sampleSize = extractor.getSampleSize();
                    if (sampleSize > 32 * 1024 * 1024) throw new IOException("SIZE");
                    if (sampleSize > buffer.capacity()) buffer = ByteBuffer.allocateDirect((int) sampleSize);
                }
                buffer.clear();
                int size = extractor.readSampleData(buffer, 0);
                long time = extractor.getSampleTime();
                if (size <= 0) throw new IOException("INCOMPLETE");
                // Drop only audio samples before the presentation window. Shifting all
                // timestamps would put the actual audio out of sync with the video.
                if (DownloadRules.isAudioPreroll(track.video, track.samples, time)) {
                    extractor.advance();
                    continue;
                }
                if (time < 0) throw new IOException("INCOMPLETE");
                info.set(0, size, time, (flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                muxer.writeSampleData(track.outputIndex, buffer, info);
                track.samples++;
                track.lastTime = Math.max(track.lastTime, time);
                maxTime = Math.max(maxTime, time);
                progress.update(maxTime, expectedSeconds * 1000000L);
                extractor.advance();
            }
            long expectedUs = expectedSeconds * 1000000L;
            long toleranceUs = Math.max(5_000_000L, expectedUs / 50);
            for (Track track : tracks) {
                if (track.samples == 0 || track.lastTime < expectedUs - toleranceUs) throw new IOException("INCOMPLETE");
            }
            muxer.stop();
            started = false;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            throw new IOException("NO_MP4", failure);
        } finally {
            for (Source source : sources) source.extractor.release();
            if (muxer != null) {
                if (started) try { muxer.stop(); } catch (RuntimeException ignored) { }
                try { muxer.release(); } catch (RuntimeException ignored) { }
            }
        }
        requireMp4(output);
        MediaExtractor check = new MediaExtractor();
        try {
            check.setDataSource(output.getAbsolutePath());
            int videos = 0, audios = 0;
            for (int i = 0; i < check.getTrackCount(); i++) {
                String mime = check.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if ("video/avc".equals(mime)) videos++;
                if ("audio/mp4a-latm".equals(mime)) audios++;
            }
            if (videos != 1 || audios != 1) throw new IOException("TRACKS");
        } finally { check.release(); }
    }

    private static Source open(File file, List<Source> sources) throws IOException {
        Source source = new Source();
        sources.add(source);
        source.extractor.setDataSource(file.getAbsolutePath());
        return source;
    }

    private static void addTrack(Source source, MediaMuxer muxer, List<Track> tracks, boolean video) throws IOException {
        String wanted = video ? "video/avc" : "audio/mp4a-latm";
        for (int i = 0; i < source.extractor.getTrackCount(); i++) {
            MediaFormat format = source.extractor.getTrackFormat(i);
            if (wanted.equals(format.getString(MediaFormat.KEY_MIME))) {
                if (video && format.containsKey(MediaFormat.KEY_ROTATION)) {
                    int rotation = format.getInteger(MediaFormat.KEY_ROTATION);
                    if (rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270)
                        muxer.setOrientationHint(rotation);
                }
                source.extractor.selectTrack(i);
                Track track = new Track(muxer.addTrack(format), video);
                source.tracks.put(i, track);
                tracks.add(track);
                return;
            }
        }
        throw new IOException("TRACKS");
    }

    private static void requireMp4(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] header = new byte[12];
            int length = in.read(header);
            if (length < 12 || header[4] != 'f' || header[5] != 't' || header[6] != 'y' || header[7] != 'p')
                throw new IOException("NO_MP4");
        }
    }
}
