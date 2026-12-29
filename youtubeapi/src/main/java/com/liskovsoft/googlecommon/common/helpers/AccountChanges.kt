package com.liskovsoft.googlecommon.common.helpers

import androidx.annotation.VisibleForTesting
import okhttp3.Response

/**
 * When the app last changed something YouTube recommends from: a watch (the history's playback and watch time), a like or dislike,
 * a subscription, a feedback (e.g. Not interested, Don't recommend channel, a video removed from the history), the history cleared.
 * Home loaded before it is out of date. YouTube's apps learn it from the answers (responseContext.stateTags), which the TV client
 * doesn't get: the requests that made the changes say it here.
 */
internal object AccountChanges {
    private val CHANGE_PATHS = arrayOf(
        "/youtubei/v1/like/like",
        "/youtubei/v1/like/dislike",
        "/youtubei/v1/like/removelike",
        "/youtubei/v1/subscription/subscribe",
        "/youtubei/v1/subscription/unsubscribe",
        "/youtubei/v1/feedback",
        "/youtubei/v1/history/clear_watch_history",
        "/api/stats/playback",
        "/api/stats/watchtime"
    )

    /**
     * System.currentTimeMillis of the last change made, 0 when none was made since the app started
     */
    @Volatile
    @JvmStatic
    var lastChangeTimeMs: Long = 0
        private set

    @VisibleForTesting
    internal var clock: () -> Long = { System.currentTimeMillis() }

    /**
     * A change is made when its request succeeds
     */
    @JvmStatic
    fun onResponse(response: Response) {
        if (!response.isSuccessful) {
            return
        }

        val path = response.request.url.encodedPath

        if (CHANGE_PATHS.any { path == it }) {
            lastChangeTimeMs = clock()
        }
    }

    @VisibleForTesting
    internal fun reset() {
        lastChangeTimeMs = 0
    }
}
