package com.liskovsoft.youtubeapi.app.nsigsolver.common

import kotlinx.coroutines.runBlocking

internal object YouTubeInfoExtractor: InfoExtractor() {
    val cache: CacheService = CacheService

    /**
     * Tried three times: one interrupted download (e.g. a canceled request) left the player without its source (see
     * PlayerDataExtractor#isPlayerMissing)
     */
    fun loadPlayer(playerUrl: String): String = runBlocking {
        return@runBlocking downloadWebpage(playerUrl, tries = 3, errorMsg = "loadPlayer")
    }

    fun loadPlayerSilent(playerUrl: String): String? {
        return try {
            loadPlayer(playerUrl)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun downloadWebpageWithRetries(url: String, errorMsg: String? = null): String = runBlocking {
        return@runBlocking downloadWebpage(url, tries = 3, errorMsg = errorMsg)
    }

    fun downloadWebpageSilent(url: String): String? {
        return try {
            downloadWebpageWithRetries(url)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}