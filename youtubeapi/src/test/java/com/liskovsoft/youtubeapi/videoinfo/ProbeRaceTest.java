package com.liskovsoft.youtubeapi.videoinfo;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A live head probe whose deadline holds, and whose second try runs alongside the first (see ProbeRace). CVA62TES: a 2.5 s SABR head
 * try ran 21.1 s, its call's timeout not ending a lookup that hung. VCKH1W13 #1, Z16EV9TS #1: a first try cut at 2.5 s and a second of
 * 5 s were both lost on networks whose other connections answered.
 */
public class ProbeRaceTest {
    /**
     * Waited out, in the tests of tries that don't answer: long enough for a try to have begun on a busy computer
     */
    private static final long FIRST_MS = 1_000;
    private static final long TRY_MS = 1_000;
    /**
     * Never waited out: a try that ends in the test does first. Past it, a probe didn't end at its limit.
     */
    private static final long LATE_MS = 20_000;
    private static final String HOST = "rr5---sn-4g5e6nzl.googlevideo.com";
    private static final String HOST_PATTERN = "\\(rr5---sn-4g5e6nzl\\.googlevideo\\.com\\)";
    private static final ProbeRace.Texts TEXTS = new ProbeRace.Texts() {
        @Override
        public String ofError(Throwable error) {
            return error.getMessage();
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
     * How each stage ended, in the order they did; "open" while one is
     */
    private final List<String> mStages = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger mOpenStages = new AtomicInteger();
    private final ProbeRace.Stages mRecorder = new ProbeRace.Stages() {
        @Override
        public void begin() {
            // One at a time: a stage is ended before the next begins
            assertEquals(1, mOpenStages.incrementAndGet());
        }

        @Override
        public void end(String ending) {
            assertEquals(0, mOpenStages.decrementAndGet());
            mStages.add(ending);
        }
    };
    private final AtomicInteger mCalls = new AtomicInteger();
    private final List<Long> mLimits = Collections.synchronizedList(new ArrayList<>());
    private final List<SabrLiveHead.Progress> mProgress = Collections.synchronizedList(new ArrayList<>());
    /**
     * Ends the requests left hanging, once the test has what it wants
     */
    private final CountDownLatch mRelease = new CountDownLatch(1);
    private final CountDownLatch mSecondMade = new CountDownLatch(1);

    @After
    public void tearDown() {
        mRelease.countDown();
    }

    @Test
    public void aFirstTryThatAnswersIsntMadeAgain() {
        ProbeRace.Outcome<String> outcome = run(n -> "head", LATE_MS, LATE_MS);

        assertTrue(outcome.isAnswered);
        assertEquals("head", outcome.value);
        assertFalse(outcome.isSecondTryMade);
        assertFalse(outcome.isTimedOut);
        assertEquals(1, mCalls.get());
        // The first try has the probe's whole time: it isn't cut when the second is made
        assertEquals(Collections.singletonList(LATE_MS + LATE_MS), mLimits);
        assertEquals(Collections.singletonList(null), mStages);
    }

    @Test
    public void anAnswerThatDoesntTellIsntAskedAgain() {
        ProbeRace.Outcome<String> outcome = run(n -> null, LATE_MS, LATE_MS);

        assertTrue(outcome.isAnswered);
        assertNull(outcome.value);
        assertEquals(1, mCalls.get());
        assertEquals(Collections.singletonList("no head"), mStages);
    }

    /**
     * As before: an HTTP 403, or a connection refused, isn't a server to ask again
     */
    @Test
    public void aFirstTryThatFailsIsntMadeAgain() {
        ProbeRace.Outcome<String> outcome = run(n -> {
            throw new IOException("HTTP 403");
        }, LATE_MS, LATE_MS);

        assertFalse(outcome.isAnswered);
        assertFalse(outcome.isTimedOut);
        assertFalse(outcome.isSecondTryMade);
        assertEquals("HTTP 403", outcome.error.getMessage());
        assertEquals(HOST, outcome.host);
        assertEquals(1, mCalls.get());
        // With its host, at the end (see .claude/rules/network-error-hostnames.md of the app)
        assertEquals(Collections.singletonList("HTTP 403 (" + HOST + ")"), mStages);
    }

    @Test
    public void aSecondTryIsMadeAlongsideAFirstThatHasntAnswered() {
        ProbeRace.Outcome<String> outcome = run(n -> n == 1 ? hang(SabrLiveHead.Progress.PHASE_LOOKUP) : "head", FIRST_MS, LATE_MS);

        assertTrue(outcome.isAnswered);
        assertEquals("head", outcome.value);
        assertTrue(outcome.isSecondTryMade);
        assertEquals(2, mCalls.get());
        assertEquals(2, mStages.size());
        // What the first try waited in, and with which server
        assertTrue(mStages.get(0), mStages.get(0).matches("timed out " + FIRST_MS + " ms, in lookup \\d+ ms " + HOST_PATTERN));
        assertNull(mStages.get(1));
        // The second has its own time
        assertEquals(Long.valueOf(LATE_MS), mLimits.get(1));
        // The first isn't waited for any more: stopped, as far as it can be
        assertTrue(mProgress.get(0).isCancelled());
    }

    /**
     * It had 2.5 s, then was cut for the second: 3GA34NQZ's first try would have answered at 6.0 s
     */
    @Test
    public void theFirstTryGoesOnBesideTheSecondAndItsAnswerIsTaken() {
        ProbeRace.Outcome<String> outcome = run(n -> {
            if (n == 1) {
                awaitSecond();
                return "first";
            }

            return hang(SabrLiveHead.Progress.PHASE_TLS);
        }, FIRST_MS, LATE_MS);

        assertTrue(outcome.isAnswered);
        assertEquals("first", outcome.value);
        assertTrue(outcome.isSecondTryMade);
        assertEquals(ProbeRace.FIRST_ANSWERED, mStages.get(1));
        assertTrue(mProgress.get(1).isCancelled());
    }

    /**
     * CVA62TES: the try's own timeout didn't end it. The probe returns at its limit whatever its requests are stuck in, and says in
     * what.
     */
    @Test
    public void theProbeEndsAtItsLimitWhateverItsTriesAreStuckIn() {
        long startMs = System.currentTimeMillis();

        ProbeRace.Outcome<String> outcome = run(n ->
                hang(n == 1 ? SabrLiveHead.Progress.PHASE_LOOKUP : SabrLiveHead.Progress.PHASE_TLS));

        long tookMs = System.currentTimeMillis() - startMs;
        assertTrue("took " + tookMs, tookMs >= FIRST_MS + TRY_MS - 20 && tookMs < LATE_MS);
        assertFalse(outcome.isAnswered);
        assertTrue(outcome.isTimedOut);
        assertFalse(outcome.isCancelled);
        assertEquals(HOST, outcome.host);
        assertEquals(2, mStages.size());
        assertTrue(mStages.get(1), mStages.get(1).matches("timed out " + TRY_MS + " ms, in TLS \\d+ ms " + HOST_PATTERN
                + "; first try timed out " + (FIRST_MS + TRY_MS) + " ms, in lookup \\d+ ms " + HOST_PATTERN));
        assertTrue(mProgress.get(0).isCancelled());
        assertTrue(mProgress.get(1).isCancelled());
    }

    /**
     * A request stopped at the limit ends with a failure of its own (OkHttp's "Canceled" of a connect or a TLS handshake that hung): the
     * probe still timed out. Read after they were stopped, both failures made it a probe that couldn't connect, and the server that
     * didn't answer was neither noted nor told.
     */
    @Test
    public void triesStoppedAtTheLimitAreATimeoutNotAFailure() {
        ProbeRace.Outcome<String> outcome = run(n -> hangTillStopped(n == 1 ? SabrLiveHead.Progress.PHASE_CONNECT
                : SabrLiveHead.Progress.PHASE_TLS));

        assertTrue(outcome.isTimedOut);
        assertNull(outcome.error);
        assertEquals(HOST, outcome.host);
        assertTrue(mStages.get(1), mStages.get(1).matches("timed out " + TRY_MS + " ms, in TLS \\d+ ms " + HOST_PATTERN
                + "; first try timed out " + (FIRST_MS + TRY_MS) + " ms, in connect \\d+ ms " + HOST_PATTERN));
    }

    /**
     * The server's own answer (a 403) is the other try's too: not waited for
     */
    @Test
    public void aServersRefusalOfTheSecondTryEndsTheProbe() {
        long startMs = System.currentTimeMillis();

        ProbeRace.Outcome<String> outcome = run(n -> {
            if (n == 1) {
                return hang(SabrLiveHead.Progress.PHASE_RESPONSE);
            }

            throw new IOException("HTTP 403");
        }, FIRST_MS, LATE_MS);

        assertTrue(System.currentTimeMillis() - startMs < LATE_MS);
        assertFalse(outcome.isAnswered);
        assertFalse(outcome.isTimedOut);
        assertEquals("HTTP 403", outcome.error.getMessage());
        assertEquals("HTTP 403 (" + HOST + ")", mStages.get(1));
        assertTrue(mProgress.get(0).isCancelled());
    }

    /**
     * A second try that couldn't connect says nothing of the first, which still has its time
     */
    @Test
    public void aSecondTryThatCouldntConnectLeavesTheFirstItsTime() {
        ProbeRace.Outcome<String> outcome = run(n -> {
            if (n == 1) {
                awaitSecond();
                return "first";
            }

            throw new IOException("refused");
        }, FIRST_MS, LATE_MS);

        assertTrue(outcome.isAnswered);
        assertEquals("first", outcome.value);
        assertEquals(ProbeRace.FIRST_ANSWERED, mStages.get(1));
    }

    /**
     * Both failed on their connections: no server was waited out, so it isn't a timeout
     */
    @Test
    public void twoTriesThatCouldntConnectArentATimeout() {
        ProbeRace.Outcome<String> outcome = run(n -> {
            if (n == 1) {
                awaitSecond();
            }

            throw new IOException("refused");
        }, FIRST_MS, LATE_MS);

        assertFalse(outcome.isAnswered);
        assertFalse(outcome.isTimedOut);
        assertTrue(outcome.isSecondTryMade);
        assertEquals("refused", outcome.error.getMessage());
        assertEquals("refused (" + HOST + "); " + ProbeRace.FIRST_TRY + "refused (" + HOST + ")", mStages.get(1));
    }

    /**
     * A try its own timeout ended (e.g. its connect's) is asked again at once, as before, and the probe timed out when the second
     * does too
     */
    @Test
    public void aTryThatTimedOutOnItsOwnIsATimeout() {
        long startMs = System.currentTimeMillis();

        ProbeRace.Outcome<String> outcome = run(n -> {
            if (n == 1) {
                throw new SocketTimeoutException("connect timed out");
            }

            throw new InterruptedIOException("timeout");
        }, LATE_MS, LATE_MS);

        // Not waited out: both ended
        assertTrue(System.currentTimeMillis() - startMs < LATE_MS);
        assertTrue(outcome.isTimedOut);
        assertTrue(outcome.isSecondTryMade);
        assertEquals(2, mCalls.get());
        assertTrue(mStages.get(0), mStages.get(0).startsWith("timed out " + LATE_MS + " ms"));
        assertTrue(mStages.get(1), mStages.get(1).startsWith("timed out " + LATE_MS + " ms"));
    }

    /**
     * The request's timeout wrapped by RetrofitHelper#getResponse is one too
     */
    @Test
    public void aWrappedTimeoutIsATimeout() {
        assertTrue(ProbeRace.isTimeout(new SocketTimeoutException()));
        assertTrue(ProbeRace.isTimeout(new IllegalStateException("java.net.SocketTimeoutException, request to https://rr5.test/",
                new SocketTimeoutException())));
        assertFalse(ProbeRace.isTimeout(new IOException("refused")));
        assertFalse(ProbeRace.isTimeout(new IllegalStateException("x", new IOException("refused"))));
        assertFalse(ProbeRace.isTimeout(null));
    }

    /**
     * The fetch was cancelled (its thread interrupted): its tries are stopped, and the server isn't taken for one that doesn't answer
     */
    @Test
    public void aCancelledFetchStopsItsTries() throws Exception {
        AtomicReference<ProbeRace.Outcome<String>> outcome = new AtomicReference<>();
        AtomicReference<Boolean> isInterrupted = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        Thread fetch = new Thread(() -> {
            outcome.set(run(n -> {
                started.countDown();
                return hang(SabrLiveHead.Progress.PHASE_CONNECT);
            }, LATE_MS, LATE_MS));
            isInterrupted.set(Thread.currentThread().isInterrupted());
        });

        fetch.start();
        assertTrue(started.await(LATE_MS, TimeUnit.MILLISECONDS));
        fetch.interrupt();
        fetch.join(LATE_MS);

        assertFalse(fetch.isAlive());
        assertTrue(outcome.get().isCancelled);
        assertFalse(outcome.get().isTimedOut);
        assertFalse(outcome.get().isAnswered);
        // Left set for the fetch's own checks
        assertSame(Boolean.TRUE, isInterrupted.get());
        assertEquals(Collections.singletonList(ProbeRace.CANCELLED), mStages);
        assertTrue(mProgress.get(0).isCancelled());
    }

    private interface Answer {
        String of(int call) throws Exception;
    }

    private ProbeRace.Outcome<String> run(Answer answer) {
        return run(answer, FIRST_MS, TRY_MS);
    }

    /**
     * Each request tells its server, then answers as told for its number (1 for the first try, 2 for the second)
     */
    private ProbeRace.Outcome<String> run(Answer answer, long firstTryMs, long tryMs) {
        ProbeRace.Outcome<String> outcome = ProbeRace.run((limitMs, progress) -> {
            int call = mCalls.incrementAndGet();
            mLimits.add(limitMs);
            mProgress.add(progress);
            progress.at(null, HOST);
            sProgress.set(progress);

            if (call == 2) {
                mSecondMade.countDown();
            }

            return answer.of(call);
        }, firstTryMs, tryMs, mRecorder, TEXTS);

        assertEquals(0, mOpenStages.get());

        return outcome;
    }

    /**
     * Of the request running on this thread (see hang)
     */
    private static final ThreadLocal<SabrLiveHead.Progress> sProgress = new ThreadLocal<>();

    /**
     * A request stuck in the phase till the test ends, whatever its probe does: as a name lookup that hangs
     */
    private String hang(String phase) throws InterruptedException {
        sProgress.get().at(phase, HOST);
        mRelease.await(LATE_MS * 2, TimeUnit.MILLISECONDS);

        return "late";
    }

    /**
     * A request stuck in the phase till its probe stops it, then failing as OkHttp's call does when it's cancelled
     */
    private static String hangTillStopped(String phase) throws Exception {
        SabrLiveHead.Progress progress = sProgress.get();
        CountDownLatch stopped = new CountDownLatch(1);
        progress.at(phase, HOST);
        progress.setCancel(stopped::countDown);
        stopped.await(LATE_MS * 2, TimeUnit.MILLISECONDS);

        throw new IOException("Canceled");
    }

    /**
     * The first try's answer comes while the second one goes on
     */
    private void awaitSecond() throws InterruptedException {
        assertTrue(mSecondMade.await(LATE_MS, TimeUnit.MILLISECONDS));
    }
}
