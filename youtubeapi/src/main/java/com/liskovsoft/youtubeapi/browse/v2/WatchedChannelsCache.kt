package com.liskovsoft.youtubeapi.browse.v2

import com.google.gson.Gson
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.app.nsigsolver.common.CacheService
import com.liskovsoft.youtubeapi.app.nsigsolver.common.CachedData
import com.liskovsoft.youtubeapi.service.YouTubeSignInService

/**
 * The channels of the latest videos of History, kept between the runs for the selected account, so the Channels section sorted
 * Most relevant doesn't read many pages of History each time it's shown (see BrowseService2.getSubscribedChannelsByRelevance). Its
 * first page, read each time, adds the ones watched since.<br/>
 * All of them go when History is cleared here. A video removed from History stays till it's past the [MAX_VIDEOS] kept.<br/>
 * Read and written off the main thread, one at a time.
 */
internal object WatchedChannelsCache {
    private val TAG = WatchedChannelsCache::class.java.simpleName
    private const val SECTION = "watched-channels"
    private const val KEY = "videos"
    // The latest ones: more would weigh what was watched long ago
    const val MAX_VIDEOS = 300

    /**
     * A video of History
     */
    data class Video(val videoId: String, val channelId: String)

    // As kept on disk: a field can come back null
    private class Stored(val videos: List<StoredVideo?>?)
    private class StoredVideo(val videoId: String?, val channelId: String?)

    private val lock = Any()
    // Newest first
    private var videos: List<Video>? = null
    // The account of the videos. Null: none read yet.
    private var profile: String? = null

    /**
     * The videos kept for the selected account, newest first, null when there are none (e.g. signed out, the first load, a call of
     * another account)
     */
    fun get(): List<Video>? {
        return synchronized(lock) {
            val current = getProfile() ?: return null

            if (profile != current) {
                videos = load(current)
                profile = current
            }

            videos
        }
    }

    /**
     * @param newVideos newest first: the latest [MAX_VIDEOS] are kept
     */
    fun put(newVideos: List<Video>) {
        synchronized(lock) {
            val current = getProfile() ?: return
            val kept = newVideos.take(MAX_VIDEOS)

            videos = kept
            profile = current
            store(current, kept)
        }
    }

    /**
     * History is cleared
     */
    @JvmStatic
    fun clear() {
        synchronized(lock) {
            val current = getProfile() ?: return

            videos = null
            profile = current

            try {
                CacheService.clear(SECTION)
            } catch (e: Exception) {
                Log.e(TAG, "Can't clear the watched channels: %s", e.message)
            }
        }
    }

    private fun getProfile(): String? {
        if (!GlobalPreferences.isInitialized()) {
            return null
        }

        val signInService = YouTubeSignInService.instance()

        // Another account's call: the ones kept are the selected account's
        if (!signInService.isSelectedAccountCall) {
            return null
        }

        return signInService.selectedAccount?.profileName
    }

    private fun load(profile: String): List<Video>? {
        return try {
            val cached = CacheService.load(SECTION, KEY) ?: return null

            // Another account's
            if (cached.version != profile) {
                return null
            }

            Gson().fromJson(cached.code, Stored::class.java)?.videos?.mapNotNull { video ->
                val videoId = video?.videoId
                val channelId = video?.channelId

                if (videoId != null && channelId != null) Video(videoId, channelId) else null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Can't load the watched channels: %s", e.message)
            null
        }
    }

    private fun store(profile: String, videos: List<Video>) {
        try {
            val stored = Stored(videos.map { StoredVideo(it.videoId, it.channelId) })

            CacheService.store(SECTION, KEY, CachedData(Gson().toJson(stored), profile))
        } catch (e: Exception) {
            Log.e(TAG, "Can't store the watched channels: %s", e.message)
        }
    }
}
