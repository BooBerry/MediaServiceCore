package com.liskovsoft.mediaserviceinterfaces.data;

import io.reactivex.Observable;

import java.io.InputStream;
import java.util.List;

public interface MediaItemFormatInfo extends FormatInfoProvision {
    List<MediaFormat> getAdaptiveFormats();
    List<MediaFormat> getUrlFormats();
    /**
     * Null when the client's answer had no captions at all (e.g. TV's for a video with styled captions, see
     * MediaItemService#getSubtitlesObserve)
     */
    List<MediaSubtitle> getSubtitles();
    /**
     * Ones asked of another client (see MediaItemService#getSubtitlesObserve) in place of the client's, which had none: the player
     * opens them as it does the client's own. Null for the client's again.
     */
    void setSubtitles(List<MediaSubtitle> subtitles);
    String getHlsManifestUrl();
    String getDashManifestUrl();
    // video metadata
    String getLengthSeconds();

    /**
     * How long the media is: the longest of the adaptive formats (approxDurationMs, e.g. 1971792), so none of them is cut short.
     * The whole seconds of {@link #getLengthSeconds()} are rounded: past the media's end (1972), or short of it. A format more
     * than a second off them is bogus, left out. Without the formats' lengths, the whole seconds. -1 when neither is known
     */
    default long getMediaDurationMs() {
        return getMediaDurationMs(getAdaptiveFormats(), getLengthSeconds());
    }

    /**
     * See {@link #getMediaDurationMs()}
     */
    static long getMediaDurationMs(List<MediaFormat> formats, String lengthSeconds) {
        long lengthMs;

        try {
            long seconds = Long.parseLong(lengthSeconds);
            lengthMs = seconds > 0 ? seconds * 1_000 : -1;
        } catch (NumberFormatException e) {
            lengthMs = -1;
        }

        long durationMs = -1;

        if (formats != null) {
            for (MediaFormat format : formats) {
                if (format == null) {
                    continue;
                }

                long approxMs = format.getApproxDurationMs();

                if (lengthMs > 0 && Math.abs(approxMs - lengthMs) > 1_000) {
                    continue;
                }

                durationMs = Math.max(durationMs, approxMs);
            }
        }

        return durationMs > 0 ? durationMs : lengthMs;
    }
    String getTitle();
    String getAuthor();
    String getViewCount();
    String getDescription();
    String getVideoId();
    String getChannelId();
    boolean isLive();
    boolean isLiveContent();
    /**
     * A live stream with its DVR turned off (YouTube's "Station" is one). Over SABR, YouTube plays it at one position only, 10 s
     * behind its head, and answers a request for any other time with that one: eight rewinds of 10 s held the picture for 3.8 s and
     * played on from the live edge (upstream SmartTube #6597, 2026-12-09). Its format URLs gave every segment asked for, back to 24 h.
     * False when the answer doesn't say.
     */
    default boolean isLiveDvrDisabled() {
        return false;
    }
    /**
     * How close to its head a live stream is made to be played, as the answer has it: MDE_STREAM_OPTIMIZATIONS_RENDERER_LATENCY_NORMAL,
     * _LOW or _ULTRA_LOW (its segments 5 s, 2 s or 1 s). For a start's record: a stream's stalls at its head read by it. Null for a
     * video, or when the answer doesn't say.
     */
    default String getLiveLatencyClass() {
        return null;
    }
    boolean containsMedia();
    boolean containsSabrFormats();
    boolean containsDashFormats();
    boolean containsHlsUrl();
    boolean containsDashUrl();
    boolean containsUrlFormats();
    boolean hasExtendedHlsFormats();
    float getVolumeLevel();
    InputStream createMpdStream();
    Observable<InputStream> createMpdStreamObservable();
    List<String> createUrlList();
    MediaItemStoryboard createStoryboard();
    boolean isUnplayable();
    /**
     * Every format it has is protected (DRM): it can't be played here on any client (e.g. a film of YouTube Movies)
     */
    default boolean isProtected() {
        return false;
    }
    boolean isUnknownError();
    String getPlayabilityReason();
    /**
     * E.g. OK, LOGIN_REQUIRED or UNPLAYABLE. Why, as the user is shown it, is {@link #getPlayabilityReason()}.
     */
    String getPlayabilityStatus();
    boolean isStreamSeekable();
    /**
     * Stream start time in UTC (!!!).<br/>
     * E.g.: <b>2021-10-06T13:36:25+00:00</b>
     */
    String getStartTimestamp();
    String getUploadDate();
    /**
     * Stream start time in UNIX format.<br/>
     */
    long getStartTimeMs();
    /**
     * Of a live stream with no start time (see {@link #getStartTimeMs()}): why, when the probe of its head got no answer from its
     * server in time, with that server, e.g. "timed out (rr5---sn-4g5e6nzl.googlevideo.com)". Null otherwise. Its formats can't be
     * played without a head, but the client has the stream: it's the network's failure, not an answer with nothing to play (VCKH1W13
     * #1, Z16EV9TS #1: taken for one, and three more clients tried over 40 s).
     */
    default String getLiveHeadFailure() {
        return null;
    }
    /**
     * The probe that failed (see {@link #getLiveHeadFailure()}) was made in this fetch. False for one left out because its server
     * had just timed out before.
     */
    default boolean isLiveHeadProbed() {
        return false;
    }
    /**
     * Number of the stream first segment
     */
    int getStartSegmentNum();
    /**
     * Media time of the stream first segment (see getStartSegmentNum), -1 when unknown.<br/>
     * Used inside live streams
     */
    long getStartSegmentTimeUs();
    /**
     * Precise segment duration.<br/>
     * Used inside live streams
     */
    int getSegmentDurationUs();
    String getPaidContentText();

