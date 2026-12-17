package com.liskovsoft.youtubeapi.browse.v2

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.youtubeapi.service.YouTubeSignInService

/**
 * The shorts of the Subscriptions (see BrowseService2.getSubscriptionsShorts), kept in memory for [MAX_AGE_NS] for the selected
 * account: they're the latest page of shorts of up to 100 channels, which takes about 10 s to read, so going back to them (e.g.
 * through the sidebar, or with the Videos/Shorts toggle) shows the ones read before.<br/>
 * They're read again when a channel is subscribed to or unsubscribed from in the app (see ActionsServiceWrapper.subscribe), when
 * the section is refreshed (see ContentService.clearSubscriptionsShorts), and for another account. Not when the channels kept on
 * the device catch up with YouTube's (see WatchNextService): that happens as the shorts are played, and YouTube's are the same.
 */
internal object SubscriptionsShortsCache {
    private const val MAX_AGE_NS = 10 * 60 * 1_000_000_000L

    private val lock = Any()
    private var group: MediaGroup? = null
    // The account of the group, null when signed out
    private var profile: String? = null
    // When the group began to be read, in the time of System.nanoTime
    private var readAtNs = 0L
    // Counts the clears: shorts read across one aren't kept, they can be the ones of the subscriptions before
    private var generation = 0L

    /**
     * The kept shorts of the selected account, else the ones [read] gives, kept unless the subscriptions changed or another account
     * was selected meanwhile
     * @return null when none are kept and [read] gives none
     */
    @JvmStatic
    fun getOrRead(read: () -> MediaGroup?): MediaGroup? {
        // A call for another account: its shorts aren't the kept ones, and aren't kept
        if (!YouTubeSignInService.instance().isSelectedAccountCall) {
            return read()
        }

        val startNs = System.nanoTime()
        val startProfile = getProfile()
        val startGeneration = synchronized(lock) {
            group?.takeIf { profile == startProfile && startNs - readAtNs < MAX_AGE_NS }?.let { return it }

            generation
        }

        val result = read() ?: return null
        val endProfile = getProfile()

        synchronized(lock) {
            if (generation == startGeneration && endProfile == startProfile) {
                group = result
                profile = startProfile
                readAtNs = startNs
            }
        }

        return result
    }

    /**
     * The shorts are read again next time
     */
    @JvmStatic
    fun clear() {
        synchronized(lock) {
            group = null
            generation++
        }
    }

    private fun getProfile(): String? = YouTubeSignInService.instance().selectedAccount?.profileName
}
