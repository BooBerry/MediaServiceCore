package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoContent;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoHeaders;

import java.io.EOFException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.security.cert.CertificateException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.net.ssl.SSLPeerUnverifiedException;

import okhttp3.HttpUrl;
import okhttp3.ResponseBody;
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
     * SABR_HEAD_TRY_MS, and the first answer of the two is taken (see getSabrHead, ProbeRace). It goes to the URL's other server when it
     * names one (see #toFallbackUrl): HEMZ3F61 lost 7.5 s three times to two tries at one server, and the only second try that answered
     * did in 0.18 s, so it isn't waited for 2.5 s any more, as before. 3GA34NQZ N6Sqn8meBKQ: the first try
     * took 6.0 s and the one after it answered in 1.7 s, a 16.5 s start. The fetch waits SABR_HEAD_FIRST_TRY_MS + SABR_HEAD_TRY_MS
     * for the head at most, whatever its requests are stuck in: CVA62TES's first try, cut at 2.5 s by its call's timeout, ran 21.1 s.
     * The same for the headers of a live format URL, which had the client's timeouts (VCKH1W13 #2's ran 20.5 s before it failed, where
     * the request after it answered in 0.46 s), and for the segment asked after them, which had them too.
     */
    static final long SABR_HEAD_FIRST_TRY_MS = 1_200;
    static final long SABR_HEAD_TRY_MS = 5_000;
    /**
     * A media server that left a live head's probe unanswered (its SABR head's, its headers' or its segment's) isn't asked again this
     * long, only the stream's other one, if it names one: with none, the fetch goes on without the head at once, as it did after the
     * time of the two tries (see getSabrHead), and the app moves to another client, whose stream is on other servers
     * (see VideoInfo#getLiveHeadFailure). electriceel VE0X8AY2, XFJS9T69, XG5MGK7R: one live stream opened three times in twenty
     * minutes paid the 7.5 s each time, on a server that answered none of them. D44FYG3D: the headers' and the segment's probes asked
     * such a server again, 6-20 s in each of six opens, none of which played.<br/>
     * A fetch that can't go on without the answer (the headers' and the segment's) asks again a server that failed in a fetch before (see
     * #getNeededTryUrls).
     */
    private static final long SABR_HEAD_SKIP_MS = 5 * 60_000;
    /**
     * One that answered with a failure of its own (an HTTP 5xx): it may be over soon (HEMZ3F61 #2: one 503, then it played on)
     */
    private static final long SERVER_ERROR_SKIP_MS = 30_000;
    /**
     * By media server (the URL's host): how a live head's probe of it last failed. Guarded by itself: two fetches may probe at once.
     */
    private static final Map<String, Failure> sFailures = new HashMap<>();
    private static final int HTTP_FORBIDDEN = 403;
    private static final int HTTP_SERVER_ERROR = 500;
    private static final String HTTP_ERROR = "HTTP ";
    private static final String GOOGLEVIDEO_SUFFIX = ".googlevideo.com";
    private static final Pattern HOST_LABEL = Pattern.compile("[A-Za-z0-9-]+");

    /**
     * Of a media server (see SABR_HEAD_SKIP_MS)
     */
    private static final class Failure {
        /**
         * ConnectionErrors#TIMED_OUT, or an HTTP code, e.g. "HTTP 503"
         */
        final String reason;
        /**
         * Elapsed realtime
         */
        final long atMs;

        Failure(String reason, long atMs) {
            this.reason = reason;
            this.atMs = atMs;
        }

        long getSkipMs() {
            return ConnectionErrors.TIMED_OUT.equals(reason) ? SABR_HEAD_SKIP_MS : SERVER_ERROR_SKIP_MS;
        }
    }

    /**
     * The fetch's stages of the probes (see FetchStages): one for each wait of a probe (see ProbeRace.Stages)
     */
    public static final String STAGE_SABR_HEAD = "sabr head";
    public static final String STAGE_HEADERS = "headers";
    public static final String STAGE_SEGMENT = "segment";
    private final long mFirstTryMs;
    private final long mTryMs;
    private boolean mIsSabrHeadUnanswered;
    @Nullable
    private String mTimeout;
    private boolean mIsProbed;
    /**
     * The media servers that failed a probe of this fetch (see #getNeededTryUrls): the tries run on threads of their own
     */
    private final Set<String> mFailedHosts = Collections.synchronizedSet(new HashSet<>());

    /**
     * A request of a probe: made anew for each try
     */
    public interface Calls<T> {
        /**
         * @param url the probe's, or the one of the stream's other server (see #toFallbackUrl)
         */
        Call<T> make(String url);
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
     * Of the last probe that got no answer in time, the SABR head's, the headers' or the segment's, or a server's own failure: why, with
     * its server, e.g. "timed out (rr5---sn-4g5e6nzl.googlevideo.com)", "HTTP 503 (rr5---sn-4g5e6nzl.googlevideo.com)". Null for none.
     * What the app is told of a live stream left without a head (see MediaItemFormatInfo#getLiveHeadFailure).
     */
    @Nullable
    public String getTimeout() {
        return mTimeout;
    }

    /**
     * That probe (see getTimeout) was made in this fetch, not left out for its server having failed a moment before (see
     * SABR_HEAD_SKIP_MS)
     */
    public boolean isProbed() {
        return mIsProbed;
    }

    private void onUnanswered(String reason, @Nullable String host, boolean isProbed) {
        mTimeout = withHost(reason, host);
        mIsProbed = isProbed;
    }

    /**
     * The URLs of a probe's two tries: the one given, then the stream's other server's (see #toFallbackUrl), or the one given again when it
     * names none. One whose server failed a moment before (see SABR_HEAD_SKIP_MS) isn't asked.
     *
     * @return null when none is left to ask
     */
    @Nullable
    private static String[] getTryUrls(String url) {
        String fallbackUrl = toFallbackUrl(url);
        boolean isFailed = getFailure(getHost(url), android.os.SystemClock.elapsedRealtime()) != null;

        if (fallbackUrl == null) {
            return isFailed ? null : new String[] {url, url};
        }

        boolean isFallbackFailed = getFailure(getHost(fallbackUrl), android.os.SystemClock.elapsedRealtime()) != null;

        if (isFailed && isFallbackFailed) {
            return null;
        }

        return new String[] {isFailed ? fallbackUrl : url, isFallbackFailed ? url : fallbackUrl};
    }

    /**
     * As #getTryUrls, for a request the fetch fails without: only a server that failed in this fetch isn't asked again. One that failed in
     * a fetch before is, when no other is left: the video is tried again after a network that was down, and its live stream's servers,
     * each timed out then, failed every fetch of the next SABR_HEAD_SKIP_MS without being asked.
     *
     * @return null when none is left to ask
     */
    @Nullable
    private String[] getNeededTryUrls(String url) {
        String[] urls = getTryUrls(url);

        if (urls != null) {
            return urls;
        }

        String fallbackUrl = toFallbackUrl(url);
        String otherUrl = fallbackUrl != null ? fallbackUrl : url;
        boolean isFailed = mFailedHosts.contains(getHost(url));
        boolean isOtherFailed = mFailedHosts.contains(getHost(otherUrl));

        if (isFailed && isOtherFailed) {
            return null;
        }

        return new String[] {isFailed ? otherUrl : url, isOtherFailed ? url : otherUrl};
    }

    /**
     * The URL on the host the player goes on at when its own doesn't answer, as electriceel's GoogleVideoHosts#toFallbackUrl makes it:
     * r{fvip}---{the second of mn's networks}.googlevideo.com. Null when the URL names none (e.g. its parameters are in its path).
     */
    @Nullable
    @VisibleForTesting
    static String toFallbackUrl(String url) {
        HttpUrl parsed = HttpUrl.parse(url);

        if (parsed == null || !parsed.host().endsWith(GOOGLEVIDEO_SUFFIX)) {
            return null;
        }

        String server = parsed.queryParameter("fvip");
        String networks = parsed.queryParameter("mn");
        String[] network = networks != null ? networks.split(",") : new String[0];

        if (server == null || network.length < 2 || !HOST_LABEL.matcher(server).matches() || !HOST_LABEL.matcher(network[1]).matches()) {
            return null;
        }

        String host = "r" + server + "---" + network[1] + GOOGLEVIDEO_SUFFIX;

        return host.equalsIgnoreCase(parsed.host()) ? null
                : parsed.newBuilder().host(host).addQueryParameter("fallback_count", "1").build().toString();
    }

    /**
     * No server of the probe's is left to ask (see #getTryUrls): the stage says how the first one failed and when
     */
    private Failure onNotAsked(String stage, String url) {
        String host = getHost(url);
        long nowMs = android.os.SystemClock.elapsedRealtime();
        Failure failure = getFailure(host, nowMs);

        // Its time was up a moment ago: as it was told
        if (failure == null) {
            failure = new Failure(ConnectionErrors.TIMED_OUT, nowMs);
        }

        FetchStages.mark(stage, withHost("not asked: " + failure.reason + " " + (nowMs - failure.atMs) / 1_000 + " s ago", host));
        onUnanswered(failure.reason, host, false);

        return failure;
    }

    /**
     * The probe's servers left it unanswered: but for one that answered with a failure of its own (see #notingFailure), which is skipped
     * for less time
     */
    private void onTimedOut(String[] tryUrls, @Nullable String host, Set<String> brokenHosts) {
        onUnanswered(ConnectionErrors.TIMED_OUT, host, true);

        for (String url : tryUrls) {
            // It broke a connection of this probe, and hung another at most: one that answers at times is asked by the next fetch
            if (brokenHosts.contains(getHost(url))) {
                continue;
            }

            mFailedHosts.add(getHost(url));

            if (getFailure(getHost(url), android.os.SystemClock.elapsedRealtime()) == null) {
                noteSabrHeadTimedOut(getHost(url));
            }
        }
    }

    /**
     * A try's request: its server's own failure (e.g. "HTTP 503") is noted for that server, however the probe's other try ends
     */
    private <T> ProbeRace.Request<T> notingFailure(String url, ProbeRace.Texts texts, ProbeRace.Request<T> request) {
        return (limitMs, progress) -> {
            try {
                return request.run(limitMs, progress);
            } catch (Exception e) {
                if (texts.isServerFailure(e)) {
                    mFailedHosts.add(getHost(url));
                    noteFailure(getHost(url), texts.ofError(e), android.os.SystemClock.elapsedRealtime());
                }

                throw e;
            }
        };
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

        String[] urls = getTryUrls(sabrUrl);

        // Its servers answered none of its probes a moment ago (see SABR_HEAD_SKIP_MS): without the head, as after they timed out
        if (urls == null) {
            onNotAsked(STAGE_SABR_HEAD, sabrUrl);
            mIsSabrHeadUnanswered = true;
            return null;
        }

        ProbeRace.Request<SabrLiveHead> request = notingFailure(urls[0], SABR_HEAD_TEXTS,
                (limitMs, progress) -> source.fetch(urls[0], ustreamerConfig, poToken, client, audio, video, limitMs, progress));
        ProbeRace.Request<SabrLiveHead> other = urls[1].equals(urls[0]) ? request : notingFailure(urls[1], SABR_HEAD_TEXTS,
                (limitMs, progress) -> source.fetch(urls[1], ustreamerConfig, poToken, client, audio, video, limitMs, progress));
        ProbeRace.Outcome<SabrLiveHead> outcome = ProbeRace.run(request, other, mFirstTryMs, mTryMs,
                new ProbeStages(STAGE_SABR_HEAD, detail), SABR_HEAD_TEXTS);

        if (outcome.isSecondTryMade) {
            mIsSabrHeadUnanswered = true;
        }

        if (outcome.isAnswered) {
            Log.d(TAG, "SABR live %s", outcome.value);
            forgetSabrHeadTimeouts(outcome.host);

            return outcome.value;
        }

        if (outcome.isTimedOut) {
            Log.e(TAG, "SABR live head timed out after %s ms", mFirstTryMs + mTryMs);
            // Not a probe the fetch's cancel cut short (see ProbeRace.Outcome#isCancelled): the servers were waited out
            onTimedOut(urls, outcome.host != null ? outcome.host : getHost(sabrUrl), outcome.brokenHosts);
        } else if (outcome.isCancelled) {
            mIsSabrHeadUnanswered = true;
        } else if (outcome.error != null) {
            Log.e(TAG, "SABR live head: %s", outcome.error.getMessage());

            if (SABR_HEAD_TEXTS.isServerFailure(outcome.error)) {
                mIsSabrHeadUnanswered = true;
                onUnanswered(outcome.error.getMessage(), outcome.host, true);
            }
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
     *                               in time, or a server's own failure, e.g. "HTTP 503 (rr3---sn-4g5e6nzl.googlevideo.com)": the segment
     *                               is asked next, as after a request that failed, of a server that didn't (see SABR_HEAD_SKIP_MS).
     *                               D44FYG3D: a 503's headers were read for the head eight times, and the same server asked again.
     */
    public DashInfoHeaders getHeaders(String url, Calls<Void> calls, @Nullable String detail) {
        return race(STAGE_HEADERS, url, detail, (tryUrl, progress) -> {
            Call<Void> call = calls.make(tryUrl);
            progress.setCancel(call::cancel);
            // Range doesn't work???
            Response<Void> response = RetrofitHelper.getResponse(call);

            if (response != null && response.code() == HTTP_FORBIDDEN) {
                throw new FormatUrlRefusedException(response.code());
            }

            checkServerFailure(response, tryUrl);

            return new DashInfoHeaders(response != null ? response.headers() : null);
        });
    }

    /**
     * The stream's newest segment, asked when the headers didn't tell, waited for as they are. It had the client's timeouts: after a
     * headers probe given up at 7.5 s, a server that didn't answer cost 20 s more here. Each of the two waits is a "segment" stage, its
     * detail as the headers'.<br/>
     * Before, it was read as a manifest first, which gave nothing for every segment, so its content was never asked and the fetch had
     * no head.
     *
     * @return null for an answer with nothing in it, as before
     * @throws IllegalStateException the request's own (it failed on its connection), or for no answer in time, named as a request that
     *                               timed out is (see RetrofitHelper#getResponse): it fails the fetch, as before, and what the user is
     *                               told names the server
     */
    @Nullable
    public DashInfoContent getSegment(String url, Calls<ResponseBody> calls, @Nullable String detail) {
        return race(STAGE_SEGMENT, url, detail, (tryUrl, progress) -> {
            Call<ResponseBody> call = calls.make(tryUrl);
            progress.setCancel(call::cancel);
            Response<ResponseBody> response = RetrofitHelper.getResponse(call);
            checkServerFailure(response, tryUrl);
            ResponseBody body = response != null ? response.body() : null;

            return body != null ? new DashInfoContent(body.bytes()) : null;
        });
    }

    private static void checkServerFailure(@Nullable Response<?> response, String url) {
        if (response != null && response.code() >= HTTP_SERVER_ERROR) {
            throw new ServerFailureException(HTTP_ERROR + response.code(), getHost(url));
        }
    }

    /**
     * The server answered with a failure of its own: e.g. "HTTP 503 (rr3---sn-4g5e6nzl.googlevideo.com)"
     */
    private static final class ServerFailureException extends IllegalStateException {
        /**
         * E.g. "HTTP 503"
         */
        final String reason;

        ServerFailureException(String reason, @Nullable String host) {
            super(withHost(reason, host));
            this.reason = reason;
        }
    }

    private interface Request<T> {
        @Nullable
        T run(String url, SabrLiveHead.Progress progress) throws Exception;
    }

    @Nullable
    private <T> T race(String stage, String url, @Nullable String detail, Request<T> request) {
        String[] urls = getNeededTryUrls(url);

        if (urls == null) {
            Failure failure = onNotAsked(stage, url);

            throw ConnectionErrors.TIMED_OUT.equals(failure.reason) ? noAnswer(url, true, null)
                    : new ServerFailureException(failure.reason, getHost(url));
        }

        // The fetch's own, when its thread has ones (another account's): the requests run on other threads
        Map<String, String> authHeaders = RetrofitOkHttpHelper.getRequestAuthHeaders();
        ProbeRace.Request<T> first = toProbe(request, urls[0], authHeaders);
        ProbeRace.Outcome<T> outcome = ProbeRace.run(first, urls[1].equals(urls[0]) ? first : toProbe(request, urls[1], authHeaders),
                mFirstTryMs, mTryMs, new ProbeStages(stage, detail), REQUEST_TEXTS);

        if (outcome.isAnswered) {
            return outcome.value;
        }

        if (outcome.error instanceof ServerFailureException) {
            onUnanswered(((ServerFailureException) outcome.error).reason, outcome.host, true);
        }

        if (outcome.error instanceof RuntimeException) {
            throw (RuntimeException) outcome.error;
        }

        if (outcome.error instanceof Error) {
            throw (Error) outcome.error;
        }

        if (outcome.isTimedOut) {
            Log.e(TAG, "Live %s timed out after %s ms", stage, mFirstTryMs + mTryMs);
            onTimedOut(urls, outcome.host != null ? outcome.host : getHost(url), outcome.brokenHosts);
        }

        // Named by the server that was waited for last (see ProbeRace.Outcome#host)
        String lastUrl = outcome.host != null && outcome.host.equals(getHost(urls[1])) ? urls[1] : urls[0];

        throw noAnswer(lastUrl, outcome.isTimedOut, outcome.error);
    }

    private <T> ProbeRace.Request<T> toProbe(Request<T> request, String url, Map<String, String> authHeaders) {
        return notingFailure(url, REQUEST_TEXTS, (limitMs, progress) -> {
            progress.at(null, getHost(url));

            return RetrofitOkHttpHelper.callWithAuthHeaders(authHeaders, () -> request.run(url, progress));
        });
    }

    /**
     * Of a request the probe stopped waiting for, as RetrofitHelper#getResponse throws for one that timed out or was interrupted:
     * with its URL without the query, so that what's told of it names its server (see ConnectionErrors#describeWithHost), e.g. "timed
     * out (rr3---sn-4g5e6nzl.googlevideo.com)"
     *
     * @param isTimedOut false for a fetch that was cancelled, or a request that failed with a checked exception
     */
    public static IllegalStateException noAnswer(String url, boolean isTimedOut, @Nullable Throwable error) {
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
            return error.getMessage() != null && error.getMessage().startsWith(HTTP_ERROR);
        }

        @Override
        public boolean isServerFailure(Throwable error) {
            return error.getMessage() != null && error.getMessage().startsWith(HTTP_ERROR + "5");
        }

        @Override
        public boolean isBroken(Throwable error) {
            return isConnectionBroken(error);
        }

        @Override
        public String ofNoValue() {
            return "no head";
        }
    };

    /**
     * How a stage of a format URL's request that failed is told: by the class of what the request threw, as before (see
     * FetchStages#time), a server's own failure by its code. A 403, or an answer that can't be read, is an answer, which the other
     * request would get too.
     */
    private static final ProbeRace.Texts REQUEST_TEXTS = new ProbeRace.Texts() {
        @Override
        public String ofError(Throwable error) {
            return error instanceof ServerFailureException ? ((ServerFailureException) error).reason : error.getClass().getSimpleName();
        }

        @Override
        public boolean isAnswer(Throwable error) {
            return error instanceof FormatUrlRefusedException || error instanceof ArithmeticException
                    || error instanceof NumberFormatException || error instanceof ServerFailureException;
        }

        @Override
        public boolean isServerFailure(Throwable error) {
            return error instanceof ServerFailureException;
        }

        @Override
        public boolean isBroken(Throwable error) {
            return isConnectionBroken(error);
        }

        @Nullable
        @Override
        public String ofNoValue() {
            return null;
        }
    };

    /**
     * The try's connection was made and broke: reset or closed, in its TLS handshake too. Not one refused or with no way to it, nor a
     * certificate that isn't the server's: the next would fail alike.
     */
    public static boolean isConnectionBroken(@Nullable Throwable error) {
        int depth = 0;

        for (Throwable cause = error; cause != null && depth < 10; cause = cause.getCause(), depth++) {
            if (cause instanceof CertificateException || cause instanceof SSLPeerUnverifiedException) {
                return false;
            }

            if (cause instanceof EOFException) {
                return true;
            }
        }

        String reason = ConnectionErrors.describe(error);

        return ConnectionErrors.BROKEN.equals(reason) || ConnectionErrors.TLS_FAILED.equals(reason);
    }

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
     * How a live head's probe of the server failed a moment ago (see SABR_HEAD_SKIP_MS): null for none, or no server
     */
    @Nullable
    private static Failure getFailure(@Nullable String host, long nowMs) {
        if (host == null) {
            return null;
        }

        synchronized (sFailures) {
            Failure failure = sFailures.get(host);

            if (failure != null && nowMs - failure.atMs >= failure.getSkipMs()) {
                sFailures.remove(host);
                return null;
            }

            return failure;
        }
    }

    /**
     * How long ago a live head's probe of the server failed (see #getFailure): -1 for none
     */
    @VisibleForTesting
    static long getSabrHeadTimedOutAgoMs(@Nullable String host, long nowMs) {
        Failure failure = getFailure(host, nowMs);

        return failure != null ? nowMs - failure.atMs : -1;
    }

    private static void noteSabrHeadTimedOut(@Nullable String host) {
        noteSabrHeadTimedOut(host, android.os.SystemClock.elapsedRealtime());
    }

    @VisibleForTesting
    static void noteSabrHeadTimedOut(@Nullable String host, long nowMs) {
        noteFailure(host, ConnectionErrors.TIMED_OUT, nowMs);
    }

    private static void noteFailure(@Nullable String host, String reason, long nowMs) {
        if (host == null) {
            return;
        }

        synchronized (sFailures) {
            // A few servers a run: the ones before were of streams long gone
            if (sFailures.size() >= 16 && !sFailures.containsKey(host)) {
                sFailures.clear();
            }

            sFailures.put(host, new Failure(reason, nowMs));
        }
    }

    /**
     * The server's SABR live head answered: its failure before is forgotten
     */
    @VisibleForTesting
    static void forgetSabrHeadTimeouts(@Nullable String host) {
        if (host == null) {
            return;
        }

        synchronized (sFailures) {
            sFailures.remove(host);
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