    /**
     * The cards the creator put over the end of the video (see EndScreenItem). Empty when it has none.<br/>
     * Null when the response doesn't tell: the client it came from may not send them (see MediaItemService#getEndScreenObserve).
     */
    default List<EndScreenItem> getEndScreen() {
        return null;
    }
    String getVideoPlaybackUstreamerConfig();
    String getServerAbrStreamingUrl();
    /**
     * Its streams expire in less than this: it isn't reused, and a video played again after a long pause is fetched again first
     */
    long STREAMS_EXPIRE_MARGIN_MS = 5 * 60_000;
    /**
     * When its streams' URLs stop working (YouTube gives them about 6 h), on this device's clock (see System#currentTimeMillis): when
     * it was made plus how long the server gave them, not the server's time, which the device's clock may be off from. 0 when
     * unknown.
     */
    long getStreamsExpireTimeMs();
    /**
     * When it was made, on this device's clock (see System#currentTimeMillis): e.g. how old the formats a reload took are
     */
    long getCreatedTimeMs();
    String getPoToken();
    String getVisitorCookie();
    ClientInfo getClientInfo();

    /**
     * Its formats were asked with the account: the TV sign-in's (see isAuth), or a VR client's own sign-in's
     */
    default boolean isSignedIn() {
        return isAuth();
    }

    interface ClientInfo {
        String getClientName();
        String getClientVersion();
        String getOsName();
        String getOsVersion();
        String getUserAgent();

        /**
         * Of a client that says what device it runs on (e.g. ANDROID_VR's "Oculus"), as its player request does: its SABR stream says
         * the same. Null for one that doesn't.
         */
        default String getDeviceMake() {
            return null;
        }

        /**
         * E.g. ANDROID_VR's "Quest 3", see getDeviceMake
         */
        default String getDeviceModel() {
            return null;
        }

        /**
         * Of an Android client, as its player request says, see getDeviceMake. 0 for another one.
         */
        default int getAndroidSdkVersion() {
            return 0;
        }
    }
}
