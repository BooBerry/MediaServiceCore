package com.liskovsoft.youtubeapi.app.playerdata

import com.liskovsoft.youtubeapi.app.nsigsolver.provider.InfoExtractorError
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages

/**
 * The player's JS source got from YouTube, a stage of the fetch that waits for it (see FetchStages): its size, or that it failed
 */
internal object PlayerDownload {
    const val STAGE = "player download"
    const val FAILED = "failed"

    fun time(download: () -> String?): String? {
        val span = FetchStages.begin(STAGE)
        var code: String? = null

        try {
            code = download()
        } finally {
            // Its characters: a player is ASCII, a byte each
            span.end(code?.let { FetchStages.formatBytes(it.length.toLong()) } ?: FAILED)
        }

        return code
    }

    /**
     * What a solve threw is a download that failed (the player's, got by its solver, see JsChallengeProvider#getPlayer), not a player
     * its solver can't solve
     */
    fun isFailure(error: Throwable): Boolean {
        var cause: Throwable? = error

        while (cause != null) {
            if (cause is InfoExtractorError) {
                return true
            }

            val next = cause.cause
            cause = if (next !== cause) next else null
        }

        return false
    }
}
