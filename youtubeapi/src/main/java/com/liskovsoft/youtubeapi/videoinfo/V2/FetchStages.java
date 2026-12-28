package com.liskovsoft.youtubeapi.videoinfo.V2;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Where the time of a fetch of the formats of a video goes: the lock it waited for, each client tried, their poTokens and requests,
 * the decipher… as nested spans, for the app to show how long the video took to start. Kept for the last {@link #MAX_VIDEOS} videos.
 * Only a fetch opened on its thread (see {@link #open}) records them, and the work it starts on other threads (see {@link #fork}): the
 * same code run elsewhere doesn't. The warm-up's are recorded apart (see {@link #runWarmUp}), and shown in a fetch where it waited for
 * the warm-up.
 */
public final class FetchStages {
    static final int MAX_VIDEOS = 20;
    /**
     * Of a video, over all its fetches (e.g. the history sync's run after the app's). A request is up to six stages since its body and
     * parse are timed (see JsonPathTypeAdapter): a fetch that asks all 11 clients (N888ND4C's geo block) went past 64, and the stages
     * dropped were the last to end, the fetch's own among them. Full, the ones of the fetches before go first (see #add).
     */
    static final int MAX_STAGES = 128;
    /**
     * Of a warm-up's step, the stages told (see {@link #describeWarmUp})
     */
    static final int MAX_DESCRIBED_STAGES = 8;
    /**
     * The detail of the stages run ahead of the fetch, on another thread (see {@link #fork})
     */
    static final String AHEAD = "ahead";
    /**
     * The detail of a stage that waits for the warm-up (see FormatInfoWrapper#warmUpDetail), and of the warm-up's stages shown under it
     */
    public static final String WARM_UP = "warm-up";
    /**
     * Of the warm-up's stages: no video's id
     */
    private static final String WARM_UP_KEY = "<warm-up>";
    /**
     * Of a prefetch's stages, before its video's id (see {@link #runPrefetch})
     */
    private static final String PREFETCH_KEY = "<prefetch> ";
    /**
     * The detail of a prefetch's stages shown under the wait for it
     */
    static final String PREFETCH = "prefetch";
    private static final Map<String, List<Stage>> sStages = new LinkedHashMap<String, List<Stage>>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<Stage>> eldest) {
            return size() > MAX_VIDEOS;
        }
    };
    /**
     * Of each video: the warm-up's stages shown in it already (see #addWarmUpStages), by their name, depth and start
     */
    private static final Map<String, Set<String>> sWarmUpShown = new LinkedHashMap<String, Set<String>>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Set<String>> eldest) {
            return size() > MAX_VIDEOS;
        }
    };
    private static final ThreadLocal<Trace> sTrace = new ThreadLocal<>();
    /**
     * Begun, not ended yet, on every thread: what a fetch that hangs is stuck in (see {@link #peek})
     */
    private static final List<Span> sOpenSpans = new ArrayList<>();
    private static final Span NO_SPAN = new Span(null, null, 0, 0);
    static Clock sClock = SystemClock::elapsedRealtime;

    /**
     * A stage of a fetch: its times are {@link SystemClock#elapsedRealtime()}
     */
    public static final class Stage {
        public final String name;
        /**
         * E.g. the result of a client's attempt or what held the lock
         */
        @Nullable
        public final String detail;
        /**
         * 0 for the fetch itself, 1 for its stages, 2 for theirs…
         */
        public final int depth;
        public final long startMs;
        /**
         * {@link #OPEN} for one still going
         */
        public final long endMs;
        public static final long OPEN = -1;

        public Stage(String name, @Nullable String detail, int depth, long startMs, long endMs) {
            this.name = name;
            this.detail = detail;
            this.depth = depth;
            this.startMs = startMs;
            this.endMs = endMs;
        }

        public boolean isOpen() {
            return endMs == OPEN;
        }
    }

    /**
     * A stage that runs, ended by {@link #end}
     */
    public static final class Span {
        @Nullable
        private final Trace mTrace;
        private final String mName;
        private final int mDepth;
        private final long mStartMs;
        private boolean mIsEnded;
        /**
         * What it's at while it runs, for a fetch that hangs in it (see {@link #describe}), null for nothing to tell
         */
        @Nullable
        private volatile String mOpenDetail;
        /**
         * The video whose prefetch it waits for (see {@link #waitsForPrefetch}), null for none
         */
        @Nullable
        private volatile String mPrefetchVideoId;

        private Span(@Nullable Trace trace, String name, int depth, long startMs) {
            mTrace = trace;
            mName = name;
            mDepth = depth;
            mStartMs = startMs;
        }

        /**
         * Told before it's ended, e.g. what holds the lock it waits for: a fetch that hangs in it says so (see {@link #peek}). Its end
         * gives its detail as before. A detail that waits for the warm-up (see {@link #WARM_UP}) shows the warm-up's stages so far under it.
         */
        public void describe(@Nullable String detail) {
            mOpenDetail = detail;
        }

        /**
         * It waits for the video's prefetch (see {@link #runPrefetch}): a fetch that hangs in it shows what the prefetch is at, under it
         * (see {@link #peek}). B9H4GFHJ 01:25:08: an autoplay given up after 60 s in a lock wait on its own video's prefetch, 80 s in,
         * and nothing told what the prefetch ran.
         */
        public void waitsForPrefetch(@Nullable String videoId) {
            mPrefetchVideoId = videoId;
        }

        /**
         * Once: a stage ended again is ignored. Of one that waited for the warm-up (its detail says so, see {@link #WARM_UP}), what the
         * warm-up did meanwhile is added under it.
         */
        public void end(@Nullable String detail) {
            if (mTrace == null || mIsEnded) {
                return;
            }

            mIsEnded = true;
            mTrace.depth = mDepth;
            long endMs = sClock.now();
            boolean isWarmUpWait = isWarmUpWait(detail);
            boolean isOfWarmUp = WARM_UP_KEY.equals(mTrace.videoId);
            // The warm-up's own stage of the step it runs doesn't wait for it
            String ownDetail = isWarmUpWait && isOfWarmUp ? withoutWarmUp(detail) : detail;
            add(mTrace, new Stage(mName, mTrace.withMark(ownDetail), mDepth, mStartMs, endMs), this);

            if (isWarmUpWait && !isOfWarmUp) {
                addWarmUpStages(mTrace, mDepth + 1, mStartMs, endMs);
            }
        }

        /**
         * Ended as {@link #end}, for a wait for the video's own prefetch (see {@link #runPrefetch}): what the prefetch did meanwhile is
         * added under it, as a warm-up's is. HQ5FT4V7's three clicks waited 1.0-2.0 s on their card's prefetch, ZDE2XT95's, BPK85E69's
         * and M9VD87Y0's 0.35-1.1 s, and nothing said whether it was the request, the poToken or the player.
         */
        public void endAfterPrefetch(@Nullable String detail) {
            if (mTrace == null || mIsEnded) {
                return;
            }

            end(detail);
            addPrefetchStages(mTrace, mDepth + 1, mStartMs, sClock.now());
        }
    }

    /**
     * Of the fetch open on a thread, for the work it starts on another one: e.g. ahead of the stage that waits for it
     */
    public static final class Fork {
        @Nullable
        private final String mVideoId;
        private final int mDepth;
        /**
         * When the fetch began (see Trace#startMs)
         */
        private final long mStartMs;

        private Fork(@Nullable String videoId, int depth, long startMs) {
            mVideoId = videoId;
            mDepth = depth;
            mStartMs = startMs;
        }

        /**
         * Runs on this thread, its stages timed as the fetch's at the depth it was forked at, their detail marked "ahead". Just runs with
         * no fetch to record for.
         */
        public <T> T run(Timed<T> timed) {
            if (mVideoId == null) {
                return timed.run();
            }

            Trace previous = sTrace.get();
            Trace trace = new Trace(mVideoId, AHEAD, mStartMs);
            trace.depth = mDepth;
            sTrace.set(trace);

            try {
                return timed.run();
            } finally {
                removeOpenSpans(trace);

                if (previous != null) {
                    sTrace.set(previous);
                } else {
                    sTrace.remove();
                }
            }
        }
    }

    public interface Timed<T> {
        T run();
    }

    interface Clock {
        long now();
    }

    private static final class Trace {
        final String videoId;
        /**
         * Added to the detail of its stages, e.g. {@link #AHEAD}
         */
        @Nullable
        final String mark;
        /**
         * When its fetch began: a stage of the video that ended before is an earlier fetch's
         */
        final long startMs;
        int depth;

        Trace(String videoId, @Nullable String mark, long startMs) {
            this.videoId = videoId;
            this.mark = mark;
            this.startMs = startMs;
        }

        @Nullable
        String withMark(@Nullable String detail) {
            return mark == null ? detail : detail == null ? mark : detail + ", " + mark;
        }
    }

    private FetchStages() {
    }

    /**
     * The fetch of the formats of the video starts on this thread: the stages timed on it are the video's, till {@link #close}
     */
    public static Span open(String videoId) {
        if (videoId == null) {
            return NO_SPAN;
        }

        Trace trace = new Trace(videoId, null, sClock.now());
        sTrace.set(trace);

        return begin("fetch");
    }

    /**
     * For the work the fetch open on this thread starts on another one (see {@link Fork#run}): its stages are the fetch's, nested where
     * it's forked
     */
    public static Fork fork() {
        Trace trace = sTrace.get();

        return trace != null ? new Fork(trace.videoId, trace.depth, trace.startMs) : new Fork(null, 0, 0);
    }

    /**
     * Runs the warm-up on this thread, its stages recorded apart: a fetch's stage that waits for it shows the ones it waited through
     * (see Span#end). Of its last run only. Just runs with a fetch open on this thread.
     */
    public static void runWarmUp(Runnable warmUp) {
        if (sTrace.get() != null) {
            warmUp.run();
            return;
        }

        synchronized (FetchStages.class) {
            sStages.remove(WARM_UP_KEY);
        }

        Trace trace = new Trace(WARM_UP_KEY, null, sClock.now());
        sTrace.set(trace);

        try {
            warmUp.run();
        } finally {
            removeOpenSpans(trace);
            sTrace.remove();
        }
    }

    /**
     * Runs a prefetch of the video's formats on this thread (the next video's, or a focused card's), its stages recorded apart: a fetch of
     * the video that waits for it shows the ones it waited through (see Span#endAfterPrefetch). Of its last run only. Just runs with a
     * fetch open on this thread.
     */
    public static <T> T runPrefetch(@Nullable String videoId, Timed<T> prefetch) {
        if (videoId == null || sTrace.get() != null) {
            return prefetch.run();
        }

        String key = PREFETCH_KEY + videoId;

        synchronized (FetchStages.class) {
            sStages.remove(key);
        }

        Trace trace = new Trace(key, null, sClock.now());
        sTrace.set(trace);

        try {
            return time("prefetch", null, prefetch);
        } finally {
            removeOpenSpans(trace);
            sTrace.remove();
        }
    }

    public static void close() {
        Trace trace = sTrace.get();
        sTrace.remove();

        if (trace != null) {
            removeOpenSpans(trace);
        }
    }

    /**
     * A stage of the fetch open on this thread starts: it's nested in the ones not ended yet. Nothing is recorded with no fetch open.
     */
    public static Span begin(String name) {
        Trace trace = sTrace.get();

        if (trace == null) {
            return NO_SPAN;
        }

        Span span = new Span(trace, name, trace.depth, sClock.now());
        trace.depth++;
        addOpenSpan(span);

        return span;
    }

    /**
     * Ends with the class of the exception for its detail, if one is thrown
     */
    public static <T> T time(String name, @Nullable String detail, Timed<T> timed) {
        Span span = begin(name);
        String endDetail = null;

        try {
            T result = timed.run();
            endDetail = detail;
            return result;
        } catch (RuntimeException e) {
            endDetail = e.getClass().getSimpleName();
            throw e;
        } finally {
            span.end(endDetail);
        }
    }

    /**
     * A moment of the fetch, e.g. its formats were cached
     */
    public static void mark(String name, @Nullable String detail) {
        begin(name).end(detail);
    }

    /**
     * Of a stage that got that much, e.g. 2.6 MB, 640 KB
     */
    public static String formatBytes(long bytes) {
        if (bytes >= 1_000_000) {
            return String.format(Locale.US, "%.1f MB", bytes / 1_000_000f);
        }

        return String.format(Locale.US, "%d KB", Math.round(bytes / 1_000f));
    }

    /**
     * The detail given to a stage that waited for the warm-up, before its trace's mark (see FormatInfoWrapper#warmUpDetail)
     */
    private static boolean isWarmUpWait(@Nullable String detail) {
        return detail != null && (detail.equals(WARM_UP) || detail.endsWith(", " + WARM_UP));
    }

    @Nullable
    private static String withoutWarmUp(String detail) {
        return detail.equals(WARM_UP) ? null : detail.substring(0, detail.length() - WARM_UP.length() - 2);
    }

    /**
     * The warm-up's stages that ran while a stage of the fetch waited for it, cut to the wait, nested under it. Once each for the video:
     * e.g. its decipher run ahead and its attempt waited for the same player.
     */
    private static synchronized void addWarmUpStages(Trace trace, int depth, long startMs, long endMs) {
        Set<String> shown = sWarmUpShown.get(trace.videoId);

        if (shown == null) {
            shown = new HashSet<>();
            sWarmUpShown.put(trace.videoId, shown);
        }

        for (Stage stage : peek(WARM_UP_KEY)) {
            long stageEndMs = stage.isOpen() ? endMs : stage.endMs;

            if (stage.startMs > endMs || stageEndMs < startMs || !shown.add(stage.name + "@" + stage.depth + "@" + stage.startMs)) {
                continue;
            }

            String detail = stage.detail == null ? WARM_UP : stage.detail + ", " + WARM_UP;
            add(trace, new Stage(stage.name, trace.withMark(detail), depth + stage.depth, Math.max(stage.startMs, startMs),
                    Math.min(stageEndMs, endMs)));
        }
    }

    /**
     * The stages of the video's prefetch that ran while a stage of its fetch waited for it, cut to the wait, nested under it, its outer
     * "prefetch" stage left out. Shown once: forgotten then.
     */
    private static synchronized void addPrefetchStages(Trace trace, int depth, long startMs, long endMs) {
        List<Stage> stages = sStages.remove(PREFETCH_KEY + trace.videoId);

        if (stages == null) {
            return;
        }

        for (Stage stage : stages) {
            long stageEndMs = stage.isOpen() ? endMs : stage.endMs;

            if (stage.depth == 0 || stage.startMs > endMs || stageEndMs < startMs) {
                continue;
            }

            String detail = stage.detail == null ? PREFETCH : stage.detail + ", " + PREFETCH;
            add(trace, new Stage(stage.name, trace.withMark(detail), depth + stage.depth - 1, Math.max(stage.startMs, startMs),
                    Math.min(stageEndMs, endMs)));
        }
    }

    /**
     * The warm-up's stages since the span that waits for it began, ended or not, nested under it: the ones still going end
     * {@link Stage#OPEN}
     */
    private static void addOpenWarmUpStages(List<Stage> result, Span wait) {
        for (Stage stage : peek(WARM_UP_KEY)) {
            if (!stage.isOpen() && stage.endMs < wait.mStartMs) {
                continue;
            }

            String detail = stage.detail == null ? WARM_UP : stage.detail + ", " + WARM_UP;
            result.add(new Stage(stage.name, wait.mTrace.withMark(detail), wait.mDepth + 1 + stage.depth,
                    Math.max(stage.startMs, wait.mStartMs), stage.endMs));
        }
    }

    /**
     * The stages of the prefetch the span waits for (see Span#waitsForPrefetch) since it began, ended or not, nested under it, its outer
     * "prefetch" stage left out: the ones still going end {@link Stage#OPEN}
     */
    private static void addOpenPrefetchStages(List<Stage> result, Span wait) {
        String key = PREFETCH_KEY + wait.mPrefetchVideoId;
        List<Stage> stages = new ArrayList<>();
        List<Stage> ended = sStages.get(key);

        if (ended != null) {
            stages.addAll(ended);
        }

        for (Span span : sOpenSpans) {
            if (span.mTrace != null && span.mTrace.videoId.equals(key)) {
                stages.add(new Stage(span.mName, span.mTrace.withMark(span.mOpenDetail), span.mDepth, span.mStartMs, Stage.OPEN));
            }
        }

        for (Stage stage : stages) {
            if (stage.depth == 0 || !stage.isOpen() && stage.endMs < wait.mStartMs) {
                continue;
            }

            String detail = stage.detail == null ? PREFETCH : stage.detail + ", " + PREFETCH;
            result.add(new Stage(stage.name, wait.mTrace.withMark(detail), wait.mDepth + stage.depth, Math.max(stage.startMs, wait.mStartMs),
                    stage.endMs));
        }
    }

    private static synchronized void addOpenSpan(Span span) {
        sOpenSpans.add(span);
    }

    private static synchronized void removeOpenSpans(Trace trace) {
        for (int i = sOpenSpans.size() - 1; i >= 0; i--) {
            if (sOpenSpans.get(i).mTrace == trace) {
                sOpenSpans.remove(i);
            }
        }
    }

    private static synchronized void add(Trace trace, Stage stage, Span span) {
        sOpenSpans.remove(span);
        add(trace, stage);
    }

    /**
     * FIX: the end of a start's fetch missing. Only a start takes a video's stages (see {@link #take}): the fetches of its card's
     * previews and its history left theirs, and with {@link #MAX_STAGES} of them there the new fetch's were dropped. SRY37KYN's live stream
     * that had ended showed two clients asked in 285 ms, then nothing to the end of its formats at 3717 ms: whether the fetch or the main
     * thread took those 3.4 s wasn't told. The oldest of an earlier fetch goes instead, and the fetch's own time is always kept.
     */
    private static synchronized void add(Trace trace, Stage stage) {
        List<Stage> stages = sStages.get(trace.videoId);

        if (stages == null) {
            stages = new ArrayList<>();
            sStages.put(trace.videoId, stages);
        }

        if (stages.size() >= MAX_STAGES && !removeOfEarlierFetch(stages, trace.startMs)) {
            if (stage.depth != 0) {
                return;
            }

            stages.remove(stages.size() - 1);
        }

        stages.add(stage);
    }

    /**
     * @return false for none: they're all of the fetch that began then, or of one beside it
     */
    private static boolean removeOfEarlierFetch(List<Stage> stages, long fetchStartMs) {
        for (int i = 0; i < stages.size(); i++) {
            if (stages.get(i).endMs < fetchStartMs) {
                stages.remove(i);
                return true;
            }
        }

        return false;
    }

    /**
     * How many stages the warm-up's run has recorded so far (see {@link #runWarmUp}): where a step of it begins (see
     * {@link #describeWarmUp})
     */
    public static synchronized int countWarmUpStages() {
        List<Stage> stages = sStages.get(WARM_UP_KEY);

        return stages != null ? stages.size() : 0;
    }

    /**
     * The warm-up's stages ended since the count was taken (see {@link #countWarmUpStages}), in the order they started, e.g. "player
     * JS load (first of run) 19.3 s, player download 1.1 s, player preprocess 12.9 s": what a step of it ran, told with the step when no
     * fetch waited for it too (YNM4W0VE: a run's player data took 17 s again, 11 min after the one before had preprocessed the player,
     * and nothing said whether it was preprocessed again). Null for none, e.g. the player was loaded already.
     */
    @Nullable
    public static synchronized String describeWarmUp(int fromCount) {
        List<Stage> stages = sStages.get(WARM_UP_KEY);

        if (stages == null || stages.size() <= fromCount) {
            return null;
        }

        List<Stage> ended = new ArrayList<>(stages.subList(fromCount, stages.size()));
        Collections.sort(ended, (a, b) -> a.startMs != b.startMs ? Long.compare(a.startMs, b.startMs) : Integer.compare(a.depth, b.depth));
        StringBuilder result = new StringBuilder();

        for (int i = 0; i < ended.size() && i < MAX_DESCRIBED_STAGES; i++) {
            Stage stage = ended.get(i);

            if (result.length() > 0) {
                result.append(", ");
            }

            result.append(stage.name);

            if (stage.detail != null) {
                result.append(" (").append(stage.detail).append(')');
            }

            result.append(String.format(Locale.US, " %.1f s", (stage.endMs - stage.startMs) / 1_000f));
        }

        if (ended.size() > MAX_DESCRIBED_STAGES) {
            result.append(", ").append(ended.size() - MAX_DESCRIBED_STAGES).append(" more");
        }

        return result.toString();
    }

    /**
     * The stages of every fetch of the video recorded so far, in the order they started (an outer one before the ones it holds), and
     * forgotten. Empty when it wasn't fetched (or long ago).
     */
    public static synchronized List<Stage> take(String videoId) {
        List<Stage> stages = videoId != null ? sStages.remove(videoId) : null;
        sWarmUpShown.remove(videoId);

        if (stages == null) {
            return Collections.emptyList();
        }

        List<Stage> result = new ArrayList<>(stages);
        Collections.sort(result, (a, b) -> a.startMs != b.startMs ? Long.compare(a.startMs, b.startMs) : Integer.compare(a.depth, b.depth));

        return Collections.unmodifiableList(result);
    }

    /**
     * The stages of the video so far, the ones still going too (ending {@link Stage#OPEN}), in the order they started, without
     * forgetting them: what a fetch that hasn't ended is at
     */
    public static synchronized List<Stage> peek(String videoId) {
        List<Stage> result = new ArrayList<>();
        List<Stage> stages = videoId != null ? sStages.get(videoId) : null;

        if (stages != null) {
            result.addAll(stages);
        }

        List<Stage> warmUpStages = new ArrayList<>();
        List<Stage> prefetchStages = new ArrayList<>();

        for (Span span : sOpenSpans) {
            if (span.mTrace != null && span.mTrace.videoId.equals(videoId)) {
                String detail = span.mOpenDetail;
                result.add(new Stage(span.mName, span.mTrace.withMark(detail), span.mDepth, span.mStartMs, Stage.OPEN));

                // Waits for the warm-up still: what the warm-up is at, under it (C4JB8CZX: a start given up after 13.5 s in a lock wait
                // the warm-up's player data held, which said nothing of what it ran)
                if (isWarmUpWait(detail) && !WARM_UP_KEY.equals(videoId)) {
                    addOpenWarmUpStages(warmUpStages, span);
                }

                // Waits for a prefetch still: what it's at, under it (see Span#waitsForPrefetch)
                if (span.mPrefetchVideoId != null) {
                    addOpenPrefetchStages(prefetchStages, span);
                }
            }
        }

        result.addAll(warmUpStages);
        result.addAll(prefetchStages);

        Collections.sort(result, (a, b) -> a.startMs != b.startMs ? Long.compare(a.startMs, b.startMs) : Integer.compare(a.depth, b.depth));

        return Collections.unmodifiableList(result);
    }

    /**
     * The fetch (or prefetch, or warm-up) whose stages are timed on this thread, for another thread to ask what it's at (see
     * {@link #describeOpen}). Null for none.
     */
    @Nullable
    public static Object current() {
        return sTrace.get();
    }

    /**
     * The stages still going of a fetch (see {@link #current}), outer to inner, its own outermost one left out, and how long the
     * innermost has run: e.g. "TV attempt > request, 4980 ms", "player JS > player JS load (new player) > player preprocess, 9120 ms".
     * What a fetch that holds the fetches' lock with nobody waiting for it is stuck in (see FormatInfoWrapper#getLockHolder):
     * 3ZDV41CQ's opens waited 13.5 s and 17.1 s behind "fetch …, abandoned", about 22 s each, and nothing told whether it was a
     * request, the sign-in or a player's load. Null with none going (e.g. between two stages), or no fetch.
     */
    @Nullable
    public static synchronized String describeOpen(@Nullable Object fetch) {
        if (fetch == null) {
            return null;
        }

        StringBuilder result = new StringBuilder();
        Span innermost = null;

        // In the order they began: outer to inner, on the fetch's one thread
        for (Span span : sOpenSpans) {
            if (span.mTrace != fetch || span.mDepth == 0) {
                continue;
            }

            if (result.length() > 0) {
                result.append(" > ");
            }

            result.append(span.mName);
            String detail = span.mOpenDetail;

            if (detail != null) {
                result.append(" (").append(detail).append(')');
            }

            innermost = span;
        }

        if (innermost == null) {
            return null;
        }

        return result.append(", ").append(sClock.now() - innermost.mStartMs).append(" ms").toString();
    }

    static synchronized void resetForTesting(@Nullable Clock clock) {
        sOpenSpans.clear();
        sStages.clear();
        sWarmUpShown.clear();
        sTrace.remove();
        sClock = clock != null ? clock : SystemClock::elapsedRealtime;
    }
}
