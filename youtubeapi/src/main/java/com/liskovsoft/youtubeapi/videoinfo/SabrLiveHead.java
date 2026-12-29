package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;

import java.io.IOException;

/**
 * A live stream's head, as its SABR stream tells it (LiveMetadata): what the headers of a format URL tell (X-Head-Seqnum,
 * X-Head-Time-Millis, X-Walltime-Ms) for a live stream whose formats have none, only the SABR URL (see
 * VideoInfoServiceBase#getDashInfo). The SABR protocol is the player's: it registers the {@link Source}.
 */
public final class SabrLiveHead {
    @Nullable private static volatile Source sSource;
    public final int headSequenceNumber;
    public final long headTimeMs;
    public final long wallTimeMs;

    public interface Source {
        /**
         * On a background thread
         *
         * @param audio the format asked for, as the player's first request asks for its audio track's
         * @param video named too, as the player's request does: without, the server answered with a reload of the player response
         * @param timeoutMs the most the fetch takes, its redirects included: past it, an InterruptedIOException
         * @return null when the server's answer doesn't say (no live metadata)
         * @throws IOException saying what failed, e.g. "HTTP 403", for the fetch's stages (see VideoInfoServiceBase#getDashInfoSabr)
         */
        @Nullable
        SabrLiveHead fetch(String serverAbrStreamingUrl, String videoPlaybackUstreamerConfig, @Nullable String poToken,
                           MediaItemFormatInfo.ClientInfo clientInfo, Format audio, @Nullable Format video, long timeoutMs)
                throws IOException;

        /**
         * As the fetch above, telling what it's at as it goes and how to stop it (see {@link Progress}): the probe that stops waiting
         * for it says what it waited in, and closes it (see VideoInfoServiceBase#getDashInfoSabr). A source that tells neither is
         * fetched as above.
         */
        @Nullable
        default SabrLiveHead fetch(String serverAbrStreamingUrl, String videoPlaybackUstreamerConfig, @Nullable String poToken,
                                   MediaItemFormatInfo.ClientInfo clientInfo, Format audio, @Nullable Format video, long timeoutMs,
                                   @Nullable Progress progress) throws IOException {
            return fetch(serverAbrStreamingUrl, videoPlaybackUstreamerConfig, poToken, clientInfo, audio, video, timeoutMs);
        }
    }

    /**
     * What a request for the head is at, told by the one that makes it on its thread and read by the probe on another: a try given
     * up on says where it was, e.g. "lookup 2480 ms (rr5---sn-4g5e6nzl.googlevideo.com)". CVA62TES: a 2.5 s try ran 21.1 s, and its
     * stage said only that it timed out. A request's call can't end a name lookup that hangs, so the probe doesn't wait for it past
     * its limit, and stops it as far as it can be (see {@link #cancel}).
     */
    public static final class Progress {
        /**
         * Of {@link #at}: the name's lookup, the connection to its address, its TLS handshake, the request being sent, the wait for the
         * server's answer, and the answer being read
         */
        public static final String PHASE_LOOKUP = "lookup";
        public static final String PHASE_CONNECT = "connect";
        public static final String PHASE_TLS = "TLS";
        public static final String PHASE_REQUEST = "request";
        public static final String PHASE_RESPONSE = "response";
        public static final String PHASE_BODY = "body";
        @Nullable private volatile String mPhase;
        @Nullable private volatile String mHost;
        private volatile long mPhaseStartNs;
        @Nullable private volatile Runnable mCancel;
        private volatile boolean mIsCancelled;

        /**
         * @param phase what the request does from now, one of the PHASE_ constants; null for not known
         * @param host the server it's made to, without anything of its URL's query; null for the one told before
         */
        public void at(@Nullable String phase, @Nullable String host) {
            mPhaseStartNs = System.nanoTime();
            mPhase = phase;

            if (host != null) {
                mHost = host;
            }
        }

        /**
         * @param cancel stops the request from any thread, e.g. its call's cancel. Run at once when the probe gave up already.
         */
        public void setCancel(@Nullable Runnable cancel) {
            mCancel = cancel;

            if (cancel != null && mIsCancelled) {
                cancel.run();
            }
        }

        /**
         * The probe doesn't wait for the request any more: it's stopped, when its maker told how
         */
        public void cancel() {
            mIsCancelled = true;
            Runnable cancel = mCancel;

            if (cancel != null) {
                cancel.run();
            }
        }

        public boolean isCancelled() {
            return mIsCancelled;
        }

        @Nullable
        public String getHost() {
            return mHost;
        }

        /**
         * E.g. ", in lookup 2480 ms (rr5---sn-4g5e6nzl.googlevideo.com)", " (rr5---sn-4g5e6nzl.googlevideo.com)" with only the host
         * told, "" with nothing told: what follows how a request ended, to say where it was
         */
        public String describe() {
            String phase = mPhase;
            String host = mHost;
            StringBuilder result = new StringBuilder();

            if (phase != null) {
                result.append(", in ").append(phase).append(' ').append((System.nanoTime() - mPhaseStartNs) / 1_000_000).append(" ms");
            }

            if (host != null) {
                result.append(" (").append(host).append(')');
            }

            return result.toString();
        }
    }

    /**
     * Of a request (see FormatId)
     */
    public static final class Format {
        public final int itag;
        public final long lastModified;
        @Nullable public final String xtags;
        public final int bitrate;

        public Format(int itag, long lastModified, @Nullable String xtags, int bitrate) {
            this.itag = itag;
            this.lastModified = lastModified;
            this.xtags = xtags;
            this.bitrate = bitrate;
        }
    }

    public SabrLiveHead(int headSequenceNumber, long headTimeMs, long wallTimeMs) {
        this.headSequenceNumber = headSequenceNumber;
        this.headTimeMs = headTimeMs;
        this.wallTimeMs = wallTimeMs;
    }

    public static void setSource(@Nullable Source source) {
        sSource = source;
    }

    @Nullable
    public static Source getSource() {
        return sSource;
    }

    @Override
    public String toString() {
        return "head " + headSequenceNumber + " at " + headTimeMs + " ms";
    }
}
