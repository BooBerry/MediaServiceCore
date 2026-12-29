package com.liskovsoft.youtubeapi.videoinfo.V2;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.NextExchanges;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.formatbuilders.storyboard.YouTubeStoryParser;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

/**
 * The storyboard in the web client's answer, asked without the account and a poToken: only the web clients list its 320x180 level.
 * TV, VISIONOS, iOS and ANDROID_VR stop at 160x90, and the larger sheets answer 403 with those clients' signatures. 25 of 31 videos
 * had the level, each asked in 141-431 ms (2026-12-21).
 */
public final class WebStoryboardLookup {
    private static final String TAG = WebStoryboardLookup.class.getSimpleName();
    /**
     * It answered with a storyboard: how large its frames are is told
     */
    public static final String RESULT_OK = "ok";
    /**
     * It answered without one, e.g. for the viewer's age
     */
    public static final String RESULT_NONE = "none";
    /**
     * It asked for a sign-in, or answered HTTP 429: not asked again for a while
     */
    public static final String RESULT_REFUSED = "refused";
    /**
     * No answer, or another HTTP error
     */
    public static final String RESULT_FAILED = "failed";
    /**
     * Not asked: refused lately
     */
    public static final String RESULT_PAUSED = "paused";

    interface Source {
        /**
         * @return null when the request got no answer
         */
        @Nullable
        VideoInfo ask(String videoId);
    }

    interface Clock {
        long nowMs();
    }

    public interface Listener {
        /**
         * On the thread that asked
         */
        void onLookup(Lookup lookup);
    }

    /**
     * How a video's lookup went, for the diagnostics. Not told of one answered from the last answer, nor of one dropped on its way
     * (another video opened).
     */
    public static final class Lookup {
        public final String videoId;
        /**
         * When it began, ms since the epoch
         */
        public final long ts;
        /**
         * -1 when it wasn't asked
         */
        public final long ms;
        /**
         * One of the RESULT_ constants
         */
        public final String result;
        /**
         * Of the largest there are, e.g. "320x180", null for none
         */
        @Nullable
        public final String frames;
        /**
         * Why there's none, e.g. "LOGIN_REQUIRED: Sign in to confirm you're not a bot", "HTTP 429 (www.youtube.com)", null when not known
         */
        @Nullable
        public final String reason;
        /**
         * Thrown by the request, null for none
         */
        @Nullable
        public final Throwable error;

        public Lookup(String videoId, long ts, long ms, String result, @Nullable String frames, @Nullable String reason,
                      @Nullable Throwable error) {
            this.videoId = videoId;
            this.ts = ts;
            this.ms = ms;
            this.result = result;
            this.frames = frames;
            this.reason = reason;
            this.error = error;
        }
    }

    private static final class Answer {
        final String videoId;
        @Nullable
        final String spec;

        Answer(String videoId, @Nullable String spec) {
            this.videoId = videoId;
            this.spec = spec;
        }
    }

    @Nullable
    private static volatile Listener sListener;
    private final Source mSource;
    private final Clock mClock;
    /**
     * Of the video asked for last: its player may be made again (e.g. to fix an error), and asks again then
     */
    @Nullable
    private volatile Answer mLastAnswer;
    /**
     * YouTube refused the requests, not the video: none is made till then
     */
    private volatile long mRefusedUntilMs = Long.MIN_VALUE;

    WebStoryboardLookup(Source source, Clock clock) {
        mSource = source;
        mClock = clock;
    }

    /**
     * Told of each lookup from now on, null for none
     */
    public static void setListener(@Nullable Listener listener) {
        sListener = listener;
    }

    /**
     * @return null when the answer has none
     * @throws IllegalStateException when there's no answer, e.g. "fromNullable result is null: HTTP 429 (www.youtube.com)", or the web
     * client asks for a sign-in
     */
    @Nullable
    String getSpec(String videoId) {
        Answer last = mLastAnswer;

        if (last != null && last.videoId.equals(videoId)) {
            return last.spec;
        }

        long ts = System.currentTimeMillis();
        long startMs = mClock.nowMs();

        if (startMs < mRefusedUntilMs) {
            tell(new Lookup(videoId, ts, -1, RESULT_PAUSED, null, null, null));
            throw new IllegalStateException(RxHelper.NULL_RESULT + ": the web client refused lately, not asked");
        }

        VideoInfo info;

        try {
            info = mSource.ask(videoId);
        } catch (RuntimeException e) {
            if (!NextExchanges.isCancellation(e)) {
                tell(new Lookup(videoId, ts, mClock.nowMs() - startMs, RESULT_FAILED, null, null, e));
            }

            throw e;
        }

        long ms = mClock.nowMs() - startMs;

        if (info == null) {
            String reason = RetrofitHelper.takeNoAnswerReason();
            boolean isRefused = reason.startsWith("HTTP 429");

            if (isRefused) {
                onRefused(reason);
            }

            tell(new Lookup(videoId, ts, ms, isRefused ? RESULT_REFUSED : RESULT_FAILED, null, reason, null));
            throw new IllegalStateException(RxHelper.NULL_RESULT + ": " + reason);
        }

        // The bot check, or the user's own private video: that one costs the videos after it their larger previews for a while
        if (info.isLoginRequired() && !info.isAgeGated()) {
            onRefused(info.getPlayabilityStatus());
            tell(new Lookup(videoId, ts, ms, RESULT_REFUSED, null, reasonOf(info), null));
            throw new IllegalStateException(RxHelper.NULL_RESULT + ": the web client asks for a sign-in: " + info.getPlayabilityStatus());
        }

        String spec = info.getStoryboardSpec();
        String frames = framesOf(spec);
        mLastAnswer = new Answer(videoId, spec);
        tell(new Lookup(videoId, ts, ms, frames != null ? RESULT_OK : RESULT_NONE, frames, frames != null ? null : reasonOf(info), null));

        return spec;
    }

    private static void tell(Lookup lookup) {
        Listener listener = sListener;

        if (listener != null) {
            listener.onLookup(lookup);
        }
    }

    /**
     * E.g. "LOGIN_REQUIRED: Sign in to confirm your age", null for a playable one
     */
    @Nullable
    private static String reasonOf(VideoInfo info) {
        String status = info.getPlayabilityStatusName();
        String reason = ClientAttempts.shortReason(info.getPlayabilityStatus());

        if (status == null || "OK".equals(status)) {
            return reason;
        }

        return reason != null ? status + ": " + reason : status;
    }

    @Nullable
    private static String framesOf(@Nullable String spec) {
        YouTubeStoryParser.Storyboard storyboard = YouTubeStoryParser.from(spec).extractStory();

        return storyboard != null ? storyboard.getGroupSize().getWidth() + "x" + storyboard.getGroupSize().getHeight() : null;
    }

    private void onRefused(@Nullable String reason) {
        Log.d(TAG, "Refused: %s. Not asked for %s min", reason, VideoInfoService.BOT_CHECK_SKIP_MS / 60_000);
        mRefusedUntilMs = mClock.nowMs() + VideoInfoService.BOT_CHECK_SKIP_MS;
    }
}
