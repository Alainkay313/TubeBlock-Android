package com.tubeblock.app;

import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.Stream;
import org.schabi.newpipe.extractor.stream.StreamExtractor;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.IOException;
import java.util.List;

final class Mp4Resolver {
    static final class AudioResult {
        final String title, url;
        final long durationSeconds;
        AudioResult(String title, String url, long durationSeconds) {
            this.title = title; this.url = url; this.durationSeconds = durationSeconds;
        }
    }

    // NewPipe's downloader is global. Keep both extraction entry points under the same lock,
    // including all lazy format reads, so downloading and listening cannot swap downloaders.
    static synchronized AudioResult resolveAudio(String canonicalUrl, ExtractorNetwork network) throws Exception {
        network.checkCancelled();
        if (YouTubeLinks.canonicalVideoUrl(canonicalUrl) == null) throw new IOException("VIDEO_URL");
        NewPipe.init(network);
        StreamExtractor extractor = ServiceList.YouTube.getStreamExtractor(canonicalUrl);
        extractor.fetchPage();
        network.checkCancelled();
        if (extractor.getStreamType() != StreamType.VIDEO_STREAM || extractor.getLength() <= 0)
            throw new IOException("LIVE");
        if (extractor.getAgeLimit() > 0) throw new IOException("ACCESS");
        Stream stream = selectListeningStream(extractor::getAudioStreams, extractor::getVideoStreams, network);
        network.checkCancelled();
        return new AudioResult(extractor.getName(), stream.getContent(), extractor.getLength());
    }

    static Stream selectListeningStream(Formats<AudioStream> audioFormats, Formats<VideoStream> combinedFormats,
                                        ExtractorNetwork network) throws IOException, ExtractionException {
        network.checkCancelled();
        ExtractionException parseFailure = null;
        try {
            AudioStream audio = chooseAudio(audioFormats.get());
            if (audio != null) return audio;
        } catch (ExtractionException failure) {
            if (!"EXTRACTION".equals(DownloadFailure.code(failure, "PREPARING"))) throw failure;
            parseFailure = failure;
        }
        network.checkCancelled();
        VideoStream combined = chooseVideo(combinedFormats.get(), 360, false);
        if (combined != null) return combined;
        if (parseFailure != null) throw parseFailure;
        throw new IOException("NO_MP4");
    }

    static final class Result {
        final String title;
        final VideoStream video;
        final AudioStream audio;
        final long durationSeconds;
        Result(String title, VideoStream video, AudioStream audio, long durationSeconds) {
            this.title = title; this.video = video; this.audio = audio; this.durationSeconds = durationSeconds;
        }
    }

    static synchronized Result resolve(String canonicalUrl, int height, ExtractorNetwork network) throws Exception {
        if (YouTubeLinks.canonicalVideoUrl(canonicalUrl) == null) throw new IOException("VIDEO_URL");
        NewPipe.init(network);
        StreamExtractor extractor = ServiceList.YouTube.getStreamExtractor(canonicalUrl);
        extractor.fetchPage();
        network.checkCancelled();
        if (extractor.getStreamType() != StreamType.VIDEO_STREAM || extractor.getLength() <= 0)
            throw new IOException("LIVE");
        if (extractor.getAgeLimit() > 0) throw new IOException("ACCESS");
        Selection selected = selectFormats(extractor::getVideoStreams, extractor::getVideoOnlyStreams,
                extractor::getAudioStreams, height, network);
        return new Result(extractor.getName(), selected.video, selected.audio, extractor.getLength());
    }

    interface Formats<T> { List<T> get() throws IOException, ExtractionException; }

    static final class Selection {
        final VideoStream video;
        final AudioStream audio;
        Selection(VideoStream video, AudioStream audio) { this.video = video; this.audio = audio; }
    }

    static Selection selectFormats(Formats<VideoStream> combinedFormats, Formats<VideoStream> videoFormats,
                                   Formats<AudioStream> audioFormats, int height, ExtractorNetwork network)
            throws IOException, ExtractionException {
        network.checkCancelled();
        VideoStream combined = chooseVideo(combinedFormats.get(), height, false);
        // A combined MP4 already has sound. Do not fail it by parsing unused adaptive formats.
        if (combined != null && DownloadRules.resolutionHeight(combined.getResolution()) == height)
            return new Selection(combined, null);
        try {
            network.checkCancelled();
            VideoStream video = chooseVideo(videoFormats.get(), height, true);
            if (video == null || combined != null && DownloadRules.resolutionHeight(video.getResolution())
                    <= DownloadRules.resolutionHeight(combined.getResolution())) {
                if (combined != null) return new Selection(combined, null);
                throw new IOException("NO_MP4");
            }
            network.checkCancelled();
            AudioStream audio = chooseAudio(audioFormats.get());
            if (audio != null) return new Selection(video, audio);
        } catch (ExtractionException failure) {
            // Only a parse failure in optional formats may use an already available combined MP4.
            // Access denials, network failures and cancellation must still stop the job.
            network.checkCancelled();
            if (combined == null || !"EXTRACTION".equals(DownloadFailure.code(failure, "PREPARING"))) throw failure;
        }
        if (combined != null) return new Selection(combined, null);
        throw new IOException("NO_MP4");
    }

    static boolean progressive(Stream stream) {
        return stream.isUrl() && stream.getDeliveryMethod() == DeliveryMethod.PROGRESSIVE_HTTP
                && DownloadRules.allowedUrl(stream.getContent(), true);
    }

    static VideoStream chooseVideo(List<VideoStream> streams, int cap, boolean hasAudio) {
        VideoStream best = null;
        for (VideoStream stream : streams) {
            int height = DownloadRules.resolutionHeight(stream.getResolution());
            String codec = stream.getCodec();
            if (!progressive(stream) || stream.getFormat() != MediaFormat.MPEG_4
                    || stream.isVideoOnly() && !hasAudio || height == 0 || height > cap
                    || codec != null && !codec.startsWith("avc1")) continue;
            int bestHeight = best == null ? 0 : DownloadRules.resolutionHeight(best.getResolution());
            // Prefer combined streams at the same resolution, then lower frame rate for podcasts.
            if (best == null || height > bestHeight || height == bestHeight
                    && (best.isVideoOnly() && !stream.isVideoOnly()
                    || best.isVideoOnly() == stream.isVideoOnly() && stream.getFps() < best.getFps())) best = stream;
        }
        return best;
    }

    static AudioStream chooseAudio(List<AudioStream> streams) {
        AudioStream best = null;
        for (AudioStream stream : streams) {
            if (!progressive(stream) || stream.getFormat() != MediaFormat.M4A
                    || stream.getCodec() != null && !stream.getCodec().startsWith("mp4a")) continue;
            // Do not silently replace a podcast's original audio with an automatic dub or description.
            if (stream.getAudioTrackType() != null && stream.getAudioTrackType() != AudioTrackType.ORIGINAL) continue;
            if (best == null || stream.getAverageBitrate() > best.getAverageBitrate()) best = stream;
        }
        return best;
    }

    static long length(Stream stream) {
        return stream.getItagItem() == null ? -1 : stream.getItagItem().getContentLength();
    }
}
