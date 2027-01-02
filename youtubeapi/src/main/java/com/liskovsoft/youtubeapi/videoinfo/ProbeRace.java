package com.liskovsoft.youtubeapi.videoinfo;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.okhttp.RequestScope;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A probe of a live stream's head (its SABR head, or its format URL's headers), or another request a start waits for (BotGuard's script,
 * see InterpreterScript), each of its requests made on a thread of its own:
 * <ul>
 * <li>The fetch stops waiting at the probe's limit, whatever a request is stuck in. A request's own timeout is its call's cancel, which
 * can't end a name lookup that hangs: a 2.5 s try of the SABR head ran 21.1 s (CVA62TES), and a headers request with the client's
 * timeouts 20.5 s (VCKH1W13 #2).</li>
 * <li>The second try is made alongside the first, not in its place: the first goes on, and the first answer of the two is taken. A
 * try cut at 2.5 s and made again had 2.5 s, then 5 s, each on one connection; on a network where some connections hang and others
 * answer in 0.1 s both were lost (VCKH1W13 #1, Z16EV9TS #1). Now the first has all 7.5 s and the second its 5 s.</li>
 * <li>The second may go to another server than the first (see LiveHeadProbe): then the first's own failure (an HTTP 503, a connection
 * refused) is what the second is made for, at once, and an answer of either that only says its server fails doesn't end the probe.</li>
 * <li>A try whose connection broke (see {@link Texts#isBroken}) is made again at once, to the servers in turn, MAX_AGAIN times at most,
 * within the probe's limit: the next connection may hold. HGQ3663D: about half of a network's new connections were reset 0.7 s in. Both
 * tries of a live stream's head were, in four starts of five, 1.4 s in all, and the stream played over HLS from one server, which then
 * failed it, where SABR has two.</li>
 * </ul>
 * The fetch's cancel (see RequestScope) ends the wait at once: the tries' threads aren't the fetch's, and its calls' cancel doesn't reach
 * them. HEMZ3F61 18:38:14: a cancelled fetch held the lock through its probe, 1 s more for the click behind it.<br/>
 * Each of the two waits is a stage of the fetch (see {@link Stages}), as each try was: the first try alone, then both.
 */
public final class ProbeRace {
    /**
     * Of a second stage the first try answered in, e.g. "the first try answered"
     */
    static final String FIRST_ANSWERED = "the first try answered";
    /**
     * Before what the first try was at, in the detail of a second stage that got no answer
     */
    static final String FIRST_TRY = "first try ";
    /**
     * Of a stage the fetch was cancelled in (its thread interrupted)
     */
    static final String CANCELLED = "cancelled";
    /**
     * The tries made for a connection that broke, after the first two
     */
    private static final int MAX_AGAIN = 6;
    /**
     * With less than this left of the probe's time, none is made: a connection, its TLS and an answer take longer
     */
    private static final long AGAIN_LEFT_MS = 300;
    private static final ExecutorService sExecutor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "HeadProbe");
        thread.setDaemon(true);
        return thread;
    });

    public interface Request<T> {
        /**
         * On a thread of its own
         *
         * @param limitMs the most the probe waits for it: its own timeout, where it has one
         * @param progress told what it's at and how to stop it (see SabrLiveHead.Progress)
         * @return what the server answered, null for an answer that doesn't tell
         * @throws Exception an InterruptedIOException (or one caused by it) for a timeout, anything else for a failure
         */
        @Nullable
        T run(long limitMs, SabrLiveHead.Progress progress) throws Exception;
    }

    /**
     * The fetch's stages of the probe (see FetchStages), on the fetch's thread: one begun is ended before the next
     */
    public interface Stages {
        void begin();

        /**
         * @param ending how the stage ended when it didn't with the answer, e.g. "timed out 2500 ms, in lookup 2480 ms
         *               (rr5---sn-4g5e6nzl.googlevideo.com)", "HTTP 403 (rr5---sn-4g5e6nzl.googlevideo.com)", "no head"
         */
        void end(@Nullable String ending);
    }

    public interface Texts {
        /**
         * How a try that failed is told, e.g. "HTTP 403"
         */
        String ofError(Throwable error);

        /**
         * The failure is the server's answer (e.g. an HTTP code): the other try would get the same, and isn't waited for
         */
        boolean isAnswer(Throwable error);

        /**
         * The failure is the server's own (e.g. an HTTP 503): another server may answer
         */
        default boolean isServerFailure(Throwable error) {
            return false;
        }

        /**
         * The connection broke (e.g. it was reset): another one, to the same server too, may hold
         */
        default boolean isBroken(Throwable error) {
            return false;
        }

        /**
         * How an answer that doesn't tell is told, e.g. "no head"
         */
        @Nullable
        String ofNoValue();
    }

    public static final class Outcome<T> {
        @Nullable
        public final T value;
        /**
         * A try answered: with the value, or with one that doesn't tell (null)
         */
        public final boolean isAnswered;
        /**
         * No try answered, and one at least didn't in its time: the server, or the way to it, doesn't answer
         */
        public final boolean isTimedOut;
        /**
         * The fetch's thread was interrupted while it waited: the server wasn't waited out
         */
        final boolean isCancelled;
        /**
         * The first try went unanswered for its time alone
         */
        final boolean isSecondTryMade;
        /**
         * Of a probe that failed otherwise: what its try ended with
         */
        @Nullable
        public final Throwable error;
        /**
         * The server the tries were made to, when they told it
         */
        @Nullable
        final String host;
        /**
         * The servers a try's connection broke to: they answer at times, so one that didn't in its time isn't one that never does
         */
        final Set<String> brokenHosts;

        private Outcome(@Nullable T value, boolean isAnswered, boolean isTimedOut, boolean isCancelled, boolean isSecondTryMade,
                        @Nullable Throwable error, @Nullable String host) {
            this(value, isAnswered, isTimedOut, isCancelled, isSecondTryMade, error, host, Collections.emptySet());
        }

        private Outcome(@Nullable T value, boolean isAnswered, boolean isTimedOut, boolean isCancelled, boolean isSecondTryMade,
                        @Nullable Throwable error, @Nullable String host, Set<String> brokenHosts) {
            this.brokenHosts = brokenHosts;
            this.value = value;
            this.isAnswered = isAnswered;
            this.isTimedOut = isTimedOut;
            this.isCancelled = isCancelled;
            this.isSecondTryMade = isSecondTryMade;
            this.error = error;
            this.host = host;
        }
    }

    private ProbeRace() {
    }

    /**
     * On the fetch's thread: returns when a try answers, when one fails with the server's answer, or at the limit
     *
     * @param firstTryMs the first try has this long alone: without its answer by then, the second is made alongside it
     * @param tryMs the second try's time, and the first's from then: the probe ends firstTryMs + tryMs after it began at the latest
     */
    static <T> Outcome<T> run(Request<T> request, long firstTryMs, long tryMs, Stages stages, Texts texts) {
        return run(request, request, firstTryMs, tryMs, stages, texts);
    }

    /**
     * As #run(Request, long, long, Stages, Texts), the second try made to another server
     *
     * @param other the second try's, the first's own for the same server
     */
    public static <T> Outcome<T> run(Request<T> request, Request<T> other, long firstTryMs, long tryMs, Stages stages, Texts texts) {
        BlockingQueue<Try<T>> ended = new LinkedBlockingQueue<>();
        OpenStage stage = new OpenStage(stages);
        boolean isOtherServer = other != request;
        RequestScope scope = RequestScope.current();
        // Told to the queue as a try that ended: never one of the two
        Try<T> cancel = new Try<>();
        Runnable onCancel = () -> ended.add(cancel);
        Try<T> first = Try.start(request, firstTryMs + tryMs, ended);
        // The one made last: the second, or one made for a connection that broke
        Try<T> second = null;
        // The tries that haven't ended
        List<Try<T>> pending = new ArrayList<>();
        Set<String> brokenHosts = new HashSet<>();
        stage.begin();

        if (scope != null) {
            scope.addOnCancel(onCancel);
        }

        try {
            Try<T> done = ended.poll(firstTryMs, TimeUnit.MILLISECONDS);

            if (done == cancel) {
                return cancelled(first, pending, stage);
            }

            boolean isBroken = done != null && isBroken(done, texts, brokenHosts);

            // Answered, or failed otherwise than by its time: not asked again, unless another server may answer, or its connection broke
            if (done != null && !done.isTimedOut() && !isBroken && !(isOtherServer && done.error != null
                    && (texts.isServerFailure(done.error) || !texts.isAnswer(done.error)))) {
                stage.end(describeEnded(done, texts));

                return done.error == null ? new Outcome<>(done.value, true, false, false, false, null, done.progress.getHost())
                        : new Outcome<>(null, false, false, false, false, done.error, done.progress.getHost());
            }

            stage.end(done != null && !done.isTimedOut() ? describeEnded(done, texts) : describeUnanswered(first, firstTryMs));
            stage.begin();
            second = Try.start(other, tryMs, ended);
            long secondMs = tryMs;
            long deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(tryMs);
            pending.add(second);

            if (done == null) {
                pending.add(first);
            }

            // Of the tries made for a connection that broke: the server of the next one, and whether all before the last one failed
            Request<T> turn = request;
            int madeAgain = 0;
            boolean isAllFailed = true;

            while (!pending.isEmpty()) {
                long leftNs = deadlineNs - System.nanoTime();
                Try<T> next = leftNs > 0 ? ended.poll(leftNs, TimeUnit.NANOSECONDS) : null;

                if (next == null) {
                    break;
                }

                if (next == cancel) {
                    return cancelled(first, pending, stage);
                }

                pending.remove(next);

                if (next.error == null) {
                    abandon(pending);
                    String noValue = next.value == null ? texts.ofNoValue() : null;
                    stage.end(next != first ? noValue : noValue == null ? FIRST_ANSWERED : FIRST_ANSWERED + ", " + noValue);

                    return new Outcome<>(next.value, true, false, false, true, null, next.progress.getHost());
                }

                if (!next.isTimedOut() && texts.isAnswer(next.error) && !(isOtherServer && texts.isServerFailure(next.error))) {
                    abandon(pending);
                    stage.end(next != first ? describeEnded(next, texts) : FIRST_TRY + describeEnded(next, texts));

                    return new Outcome<>(null, false, false, false, true, next.error, next.progress.getHost());
                }

                long againMs = TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime());

                // Each wait is a stage of its own: this one ends with what broke. The last one's failure is read at the end.
                if (isBroken(next, texts, brokenHosts) && madeAgain < MAX_AGAIN && againMs >= AGAIN_LEFT_MS) {
                    madeAgain++;
                    stage.end(next != first ? describeEnded(next, texts) : FIRST_TRY + describeEnded(next, texts));
                    stage.begin();
                    second = Try.start(turn, againMs, ended);
                    secondMs = againMs;
                    pending.add(second);
                    turn = turn == request ? other : request;
                } else if (next != first && next != second) {
                    isAllFailed = isAllFailed && next.isFailed();
                }
            }

            // Read before they're stopped, once each: a request stopped ends with a failure of its own (e.g. OkHttp's "Canceled" of a
            // TLS handshake that hung), which isn't the server's
            boolean isFirstFailed = first.isFailed();
            boolean isSecondFailed = second.isFailed();

            // One neither the first nor the last is left at its limit, too
            for (Try<T> left : pending) {
                isAllFailed = isAllFailed && (left == first || left == second);
            }

            abandon(pending);
            stage.end(describeNoAnswer(second, isSecondFailed, secondMs, texts) + "; "
                    + FIRST_TRY + describeNoAnswer(first, isFirstFailed, firstTryMs + tryMs, texts));
            String host = second.progress.getHost() != null ? second.progress.getHost() : first.progress.getHost();

            // Both failed on their connections (e.g. refused): no server waited out
            if (isFirstFailed && isSecondFailed && isAllFailed) {
                return new Outcome<>(null, false, false, false, true, second.error, host);
            }

            return new Outcome<>(null, false, true, false, true, null, host, brokenHosts);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();

            return cancelled(first, pending, stage);
        } finally {
            if (scope != null) {
                scope.removeOnCancel(onCancel);
            }

            stage.end(null);
        }
    }

    /**
     * The try failed on a connection that broke: its server is noted
     */
    private static <T> boolean isBroken(Try<T> ended, Texts texts, Set<String> brokenHosts) {
        if (ended.error == null || ended.isTimedOut() || texts.isAnswer(ended.error) || !texts.isBroken(ended.error)) {
            return false;
        }

        if (ended.progress.getHost() != null) {
            brokenHosts.add(ended.progress.getHost());
        }

        return true;
    }

    private static <T> void abandon(List<Try<T>> tries) {
        for (Try<T> left : tries) {
            left.abandon();
        }
    }

    /**
     * The fetch was cancelled: the tries made are stopped, no server was waited out
     *
     * @param pending the tries that haven't ended, none before the second was made
     */
    private static <T> Outcome<T> cancelled(Try<T> first, List<Try<T>> pending, OpenStage stage) {
        boolean isSecondTryMade = !pending.isEmpty();
        first.abandon();
        abandon(pending);
        stage.end(CANCELLED);

        return new Outcome<>(null, false, false, true, isSecondTryMade, null, first.progress.getHost());
    }

    /**
     * Of a try that ended: null for its answer, how an answer that doesn't tell or a failure is told otherwise, the failure's with
     * its host
     */
    @Nullable
    private static <T> String describeEnded(Try<T> done, Texts texts) {
        if (done.error != null) {
            return withHost(texts.ofError(done.error), done.progress.getHost());
        }

        return done.value == null ? texts.ofNoValue() : null;
    }

    /**
     * Of the first try, unanswered in its time alone: e.g. "timed out 2500 ms, in lookup 2480 ms (rr5---sn-4g5e6nzl.googlevideo.com)"
     */
    private static <T> String describeUnanswered(Try<T> unanswered, long limitMs) {
        return "timed out " + limitMs + " ms" + unanswered.progress.describe();
    }

    /**
     * Of a try of a probe that got no answer: its failure, or that it timed out and where it was
     */
    private static <T> String describeNoAnswer(Try<T> unanswered, boolean isFailed, long limitMs, Texts texts) {
        Throwable error = unanswered.error;

        return isFailed && error != null ? withHost(texts.ofError(error), unanswered.progress.getHost())
                : describeUnanswered(unanswered, limitMs);
    }

    /**
     * As RetrofitHelper#withHost: e.g. "HTTP 403 (rr5---sn-4g5e6nzl.googlevideo.com)"
     */
    private static String withHost(String reason, @Nullable String host) {
        return host != null ? reason + " (" + host + ")" : reason;
    }

    /**
     * A timeout, or what one was wrapped in (see RetrofitHelper#getResponse)
     */
    static boolean isTimeout(@Nullable Throwable error) {
        return error instanceof InterruptedIOException || (error != null && error.getCause() instanceof InterruptedIOException);
    }

    /**
     * The stage begun and not ended yet: ended once, whichever way the probe ends
     */
    private static final class OpenStage {
        private final Stages mStages;
        private boolean mIsOpen;

        OpenStage(Stages stages) {
            mStages = stages;
        }

        void begin() {
            mStages.begin();
            mIsOpen = true;
        }

        void end(@Nullable String ending) {
            if (mIsOpen) {
                mIsOpen = false;
                mStages.end(ending);
            }
        }
    }

    /**
     * A request on a thread of its own, told to the queue when it ends
     */
    private static final class Try<T> {
        final SabrLiveHead.Progress progress = new SabrLiveHead.Progress();
        @Nullable
        volatile T value;
        @Nullable
        volatile Throwable error;
        private volatile boolean mIsEnded;

        static <T> Try<T> start(Request<T> request, long limitMs, BlockingQueue<Try<T>> ended) {
            Try<T> result = new Try<>();
            sExecutor.execute(() -> result.run(request, limitMs, ended));

            return result;
        }

        private void run(Request<T> request, long limitMs, BlockingQueue<Try<T>> ended) {
            try {
                value = request.run(limitMs, progress);
            } catch (Throwable e) { // an Error too: the probe is told, not left to wait out its limit
                error = e;
            }

            mIsEnded = true;
            ended.add(this);
        }

        boolean isTimedOut() {
            return isTimeout(error);
        }

        /**
         * Ended with a failure that isn't a timeout
         */
        boolean isFailed() {
            return mIsEnded && error != null && !isTimedOut();
        }

        /**
         * The probe doesn't wait for it any more: stopped, as far as its request can be
         */
        void abandon() {
            if (!mIsEnded) {
                progress.cancel();
            }
        }
    }
}
