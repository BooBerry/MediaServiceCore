package com.liskovsoft.youtubeapi.service.internal

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo

/**
 * The formats fetched last, and the next video's fetched ahead (see FormatInfoWrapper#prefetchFormatInfo), one of each: the ones fetched
 * ahead don't replace the ones of the video playing, which still asks for its own (e.g. its history, its storyboard). Only the ones still
 * usable are given (see MediaItemFormatInfo#isCacheActual).
 * The fetches use it under their lock, one at a time. It's cleared from any thread (see FormatInfoWrapper#invalidateCache), a fetch
 * ahead running or not. Whether formats are still usable is asked outside its own lock: that asks the app's and the poToken's state.
 */
internal class FormatInfoCache {
    private var mCached: MediaItemFormatInfo? = null
    private var mPrefetched: MediaItemFormatInfo? = null
    /**
     * Of the clears: a fetch ahead that ends after one keeps nothing, nor puts back what was cached
     */
    private var mClears = 0

    /**
     * The ones fetched last, when they're the video's
     */
    fun get(videoId: String?): MediaItemFormatInfo? = synchronized(this) { mCached }?.takeIf { isUsableFor(it, videoId) }

    /**
     * Fetched for the video: they're the cached ones. Unplayable ones aren't kept, the next fetch asks again.
     *
     * @param clears of the fetch when it began (see clears), null for any: after a clear since, what it got isn't kept. It may be what
     * the clear was for (e.g. the formats of a client picked away from, see FormatInfoWrapper#pickClient), and the next fetch would take it.
     */
    fun put(formatInfo: MediaItemFormatInfo?, clears: Int? = null) {
        val kept = formatInfo?.takeUnless { it.isUnplayable() }

        synchronized(this) {
            if (clears == null || clears == mClears) {
                mCached = kept
            }
        }
    }

    /**
     * Of the clears so far (see put)
     */
    val clears: Int
        get() = synchronized(this) { mClears }

    /**
     * Cached or fetched ahead
     */
    fun contains(videoId: String?): Boolean =
        get(videoId) != null || synchronized(this) { mPrefetched }?.takeIf { isUsableFor(it, videoId) } != null

    /**
     * The ones fetched ahead for the video, left there (see takePrefetched)
     */
    fun peekPrefetched(videoId: String?): MediaItemFormatInfo? = synchronized(this) { mPrefetched }?.takeIf { isUsableFor(it, videoId) }

    /**
     * The ones fetched ahead for the video become the cached ones, in place of the ones before: the video plays now
     *
     * @param guard see prefetch: none are taken when it doesn't run the write
     */
    fun takePrefetched(videoId: String?, guard: (Runnable) -> Boolean = RUN): MediaItemFormatInfo? {
        val prefetched = synchronized(this) { mPrefetched }?.takeIf { isUsableFor(it, videoId) } ?: return null
        var isTaken = false

        guard(Runnable {
            synchronized(this) {
                // Not when they were cleared meanwhile
                if (mPrefetched === prefetched) {
                    mPrefetched = null
                    mCached = prefetched
                    isTaken = true
                }
            }
        })

        return prefetched.takeIf { isTaken }
    }

    /**
     * Fetched ahead: what the fetch puts (see put) is kept apart for the video, and the cached ones are put back. Not while the fetch
     * runs: it's not a lock to hold for a request.
     *
     * @param guard runs each write the fetch ahead makes of the cache (as it begins, and as it ends), or doesn't when the cache isn't
     * this fetch's any more: another fetch went on beside it and cached its own (see FormatInfoWrapper#writeUnlessSuperseded, which
     * makes the check and the write one step). Nothing is fetched, kept or put back then. False when it didn't run the write.
     */
    fun prefetch(videoId: String, guard: (Runnable) -> Boolean = RUN, fetch: () -> Unit) {
        var cached: MediaItemFormatInfo? = null
        var clears = 0

        val isBegun = guard(Runnable {
            synchronized(this) {
                cached = mCached
                clears = mClears
                mPrefetched = null
            }
        })

        if (!isBegun) {
            return
        }

        var isFetched = false

        try {
            fetch()
            isFetched = true
        } finally {
            guard(Runnable {
                synchronized(this) {
                    if (mClears == clears) {
                        mPrefetched = if (isFetched) mCached?.takeIf { it.getVideoId() == videoId } else null
                        mCached = cached
                    } else {
                        // Cleared meanwhile (e.g. another account): neither is used
                        mPrefetched = null
                        mCached = null
                    }
                }
            })
        }
    }

    @Synchronized
    fun clear() {
        mCached = null
        mPrefetched = null
        mClears++
    }

    /**
     * The ones kept that the tester tells so of. A fetch that runs keeps what it gets.
     */
    @Synchronized
    fun drop(tester: (MediaItemFormatInfo) -> Boolean) {
        mCached = mCached?.takeUnless(tester)
        mPrefetched = mPrefetched?.takeUnless(tester)
    }

    private fun isUsableFor(formatInfo: MediaItemFormatInfo, videoId: String?): Boolean =
        videoId != null && formatInfo.getVideoId() == videoId && formatInfo.isCacheActual()

    private companion object {
        /**
         * The guard of a cache nothing else writes beside (see prefetch): each write is run
         */
        val RUN: (Runnable) -> Boolean = { write ->
            write.run()
            true
        }
    }
}
