package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoContent;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoHeaders;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.ResponseBody;
import okio.Timeout;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A live stream's head probes, each waited for its limit at most whatever its request is stuck in, a second request alongside a first
 * that hasn't answered (see LiveHeadProbe). The headers had the client's timeouts (VCKH1W13 #2: 20.5 s), and so had the segment asked
 * after them: a server that didn't answer cost 20 s at each. And what the fetch is told of a probe that timed out.
 */
@RunWith(RobolectricTestRunner.class)
public class LiveHeadProbeTest {
    /**
     * Waited out, in the tests of requests that don't answer: long enough for one to have begun on a busy computer
     */
    private static final long FIRST_MS = 1_000;
    private static final long TRY_MS = 1_000;
    /**
     * Never waited out: a request that answers in the test does first. Past it, a probe didn't end at its limit (the client's timeouts
     * are 20 s).
     */
    private static final long LATE_MS = 15_000;
    private static final String HOST = "rr3---sn-probetest.googlevideo.com";
    private static final String URL = "https://" + HOST + "/videoplayback?id=secret&itag=140&source=yt_live_broadcast";
    private static final String SABR_HOST = "rr5---sn-probetest.googlevideo.com";
    private static final String SABR_URL = "https://" + SABR_HOST + "/videoplayback?id=secret&sabr=1";
    /**
     * Ends the requests left hanging, once the test has what it wants
     */
    private final CountDownLatch mRelease = new CountDownLatch(1);
    private final List<FakeCall<?>> mCalls = Collections.synchronizedList(new ArrayList<>());

    @After
    public void tearDown() {
        mRelease.countDown();
        SabrLiveHead.setSource(null);
        LiveHeadProbe.forgetSabrHeadTimeouts(SABR_HOST);
        LiveHeadProbe.forgetSabrHeadTimeouts(HOST);
    }

    /**
     * (b): the segment asked after the headers had the client's timeouts. Now it ends at the probe's limit, with what's told of a
     * request that timed out naming its server (see .claude/rules/network-error-hostnames.md of the app), never the URL's query.
     */
    @Test
    public void aSegmentThatDoesntAnswerEndsAtTheProbesLimit() {
        LiveHeadProbe probe = new LiveHeadProbe(FIRST_MS, TRY_MS);
        long startMs = System.currentTimeMillis();

        try {
            probe.getSegment(URL, url -> call(-1, null), null);
            fail("answered");
        } catch (IllegalStateException e) {
            long tookMs = System.currentTimeMillis() - startMs;
            assertTrue("took " + tookMs, tookMs >= FIRST_MS + TRY_MS - 20 && tookMs < LATE_MS);
            assertEquals("timed out (" + HOST + ")", ConnectionErrors.describeWithHost(e));
            assertFalse(e.getMessage(), e.getMessage().contains("secret"));
        }

        // Both requests made, and stopped
        assertEquals(2, mCalls.size());
        assertTrue(mCalls.get(0).isCanceled());
        assertTrue(mCalls.get(1).isCanceled());
        assertEquals("timed out (" + HOST + ")", probe.getTimeout());
        assertTrue(probe.isProbed());
    }

    @Test
    public void aSegmentThatAnswersIsAskedForOnce() {
        LiveHeadProbe probe = new LiveHeadProbe(LATE_MS, LATE_MS);

        assertNotNull(probe.getSegment(URL, url -> call(0, Response.success(segment())), null));

        assertEquals(1, mCalls.size());
        assertNull(probe.getTimeout());
    }

    /**
     * The first request hung: the one asked alongside it answered
     */
    @Test
    public void aSegmentAskedAgainAlongsideAHungOneIsTaken() {
        LiveHeadProbe probe = new LiveHeadProbe(FIRST_MS, LATE_MS);
        AtomicInteger made = new AtomicInteger();

        DashInfoContent answer = probe.getSegment(URL,
                url -> made.incrementAndGet() == 1 ? call(-1, null) : call(0, Response.success(segment())), null);

        assertNotNull(answer);
        assertEquals(2, mCalls.size());
        assertTrue(mCalls.get(0).isCanceled());
        assertNull(probe.getTimeout());
    }

    /**
     * An answer that can't be read is the server's: thrown at once, not asked for again alongside
     */
    @Test
    public void aSegmentThatCantBeReadIsThrownAsBefore() {
        LiveHeadProbe probe = new LiveHeadProbe(LATE_MS, LATE_MS);

        try {
            probe.getSegment(URL, url -> new FakeCall<ResponseBody>(0, null) {
                @Override
                public Response<ResponseBody> execute() {
                    throw new NumberFormatException("For input string: \"\"");
                }
            }, null);
            fail("answered");
        } catch (NumberFormatException e) {
            assertEquals(1, mCalls.size());
        }
    }

    /**
     * Item 17: the headers end at the probe's limit too, for the segment to be asked next
     */
    @Test
    public void headersThatDontAnswerEndAtTheProbesLimit() {
        LiveHeadProbe probe = new LiveHeadProbe(FIRST_MS, TRY_MS);
        long startMs = System.currentTimeMillis();

        try {
            probe.getHeaders(URL, url -> call(-1, null), null);
            fail("answered");
        } catch (IllegalStateException e) {
            assertTrue(System.currentTimeMillis() - startMs < LATE_MS);
            assertEquals("timed out (" + HOST + ")", ConnectionErrors.describeWithHost(e));
        }

        assertEquals("timed out (" + HOST + ")", probe.getTimeout());
    }

    @Test
    public void refusedHeadersAreThrownAsBefore() {
        LiveHeadProbe probe = new LiveHeadProbe(LATE_MS, LATE_MS);

        try {
            probe.getHeaders(URL, url -> call(0, Response.error(403, ResponseBody.create("", (MediaType) null))), null);
            fail("answered");
        } catch (FormatUrlRefusedException e) {
            assertEquals(1, mCalls.size());
            assertNull(probe.getTimeout());
        }
    }

    @Test
    public void headersThatTellTheHeadAreRead() {
        LiveHeadProbe probe = new LiveHeadProbe(LATE_MS, LATE_MS);
        Headers headers = Headers.of("X-Head-Seqnum", "122185", "X-Head-Time-Millis", "244370000", "X-Walltime-Ms", "1797000000000");

        DashInfoHeaders info = probe.getHeaders(URL, url -> call(0, Response.success(null, headers)), null);

        assertNotNull(info);
        assertEquals(1, mCalls.size());
    }

    /**
     * A probe whose server didn't answer: the next isn't made, and what's told says so (see MediaItemFormatInfo#isLiveHeadProbed)
     */
    @Test
    public void aSabrHeadWhoseServerTimedOutIsntAskedAgain() {
        AtomicInteger fetches = new AtomicInteger();
        SabrLiveHead.setSource(new HangingSource(fetches));

        LiveHeadProbe first = new LiveHeadProbe(FIRST_MS, TRY_MS);
        assertNull(sabrHead(first));
        assertEquals("timed out (" + SABR_HOST + ")", first.getTimeout());
        assertTrue(first.isProbed());
        assertTrue(first.isSabrHeadUnanswered());
        assertEquals(2, fetches.get());

        LiveHeadProbe second = new LiveHeadProbe(FIRST_MS, TRY_MS);
        assertNull(sabrHead(second));
        assertEquals("timed out (" + SABR_HOST + ")", second.getTimeout());
        assertFalse(second.isProbed());
        assertTrue(second.isSabrHeadUnanswered());
        assertEquals(2, fetches.get());
    }

    @Test
    public void aSabrHeadThatAnswersIsTaken() {
        SabrLiveHead head = new SabrLiveHead(122185, 244370000, 1797000000000L);
        SabrLiveHead.setSource(new SabrLiveHead.Source() {
            @Override
            public SabrLiveHead fetch(String serverAbrStreamingUrl, String videoPlaybackUstreamerConfig, @Nullable String poToken,
                                      MediaItemFormatInfo.ClientInfo clientInfo, SabrLiveHead.Format audio,
                                      @Nullable SabrLiveHead.Format video, long timeoutMs) {
                return head;
            }
        });
        LiveHeadProbe probe = new LiveHeadProbe(LATE_MS, LATE_MS);

        assertSame(head, sabrHead(probe));
        assertNull(probe.getTimeout());
        assertFalse(probe.isSabrHeadUnanswered());
    }

    @Test
    public void noSourceNoHead() {
        LiveHeadProbe probe = new LiveHeadProbe(LATE_MS, LATE_MS);

        assertNull(sabrHead(probe));
        assertNull(probe.getTimeout());
    }

    /**
     * Told as RetrofitHelper#getResponse tells a request that got no answer: with its URL, the query left out
     */
    @Test
    public void aRequestWithNoAnswerNamesItsServer() {
        IllegalStateException timedOut = LiveHeadProbe.noAnswer(URL, true, null);
        IllegalStateException cancelled = LiveHeadProbe.noAnswer(URL, false, null);

        assertEquals("timed out (" + HOST + ")", ConnectionErrors.describeWithHost(timedOut));
        assertFalse(timedOut.getMessage(), timedOut.getMessage().contains("secret"));
        // Cancelled: not the connection's failure
        assertNull(ConnectionErrors.describe(cancelled));
        assertEquals("refused (" + HOST + ")",
                ConnectionErrors.describeWithHost(LiveHeadProbe.noAnswer(URL, false, new java.net.ConnectException("refused"))));
    }

    private SabrLiveHead sabrHead(LiveHeadProbe probe) {
        return probe.getSabrHead(SABR_URL, "config", null, CLIENT, new SabrLiveHead.Format(140, 1, null, 48_000), null, null);
    }

    /**
     * What's read of it: see DashInfoContentTest
     */
    private static ResponseBody segment() {
        return ResponseBody.create("Sequence-Number: 122185", (MediaType) null);
    }

    /**
     * @param answerAfterMs -1: hangs till cancelled or the test ends
     */
    private <T> Call<T> call(long answerAfterMs, @Nullable Response<T> answer) {
        return new FakeCall<>(answerAfterMs, answer);
    }

    private class FakeCall<T> implements Call<T> {
        private final long mAnswerAfterMs;
        @Nullable
        private final Response<T> mAnswer;
        private final CountDownLatch mCancelled = new CountDownLatch(1);

        FakeCall(long answerAfterMs, @Nullable Response<T> answer) {
            mAnswerAfterMs = answerAfterMs;
            mAnswer = answer;
            mCalls.add(this);
        }

        @Override
        public Response<T> execute() throws IOException {
            try {
                if (mAnswerAfterMs < 0) {
                    // A lookup that hangs: the cancel isn't heard till the test ends
                    mRelease.await(LATE_MS * 2, TimeUnit.MILLISECONDS);
                    throw new IOException("Canceled");
                }

                Thread.sleep(mAnswerAfterMs);
            } catch (InterruptedException e) {
                throw new java.io.InterruptedIOException();
            }

            return mAnswer;
        }

        @Override
        public void enqueue(Callback<T> callback) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isExecuted() {
            return false;
        }

        @Override
        public void cancel() {
            mCancelled.countDown();
        }

        @Override
        public boolean isCanceled() {
            return mCancelled.getCount() == 0;
        }

        @SuppressWarnings("MethodDoesntCallSuperMethod")
        @Override
        public Call<T> clone() {
            return new FakeCall<>(mAnswerAfterMs, mAnswer);
        }

        @Override
        public Request request() {
            return new Request.Builder().url(URL).build();
        }

        @Override
        public Timeout timeout() {
            return Timeout.NONE;
        }
    }

    /**
     * Its requests hang till their probe gives up
     */
    private static final class HangingSource implements SabrLiveHead.Source {
        private final AtomicInteger mFetches;

        HangingSource(AtomicInteger fetches) {
            mFetches = fetches;
        }

        @Override
        public SabrLiveHead fetch(String serverAbrStreamingUrl, String videoPlaybackUstreamerConfig, @Nullable String poToken,
                                  MediaItemFormatInfo.ClientInfo clientInfo, SabrLiveHead.Format audio,
                                  @Nullable SabrLiveHead.Format video, long timeoutMs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SabrLiveHead fetch(String serverAbrStreamingUrl, String videoPlaybackUstreamerConfig, @Nullable String poToken,
                                  MediaItemFormatInfo.ClientInfo clientInfo, SabrLiveHead.Format audio,
                                  @Nullable SabrLiveHead.Format video, long timeoutMs, @Nullable SabrLiveHead.Progress progress)
                throws IOException {
            mFetches.incrementAndGet();
            CountDownLatch cancelled = new CountDownLatch(1);
            progress.at(SabrLiveHead.Progress.PHASE_LOOKUP, SABR_HOST);
            progress.setCancel(cancelled::countDown);

            try {
                cancelled.await(LATE_MS * 2, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            throw new IOException("Canceled");
        }
    }

    private static final MediaItemFormatInfo.ClientInfo CLIENT = new MediaItemFormatInfo.ClientInfo() {
        @Override
        public String getClientName() {
            return "TVHTML5";
        }

        @Override
        public String getClientVersion() {
            return "7.20261201";
        }

        @Override
        public String getOsName() {
            return null;
        }

        @Override
        public String getOsVersion() {
            return null;
        }

        @Override
        public String getUserAgent() {
            return null;
        }
    };
}
