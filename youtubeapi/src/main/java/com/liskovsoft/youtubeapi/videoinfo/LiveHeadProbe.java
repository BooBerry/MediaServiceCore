package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoHeaders;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;

import okhttp3.HttpUrl;
import retrofit2.Call;
import retrofit2.Response;

/**
 * The probes a fetch makes for a live stream's head (see VideoInfoServiceBase#getDashInfo, and the Innertube client's Player#getDashInfo):
 * its SABR head, the headers of a format URL, and the segment asked when the headers don't tell. Each is waited for
 * {@link #SABR_HEAD_FIRST_TRY_MS} + {@link #SABR_HEAD_TRY_MS} at most, whatever its request is stuck in, with a second request made
 * alongside a first that hasn't answered (see ProbeRace). One made for each fetch: it keeps what the fetch tells of its probes
 * (see {@link #getTimeout}).
 */
public final class LiveHeadProbe {
    private static final String TAG = LiveHeadProbe.class.getSimpleName();
    /**
     * The SABR live head's first try has this long alone: without its answer by then a second is made alongside it, which gets
     * SABR_HEAD_TRY_MS, and the first answer of the two is taken (see getSabrHead, ProbeRace). 3GA34NQZ N6Sqn8meBKQ: the first try
     * took 6.0 s and the one after it answered in 1.7 s, a 16.5 s start. The fetch waits SABR_HEAD_FIRST_TRY_MS + SABR_HEAD_TRY_MS
     * for the head at most, whatever its requests are stuck in: CVA62TES's first try, cut at 2.5 s by its call's timeout, ran 21.1 s.
     * The same for the headers of a live format URL, which had the client's timeouts (VCKH1W13 #2's ran 20.5 s before it failed, where
     * the request after it answered in 0.46 s), and for the segment asked after them, which had them too.
     */
    static final long SABR_HEAD_FIRST_TRY_MS = 2_500;
    static final long SABR_HEAD_TRY_MS = 5_000;
    /**
     * A media server whose SABR live head timed out isn't asked for it again this long: the fetch goes on without the head at once, as
     * it did after the 7.5 s of the two tries (see getSabrHead), and the app moves to another client, whose stream is on other servers
     * (see VideoInfo#getLiveHeadFailure). electriceel VE0X8AY2, XFJS9T69, XG5MGK7R: one live stream opened three times in twenty
     * minutes paid the 7.5 s each time, on a server that answered none of them.
     */
    private static final long SABR_HEAD_SKIP_MS = 5 * 60_000;
    /**
     * By media server (the SABR URL's host): when its live head last timed out, elapsed realtime. Guarded by itself: two fetches may
     * probe at once.
     */
    private static final Map<String, Long> sSabrHeadTimeouts = new HashMap<>();
    private static final int HTTP_FORBIDDEN = 403;
    /**
     * The fetch's stages of the probes (see FetchStages): one for each wait of a probe (see ProbeRace.Stages)
     */
    public static final String STAGE_SABR_HEAD = "sabr head";
    public static final String STAGE_HEADERS = "headers";
    public static final String STAGE_SEGMENT = "segment";
    public static final String STAGE_SEGMENT_CONTENT = "segment content";
    private final long mFirstTryMs;
    private final long mTryMs;
    private boolean mIsSabrHeadUnanswered;
    @Nullable
    private String mTimeout;
    private boolean mIsProbed;

    /**
     * A request of a probe: made anew for each try
     */
    public interface Calls<T> {
        Call<T> make();
    }

    public LiveHeadProbe() {
        this(SABR_HEAD_FIRST_TRY_MS, SABR_HEAD_TRY_MS);
    }

    @VisibleForTesting
    LiveHeadProbe(long firstTryMs, long tryMs) {
        mFirstTryMs = firstTryMs;
        mTryMs = tryMs;
    }

    /**
     * The SABR head's first try went unanswered for its time: the fetch's own second try isn't made. It made its own already, and a
     * third doesn't answer either (4ZGGSAYY wzyn3HDnymg: two probes of 5 s each before the start went on without it, left at 22.8 s).
     */
    public boolean isSabrHeadUnanswered() {
        return mIsSabrHeadUnanswered;
    }

    /**
     * Of the last probe that got no answer in time, the SABR head's, the headers' or the segment's: why, with its server, e.g.
     * "timed out (rr5---sn-4g5e6nzl.googlevideo.com)". Null for none. What the app is told of a live stream left without a head (see
     * MediaItemFormatInfo#getLiveHeadFailure).
     */
    @Nullable
    public String getTimeout() {
        return mTimeout;
    }

