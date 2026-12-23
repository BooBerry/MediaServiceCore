package com.liskovsoft.youtubeapi.lounge;

import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

/**
 * What the remote control's listening did since the process started (see LoungeService#startListening): the sessions it opened, the tries
 * that failed, the last failure, and the shortest time between two tries. CW46K6EB #1: a heap that filled in three hours with the TV off,
 * the listening the one thing known to run all that time, and nothing told how. Any thread.
 */
public final class LoungeSessions {
    @VisibleForTesting
    static Clock sClock = SystemClock::elapsedRealtime;
    private static int sOpened;
    private static int sFailed;
    @Nullable
    private static String sLastFailure;
    private static long sLastFailureMs;
    private static long sLastTryMs = -1;
    private static long sShortestGapMs = -1;

    @VisibleForTesting
    interface Clock {
        long now();
    }

    private LoungeSessions() {
    }

    static synchronized void onTry() {
        long nowMs = sClock.now();

        if (sLastTryMs >= 0) {
            long gapMs = nowMs - sLastTryMs;
            sShortestGapMs = sShortestGapMs < 0 ? gapMs : Math.min(sShortestGapMs, gapMs);
        }

        sLastTryMs = nowMs;
    }

    static synchronized void onOpened() {
        sOpened++;
    }

    /**
     * @param reason with the server's host, e.g. "timed out (www.youtube.com)"
     */
    static synchronized void onFailed(@Nullable String reason) {
        sFailed++;
        sLastFailure = reason;
        sLastFailureMs = sClock.now();
    }

    public static synchronized int getOpened() {
        return sOpened;
    }

    public static synchronized int getFailed() {
        return sFailed;
    }

    /**
     * Null when none failed, or it isn't known why
     */
    @Nullable
    public static synchronized String getLastFailure() {
        return sLastFailure;
    }

    /**
     * How long ago the last failure was, -1 for none
     */
    public static synchronized long getLastFailureAgoMs() {
        return sFailed > 0 ? sClock.now() - sLastFailureMs : -1;
    }

    /**
     * The shortest time from one try's begin to the next's, -1 with fewer than two
     */
    public static synchronized long getShortestGapMs() {
        return sShortestGapMs;
    }

    @VisibleForTesting
    static synchronized void resetForTesting() {
        sClock = SystemClock::elapsedRealtime;
        sOpened = 0;
        sFailed = 0;
        sLastFailure = null;
        sLastFailureMs = 0;
        sLastTryMs = -1;
        sShortestGapMs = -1;
    }
}
