package com.liskovsoft.youtubeapi.app

import android.os.SystemClock

/**
 * A poToken whose make failed on its network (see isNetworkFailure), or that BotGuard's server answered with an error, e.g. HTTP 429 (see
 * findResponseCodeError), isn't made again till its backoff ends: the TV client's request goes without one at once, a web client's
 * attempt fails at once as the make did (they can't stream without theirs). N888ND4C (a Hisense TV in China, 5 days): BotGuard's
 * interpreter, from www.google.com, failed TLS on 73 of 87 makes and
 * timed out on 3 (20 s each) while www.youtube.com answered. Each start waited for the make, 236 s in all, 24 starts 3 s or more, and no
 * token ever came; SABR's server didn't want one (NOT_REQUIRED on every start). The backoff grows each time the make fails so again,
 * from a minute to half an hour (see BACKOFF_MS), or as long as the server asked for, up to the same half an hour; a token made ends it.
 *
 * @param clock in the time of SystemClock#elapsedRealtime
 */
internal class PoTokenBackoff(private val clock: () -> Long = { SystemClock.elapsedRealtime() }) {
    @Volatile
    private var untilMs = -1L
    /**
     * In a row, since a token was last made
     */
    @Volatile
    private var failures = 0
    /**
     * The failure it backs off for, e.g. "TLS failed (www.google.com)", null when it doesn't
     */
    @Volatile
    var cause: String? = null
        private set
    /**
     * What the make that it backs off for failed with, null when it doesn't
     */
    @Volatile
    var error: Throwable? = null
        private set

    fun isOn(): Boolean = untilMs >= 0 && clock() < untilMs

    /**
     * The failure it backs off for, while it does (see #error)
     */
    fun errorIfOn(): Throwable? = error?.takeIf { isOn() }

    /**
     * @param cause e.g. "TLS failed (www.google.com)" (see describePoTokenFailure)
     * @param error what the make failed with
     * @param minWaitMs the server asked not to be asked again for this long (see PoTokenException#retryAfterMs). Taken up to the longest
     * backoff: one bad header doesn't leave the client without a token for a day.
     */
    @Synchronized
    fun onFailed(cause: String, error: Throwable, minWaitMs: Long = 0) {
        untilMs = clock() + maxOf(BACKOFF_MS[minOf(failures, BACKOFF_MS.size - 1)], minOf(minWaitMs, BACKOFF_MS.last()))
        failures++
        this.cause = cause
        this.error = error
    }

    @Synchronized
    fun onMade() {
        untilMs = -1
        failures = 0
        cause = null
        error = null
    }

    companion object {
        /**
         * Of each failure in a row, the last one's for the ones after it
         */
        internal val BACKOFF_MS = longArrayOf(60_000, 2 * 60_000, 5 * 60_000, 10 * 60_000, 30 * 60_000)
    }
}