    /**
     * That probe (see getTimeout) was made in this fetch, not left out for having timed out a moment before (see SABR_HEAD_SKIP_MS)
     */
    public boolean isProbed() {
        return mIsProbed;
    }

    private void onTimedOut(@Nullable String host, boolean isProbed) {
        mTimeout = withHost(ConnectionErrors.TIMED_OUT, host);
        mIsProbed = isProbed;
    }

    /**
     * The head is waited for SABR_HEAD_FIRST_TRY_MS + SABR_HEAD_TRY_MS at most, its requests on threads of their own (see ProbeRace):
     * the first try alone, then, when it hasn't answered in SABR_HEAD_FIRST_TRY_MS, a second alongside it, the first answer of the
     * two taken. Each of the two waits is a "sabr head" stage, its detail how it ended when it didn't with the head and, of a try
     * with no answer, what it waited in and its server: e.g. "timed out 2500 ms, in lookup 2480 ms
     * (rr5---sn-4g5e6nzl.googlevideo.com)", "HTTP 403 (rr5---sn-4g5e6nzl.googlevideo.com)", "no head", "the first try answered";
     * of a second wait with no answer, both tries: "timed out 5000 ms, in TLS 4990 ms (rr5---sn-4g5e6nzl.googlevideo.com); first try
     * timed out 7500 ms, in lookup 7480 ms (rr5---sn-4g5e6nzl.googlevideo.com)" (3GA34NQZ: a 6.0 s try, and nothing said how it ended;
     * CVA62TES: a 2.5 s try that ran 21.1 s, and nothing said in what). The probe never fails the fetch: without the head, the answer
     * is as before (another client's is fetched).
     *
     * @param detail of the stages, before how they ended: e.g. "retry" for the fetch's second try
     * @return null for none: no source of it (see SabrLiveHead#getSource), an answer that doesn't tell, a failure, or no answer in time
     */
    @Nullable
    public SabrLiveHead getSabrHead(String sabrUrl, String ustreamerConfig, @Nullable String poToken, MediaItemFormatInfo.ClientInfo client,
                                    SabrLiveHead.Format audio, @Nullable SabrLiveHead.Format video, @Nullable String detail) {
        SabrLiveHead.Source source = SabrLiveHead.getSource();

        if (source == null) {
            return null;
        }

        String host = getHost(sabrUrl);
        long timedOutAgoMs = getSabrHeadTimedOutAgoMs(host);

        // Its server answered none of its probes a moment ago (see SABR_HEAD_SKIP_MS): without the head, as after they timed out
        if (timedOutAgoMs >= 0) {
            FetchStages.mark(STAGE_SABR_HEAD, withHost("not asked: timed out " + timedOutAgoMs / 1_000 + " s ago", host));
            mIsSabrHeadUnanswered = true;
            onTimedOut(host, false);
            return null;
        }

        ProbeRace.Outcome<SabrLiveHead> outcome = ProbeRace.run(
                (limitMs, progress) -> source.fetch(sabrUrl, ustreamerConfig, poToken, client, audio, video, limitMs, progress),
                mFirstTryMs, mTryMs, new ProbeStages(STAGE_SABR_HEAD, detail), SABR_HEAD_TEXTS);

        if (outcome.isSecondTryMade) {
            mIsSabrHeadUnanswered = true;
        }

        if (outcome.isAnswered) {
            Log.d(TAG, "SABR live %s", outcome.value);
            forgetSabrHeadTimeouts(host);

            return outcome.value;
        }

        if (outcome.isTimedOut) {
            Log.e(TAG, "SABR live head timed out after %s ms", mFirstTryMs + mTryMs);
            onTimedOut(outcome.host != null ? outcome.host : host, true);
            // Not a probe the fetch's cancel cut short (see ProbeRace.Outcome#isCancelled): the server was waited out
            noteSabrHeadTimedOut(host);
        } else if (outcome.isCancelled) {
            mIsSabrHeadUnanswered = true;
        } else if (outcome.error != null) {
            Log.e(TAG, "SABR live head: %s", outcome.error.getMessage());
        }

        return null;
    }

