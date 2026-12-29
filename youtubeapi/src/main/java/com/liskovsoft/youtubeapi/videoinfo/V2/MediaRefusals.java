package com.liskovsoft.youtubeapi.videoinfo.V2;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.liskovsoft.youtubeapi.common.helpers.AppClient;

import java.util.HashMap;
import java.util.Map;

/**
 * The clients whose servers refused a video's media (told by the player, see VideoInfoService#onMediaRefused): the video's fetches ask
 * them after the order's others, those at the bot check included. The app picked another client for the video, and the fetch, walking the
 * order when that one couldn't play it, came back to the one that refused it. FH9JT01X #5-#12: VISIONOS's DASH answered 403, TV_SAMSUNG
 * was at the bot check, and the fetch gave VISIONOS's formats three times more, refused each time after a reload.<br/>
 * Of one video, the last one refused. A plain file's refusal (the "url_list" one, with the legacy codecs) is the client's for the others
 * too: BXN084BZ #4-#11, TV's and TV_SAMSUNG's answered 403 for five videos in a row, TV_DOWNGRADED's played each.<br/>
 * The next video's fetch runs on another thread than the player's: guarded by itself.
 */
final class MediaRefusals {
    /**
     * As long as the app passes over them (see VideoLoaderController#isRefusedForVideo there)
     */
    private static final long VIDEO_MS = 10 * 60_000;
    /**
     * Of a plain file, for every video. Not for good: the file's URL is refused by what its server knows of the client then.
     */
    private static final long PLAIN_FILE_MS = 6 * 60 * 60_000;
    private final Map<AppClient, Long> mVideoRefusals = new HashMap<>();
    private final Map<AppClient, Long> mPlainFileRefusals = new HashMap<>();
    @Nullable
    private String mVideoId;
    private boolean mIsPlainFilePlayed;

    /**
     * @param isPlainFile it was the client's plain file, not its DASH, HLS or SABR
     */
    synchronized void add(String videoId, AppClient client, boolean isPlainFile) {
        if (!videoId.equals(mVideoId)) {
            mVideoId = videoId;
            mVideoRefusals.clear();
        }

        long nowMs = SystemClock.elapsedRealtime();
        mVideoRefusals.put(client, nowMs);

        if (isPlainFile) {
            mPlainFileRefusals.put(client, nowMs);
        }
    }

    /**
     * It's asked in its place again (e.g. its poToken is made again for the video)
     */
    synchronized void remove(AppClient client) {
        mVideoRefusals.remove(client);
        mPlainFileRefusals.remove(client);
    }

    synchronized void clear() {
        mVideoRefusals.clear();
        mPlainFileRefusals.clear();
    }

    /**
     * The videos are played from their plain files, where a client has one (the player's setting)
     */
    synchronized void setPlainFilePlayed(boolean isPlayed) {
        mIsPlainFilePlayed = isPlayed;
    }

    synchronized boolean contains(@Nullable String videoId, AppClient client) {
        long nowMs = SystemClock.elapsedRealtime();

        return videoId != null && videoId.equals(mVideoId) && isSince(mVideoRefusals.get(client), nowMs, VIDEO_MS)
                || mIsPlainFilePlayed && isSince(mPlainFileRefusals.get(client), nowMs, PLAIN_FILE_MS);
    }

    private static boolean isSince(@Nullable Long refusedMs, long nowMs, long keptMs) {
        return refusedMs != null && nowMs - refusedMs < keptMs;
    }
}
