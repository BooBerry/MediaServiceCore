package com.liskovsoft.youtubeapi.videoinfo.V2;

import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.util.ArrayList;
import java.util.List;

/**
 * The bot checks noted in this run (see VideoInfoService#noteBotChecks), the last {@link #MAX_KEPT}: which client asked for a sign-in, of
 * which video, when, what it answered, and which client played that video. A start fetched with a client the bot check moved it to said
 * only "TV at the bot check 2 s ago", and the check itself was in no record (835A3C7V's start at 13:02:12; MZRKFQXG, TV, TV_DOWNGRADED
 * and TV_SAMSUNG at the bot check all session, 23 starts on VISIONOS). Any thread.
 */
public final class BotChecks {
    @VisibleForTesting
    static final int MAX_KEPT = 8;
    @VisibleForTesting
    static Clock sClock = SystemClock::elapsedRealtime;
    private static final List<Check> sChecks = new ArrayList<>();

    interface Clock {
        long now();
    }

    /**
     * One client's answer that put it at the bot check
     */
    public static final class Check {
        /**
         * E.g. TV
         */
        public final String client;
        /**
         * The client that played the video after it, e.g. VISIONOS
         */
        public final String playedOn;
        /**
         * Null when not known
         */
        @Nullable
        public final String videoId;
        /**
         * {@link SystemClock#elapsedRealtime()}
         */
        public final long atMs;
        /**
         * The answer's playability status, e.g. LOGIN_REQUIRED
         */
        @Nullable
        public final String status;
        /**
         * Why, as it was given, e.g. "Sign in to confirm you're not a bot" (see ClientAttempts#shortReason)
         */
        @Nullable
        public final String reason;

        Check(String client, String playedOn, @Nullable String videoId, long atMs, @Nullable String status, @Nullable String reason) {
            this.client = client;
            this.playedOn = playedOn;
            this.videoId = videoId;
            this.atMs = atMs;
            this.status = status;
            this.reason = reason;
        }
    }

    private BotChecks() {
    }

    static void record(String client, String playedOn, @Nullable String videoId, @Nullable String status, @Nullable String reason) {
        synchronized (sChecks) {
            if (sChecks.size() >= MAX_KEPT) {
                sChecks.remove(0);
            }

            sChecks.add(new Check(client, playedOn, videoId, sClock.now(), status, ClientAttempts.shortReason(reason)));
        }
    }

    /**
     * The oldest first
     */
    public static List<Check> snapshot() {
        synchronized (sChecks) {
            return new ArrayList<>(sChecks);
        }
    }

    @VisibleForTesting
    static void reset() {
        synchronized (sChecks) {
            sChecks.clear();
        }

        sClock = SystemClock::elapsedRealtime;
    }
}