    /**
     * The headers of a live format URL, waited for as the SABR head is: asked again alongside when the first request hasn't answered
     * in SABR_HEAD_FIRST_TRY_MS, the first answer of the two taken. Each of the two waits is a "headers" stage, its detail how it
     * ended when it didn't with the headers: e.g. "timed out 2500 ms (rr3---sn-4g5e6nzl.googlevideo.com)",
     * "FormatUrlRefusedException (rr3---sn-4g5e6nzl.googlevideo.com)".
     *
     * @param detail of the stages, before how they ended: e.g. "retry" for the fetch's second try
     * @throws FormatUrlRefusedException the request's own (a 403), as before
     * @throws IllegalStateException the request's own (it failed on its connection, or its headers can't be read), or for no answer
     *                               in time: the segment is asked next, as after a request that failed
     */
    public DashInfoHeaders getHeaders(String url, Calls<Void> calls, @Nullable String detail) {
        return race(STAGE_HEADERS, url, detail, progress -> {
            Call<Void> call = calls.make();
            progress.setCancel(call::cancel);
            // Range doesn't work???
            Response<Void> response = RetrofitHelper.getResponse(call);

            if (response != null && response.code() == HTTP_FORBIDDEN) {
                throw new FormatUrlRefusedException(response.code());
            }

            return new DashInfoHeaders(response != null ? response.headers() : null);
        });
    }

    /**
     * A request asked when the headers didn't tell (the segment, then its content), waited for as they are. It had the client's
     * timeouts: after a headers probe given up at 7.5 s, a server that didn't answer cost 20 s more here. Each of the two waits is a
     * stage of that name, its detail as the headers'.
     *
     * @param stage {@link #STAGE_SEGMENT} or {@link #STAGE_SEGMENT_CONTENT}
     * @return null for an answer with nothing in it, as before
     * @throws IllegalStateException the request's own (it failed on its connection), or for no answer in time, named as a request that
     *                               timed out is (see RetrofitHelper#getResponse): it fails the fetch, as before, and what the user is
     *                               told names the server
     */
    @Nullable
    public <T> T getInTime(String stage, String url, Calls<T> calls, @Nullable String detail) {
        return race(stage, url, detail, progress -> {
            Call<T> call = calls.make();
            progress.setCancel(call::cancel);

            return RetrofitHelper.get(call);
        });
    }

    private interface Request<T> {
        @Nullable
        T run(SabrLiveHead.Progress progress) throws Exception;
    }

    @Nullable
    private <T> T race(String stage, String url, @Nullable String detail, Request<T> request) {
        String host = getHost(url);
        // The fetch's own, when its thread has ones (another account's): the requests run on other threads
        Map<String, String> authHeaders = RetrofitOkHttpHelper.getRequestAuthHeaders();

        ProbeRace.Outcome<T> outcome = ProbeRace.run((limitMs, progress) -> {
            progress.at(null, host);
            return RetrofitOkHttpHelper.callWithAuthHeaders(authHeaders, () -> request.run(progress));
        }, mFirstTryMs, mTryMs, new ProbeStages(stage, detail), REQUEST_TEXTS);

        if (outcome.isAnswered) {
            return outcome.value;
        }

        if (outcome.error instanceof RuntimeException) {
            throw (RuntimeException) outcome.error;
        }

        if (outcome.error instanceof Error) {
            throw (Error) outcome.error;
        }

        if (outcome.isTimedOut) {
            Log.e(TAG, "Live %s timed out after %s ms", stage, mFirstTryMs + mTryMs);
            onTimedOut(host, true);
        }

        throw noAnswer(url, outcome.isTimedOut, outcome.error);
    }

    /**
     * Of a request the probe stopped waiting for, as RetrofitHelper#getResponse throws for one that timed out or was interrupted:
     * with its URL without the query, so that what's told of it names its server (see ConnectionErrors#describeWithHost), e.g. "timed
     * out (rr3---sn-4g5e6nzl.googlevideo.com)"
     *
     * @param isTimedOut false for a fetch that was cancelled, or a request that failed with a checked exception
     */
    @VisibleForTesting
    static IllegalStateException noAnswer(String url, boolean isTimedOut, @Nullable Throwable error) {
        Throwable cause = error != null ? error : isTimedOut ? new SocketTimeoutException("timeout") : new InterruptedIOException("cancelled");
        HttpUrl parsed = HttpUrl.parse(url);

        return new IllegalStateException(parsed != null
                ? cause + ", request to " + parsed.newBuilder().query(null).fragment(null).build() : cause.toString(), cause);
    }

    /**
     * How a "sabr head" stage that failed is told: by what its source said, e.g. "HTTP 403" (see SabrLiveHead.Source#fetch)
     */
    private static final ProbeRace.Texts SABR_HEAD_TEXTS = new ProbeRace.Texts() {
        @Override
        public String ofError(Throwable error) {
            return error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
        }

        @Override
        public boolean isAnswer(Throwable error) {
            return error.getMessage() != null && error.getMessage().startsWith("HTTP ");
        }

        @Override
        public String ofNoValue() {
            return "no head";
        }
    };

    /**
     * How a stage of a format URL's request that failed is told: by the class of what the request threw, as before (see
     * FetchStages#time). A 403, or an answer that can't be read, is the server's own, which the other request would get too.
     */
    private static final ProbeRace.Texts REQUEST_TEXTS = new ProbeRace.Texts() {
        @Override
        public String ofError(Throwable error) {
            return error.getClass().getSimpleName();
        }

        @Override
        public boolean isAnswer(Throwable error) {
            return error instanceof FormatUrlRefusedException || error instanceof ArithmeticException
                    || error instanceof NumberFormatException;
        }

        @Nullable
        @Override
        public String ofNoValue() {
            return null;
        }
    };

    /**
     * The stages of a probe (see ProbeRace.Stages): each a stage of the fetch open on this thread
     */
    private static final class ProbeStages implements ProbeRace.Stages {
        private final String mName;
        @Nullable
        private final String mDetail;
        private FetchStages.Span mSpan;

        /**
         * @param detail of each stage, before how it ended
         */
        ProbeStages(String name, @Nullable String detail) {
            mName = name;
            mDetail = detail;
        }

        @Override
        public void begin() {
            mSpan = FetchStages.begin(mName);
        }

        @Override
        public void end(@Nullable String ending) {
            mSpan.end(mDetail == null ? ending : ending == null ? mDetail : mDetail + ", " + ending);
        }
    }

    /**
     * How long ago the server's SABR live head timed out, within SABR_HEAD_SKIP_MS: -1 for not within it, or no server
     */
    private static long getSabrHeadTimedOutAgoMs(@Nullable String host) {
        return getSabrHeadTimedOutAgoMs(host, android.os.SystemClock.elapsedRealtime());
    }

    @VisibleForTesting
    static long getSabrHeadTimedOutAgoMs(@Nullable String host, long nowMs) {
        if (host == null) {
            return -1;
        }

        synchronized (sSabrHeadTimeouts) {
            Long atMs = sSabrHeadTimeouts.get(host);

            if (atMs == null) {
                return -1;
            }

            long agoMs = nowMs - atMs;

            if (agoMs >= SABR_HEAD_SKIP_MS) {
                sSabrHeadTimeouts.remove(host);
                return -1;
            }

            return agoMs;
        }
    }

    private static void noteSabrHeadTimedOut(@Nullable String host) {
        noteSabrHeadTimedOut(host, android.os.SystemClock.elapsedRealtime());
    }

    @VisibleForTesting
    static void noteSabrHeadTimedOut(@Nullable String host, long nowMs) {
        if (host == null) {
            return;
        }

        synchronized (sSabrHeadTimeouts) {
            // A few servers a run: the ones before were of streams long gone
            if (sSabrHeadTimeouts.size() >= 16 && !sSabrHeadTimeouts.containsKey(host)) {
                sSabrHeadTimeouts.clear();
            }

            sSabrHeadTimeouts.put(host, nowMs);
        }
    }

    /**
     * The server's SABR live head answered: its timeout before is forgotten
     */
    @VisibleForTesting
    static void forgetSabrHeadTimeouts(@Nullable String host) {
        if (host == null) {
            return;
        }

        synchronized (sSabrHeadTimeouts) {
            sSabrHeadTimeouts.remove(host);
        }
    }

    /**
     * The URL's host, null when it has none or can't be read
     */
    @Nullable
    private static String getHost(@Nullable String url) {
        if (url == null) {
            return null;
        }

        try {
            return new java.net.URI(url).getHost();
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    /**
     * As RetrofitHelper#withHost: e.g. "timed out (rr5---sn-4g5e6nzl.googlevideo.com)"
     */
    private static String withHost(String reason, @Nullable String host) {
        return host != null ? reason + " (" + host + ")" : reason;
    }
}
