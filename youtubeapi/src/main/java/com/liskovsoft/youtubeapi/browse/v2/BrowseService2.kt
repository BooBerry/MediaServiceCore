package com.liskovsoft.youtubeapi.browse.v2

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.browse.v2.gen.*
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.*
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper
import com.liskovsoft.youtubeapi.channelfeed.ChannelFeedService
import com.liskovsoft.youtubeapi.common.models.gen.ItemWrapper
import com.liskovsoft.youtubeapi.common.models.gen.getChannelId
import com.liskovsoft.youtubeapi.common.models.gen.getCurrentStateIndex
import com.liskovsoft.youtubeapi.common.models.gen.getPlaylistId
import com.liskovsoft.youtubeapi.common.models.gen.isLoggedIn
import com.liskovsoft.youtubeapi.common.models.gen.getVideoId
import com.liskovsoft.youtubeapi.common.models.gen.isLive
import com.liskovsoft.youtubeapi.common.models.gen.isUpcoming
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.BaseMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.ShortsMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.TabMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.next.v2.gen.getItems
import com.liskovsoft.youtubeapi.next.v2.gen.getContinuationToken
import com.liskovsoft.youtubeapi.next.v2.gen.getShelves
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup
import com.liskovsoft.sharedutils.mylogger.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private val TAG = BrowseService2::class.java.simpleName
private const val PLAYLIST_MAX_PAGES = 500 // 15 videos a page on TV. A playlist holds 5000 at most.
// The pages of a playlist read at the same time (see readPlaylistPagesAtOnce): 1864 videos in 4.8 s rather than 26 s, a few more
// would crowd the requests of the rows being shown meanwhile (e.g. Home while Watch later is read, see WatchLaterManager)
private const val PLAYLIST_PAGES_AT_ONCE = 6
private const val CHANNEL_ID_PREFIX = "UC"
private const val SHORTS_PLAYLIST_PREFIX = "UUSH" // the uploads playlist of a channel is "UU", its shorts "UUSH"
private const val VIDEOS_PLAYLIST_PREFIX = "UULF" // its videos, without the shorts and the live streams
private const val LIVE_PLAYLIST_PREFIX = "UULV" // its live streams: on air, upcoming and ended
// The Subscriptions read for some channels (see getSubscriptions). About 15 videos a page on TV, 0.4 s each.
private const val CHANNEL_ITEMS_MAX_AGE_S = 21 * 24 * 60 * 60L
private const val CHANNEL_ITEMS_PARTS = 4 // of time, read at once
private const val CHANNEL_ITEMS_MAX_PAGES = 40 // a part, or all of them when read one after another: three weeks of 126 channels
private const val KNOWN_MAX_PAGES = 10 // looking for the ones read before: past them, all of them are read again
private const val NEWEST_VIDEO_COUNT = 5 // a few, as one can be deleted
// The pages of History read at once while a row of it has no card (see getHistoryRows): about 150 videos, 4 s more at most
private const val HISTORY_ROWS_MAX_PAGES = 10
// The pages of History read for the channels watched most (see getWatchedChannelIds): about 90 videos, 0.3 s each. Usually one, the
// rest after a first load, or when more were watched since the last one.
private const val WATCHED_CHANNELS_MAX_PAGES = 6

internal open class BrowseService2 {
    private var mBrowseApi = RetrofitHelper.create(BrowseApi::class.java)

    //fun getHome(): List<MediaGroup?>? {
    //    val home = getBrowseRows(BrowseApiHelper.getHomeQueryWeb(), MediaGroup.TYPE_HOME)
    //    return if (home?.size ?: 0 < 5) listOfNotNull(home, getRecommended()).flatten() else home
    //}

    fun getHome(): Pair<List<MediaGroup?>?, String?>? {
        //val rows = getBrowseRows(BrowseApiHelper.getHomeQueryWeb(), MediaGroup.TYPE_HOME)
        //
        //if (rows?.all { it?.isEmpty == true } != false) // in anonymous mode WEB home page is empty
        //    return getBrowseRowsTV(BrowseApiHelper.getHomeQueryTV(), MediaGroup.TYPE_HOME)
        //
        //return Pair(rows, null)

        return getBrowseRowsTV(BrowseApiHelper::getHomeQuery, MediaGroup.TYPE_HOME)
    }

    fun getSports(): Pair<List<MediaGroup?>?, String?>? {
        return getBrowseRowsTV(BrowseApiHelper::getSportsQuery, MediaGroup.TYPE_SPORTS)
    }

    fun getLive(): Pair<List<MediaGroup?>?, String?>? {
        return getBrowseRowsTV(BrowseApiHelper::getLiveQuery, MediaGroup.TYPE_LIVE)
    }

    /**
     * The videos of the signed-in account, with the private and unlisted ones
     */
    fun getMyVideos(): MediaGroup? {
        return getBrowseGridTV(BrowseApiHelper::getMyVideosQuery, MediaGroup.TYPE_MY_VIDEOS)
    }

    /**
     * The TV "Your videos" has no shorts. They're on the channel of the account, the channel of its videos.
     */
    fun getMyShorts(myVideos: MediaGroup?): MediaGroup? {
        if (MediaGroupOptions.create(MediaGroup.TYPE_MY_VIDEOS).removeShorts) {
            return null
        }

        return myVideos?.mediaItems?.firstNotNullOfOrNull { it?.channelId }?.let { getChannelShortsTV(it) }
    }

    /**
     * The Shorts tab gives the row its name. Its shorts have neither the views nor the date: the ones of the channel's
     * playlist of shorts (UUSH) are shown instead, when it can be read.
     */
    private fun getChannelShortsTV(channelId: String): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_MY_VIDEOS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getChannelShortsQuery(options.clientTV, channelId))
        val shelf = RetrofitHelper.get(browseResult)?.getShelves()?.firstOrNull { it?.containsShorts() == true }
            ?.let { ShelfSectionMediaGroup(it, options) } ?: return null

        return getShortsPlaylistTV(channelId, options)?.apply { title = shelf.title } ?: shelf
    }

    /**
     * The shorts of the channel, newest first, as a playlist: "UUSH" + the channel id without "UC"
     */
    private fun getShortsPlaylistTV(channelId: String, options: MediaGroupOptions): BrowseMediaGroupTV? {
        if (!channelId.startsWith(CHANNEL_ID_PREFIX)) {
            return null
        }

        val playlistId = "VL" + SHORTS_PLAYLIST_PREFIX + channelId.removePrefix(CHANNEL_ID_PREFIX)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getChannelQuery(options.clientTV, playlistId))

        return RetrofitHelper.get(browseResult)?.let { BrowseMediaGroupTV(it, options) }?.takeIf { !it.isEmpty }
    }

    fun getMovies(): Pair<List<MediaGroup?>?, String?>? {
        return getBrowseRowsTV(BrowseApiHelper::getMoviesQuery, MediaGroup.TYPE_MOVIES)
    }

    fun getKidsHome(): List<MediaGroup?>? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_KIDS_HOME)
        val kidsResult = mBrowseApi.getBrowseResultKids(BrowseApiHelper.getKidsHomeQuery())

        return RetrofitHelper.get(kidsResult)?.let {
            val result = mutableListOf<MediaGroup?>()
            it.getRootSection()?.let { result.add(KidsSectionMediaGroup(it, options)) }
            it.getSections()?.forEach {
                if (it?.getItems() == null && it?.getParams() != null) {
                    val kidsResultNested = mBrowseApi.getBrowseResultKids(BrowseApiHelper.getKidsHomeQuery(it.getParams()!!))
                    RetrofitHelper.get(kidsResultNested)?.getRootSection()?.let {
                        result.add(KidsSectionMediaGroup(it, options))
                    }
                }
            }

            result
        }
    }

    open fun getSubscriptions(): MediaGroup? {
        return getSubscriptionsTV()
    }

    private fun getSubscriptionsWeb(): MediaGroup? {
        val browseResult = mBrowseApi.getBrowseResult(BrowseApiHelper.getSubscriptionsQuery(AppClient.WEB))

        return RetrofitHelper.get(browseResult)?.let { BrowseMediaGroup(it, MediaGroupOptions.create(MediaGroup.TYPE_SUBSCRIPTIONS)) }
    }

    private fun getSubscriptionsTV(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_SUBSCRIPTIONS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))

        return RetrofitHelper.get(browseResult)?.let {
            // Prepare to move LIVE items to the top. Multiple results should be combined first.
            val (overrideItems, overrideKey) = continueIfNeededTV(it.getItems(), it.getContinuationToken(), options)

            BrowseMediaGroupTV(it, options, overrideItems = overrideItems, overrideKey = overrideKey)
        }
    }

    open fun getSubscribedChannels(): MediaGroup? {
        return getSubscribedChannelsTV() ?: getSubscribedChannelsWeb()
    }

    private fun getSubscribedChannelsWeb(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val guideResult = mBrowseApi.getGuideResult(PostDataHelper.createQueryWeb(""))

        return RetrofitHelper.get(guideResult)?.let { GuideMediaGroup(it, options) }
    }

    /**
     * The ids of the subscribed channels: the ones of the Channels section (see [getSubscribedChannelsTV])
     * @return null when they can't be read
     */
    open fun getSubscribedChannelIds(): List<String>? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))

        // A channel is listed again under each sorting
        return RetrofitHelper.get(browseResult)?.getTabs()?.mapNotNull { it?.getSubscribedChannelId() }?.distinct()
    }

    /**
     * The ids of the subscribed channels, the ones with new videos first (the dot of their tab, as the Channels section sorts them by
     * new content), each part in YouTube's order: its most relevant few, then by name
     * @return null when they can't be read
     */
    open fun getSubscribedChannelIdsByNewContent(): List<String>? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))
        val tabs = RetrofitHelper.get(browseResult)?.getTabs() ?: return null
        // A channel is listed again under each sorting: new content on either tab
        val withNewContent = tabs.filter { it.hasNewContent() }.mapNotNullTo(HashSet()) { it.getSubscribedChannelId() }

        // A stable sort
        return tabs.mapNotNull { it.getSubscribedChannelId() }.distinct().sortedByDescending { it in withNewContent }
    }

    /**
     * The newest shorts of the subscribed channels in one grid, newest first (see ChannelFeedService.getShortsFeed): YouTube's
     * Subscriptions has only its 15 latest shorts, on its first page (TV, 2026-12-16). The channels with new videos first (see
     * [getSubscribedChannelIdsByNewContent]): the ones read when there are more than the feed reads.
     * @return null when the channels can't be read, or none of their shorts
     */
    fun getSubscriptionsShorts(): MediaGroup? {
        return getSubscribedChannelIdsByNewContent()?.let { ChannelFeedService.getShortsFeed(it, MediaGroup.TYPE_SUBSCRIPTIONS) }
    }

    /**
     * The ids of the channels the account is a member of, as the TV app's left nav lists them (see [GuideResult.getMembershipChannelIds])
     * @return empty when it's a member of none, null when they can't be read
     */
    open fun getMembershipChannelIds(): List<String>? {
        val guideResult = mBrowseApi.getGuideResultTV(BrowseApiHelper.getGuideQuery(AppClient.TV))

        // Not the account's guide (e.g. sent without its sign-in), or none: it has no channels either, they aren't known
        return RetrofitHelper.get(guideResult)
            ?.takeIf { it.responseContext?.isLoggedIn() == true && !it.items.isNullOrEmpty() }
            ?.getMembershipChannelIds()
    }

    /**
     * The videos of the given channels among the Subscriptions, newest first: e.g. the ones with the bell on All (see NotificationStorage).
     * All of them at once, down to a depth as the channels may post rarely, or down to the ones read before.
     * @param knownVideoIds the newest videos of the Subscriptions when read before (see [ChannelSubscriptions.newestVideoIds])
     * @return null when the first page can't be read
     */
    fun getSubscriptions(channelIds: Set<String>, knownVideoIds: Collection<String> = emptyList()): ChannelSubscriptions? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_NOTIFICATIONS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))
        val firstPage = RetrofitHelper.get(browseResult) ?: return null
        val firstItems = firstPage.getItems()
        val firstKey = firstPage.getContinuationToken()
        val newestVideoIds = firstItems.orEmpty()
            .mapNotNull { if (it == null || it.isLive() || it.isUpcoming()) null else it.getVideoId() }.take(NEWEST_VIDEO_COUNT)

        if (knownVideoIds.isNotEmpty()) {
            readDownToKnownTV(firstItems, firstKey, knownVideoIds, channelIds, newestVideoIds, options)?.let { return it }
        }

        val pages = firstKey?.let {
            readPartsTV(it, channelIds, options) ?: readPagesTV(it, channelIds, options, CHANNEL_ITEMS_MAX_PAGES - 1)
        }

        return ChannelSubscriptions(firstItems.ofChannels(channelIds) + pages?.items.orEmpty(), newestVideoIds,
            isKnownReached = false, isComplete = pages?.isComplete ?: true)
    }

    /**
     * The ones newer than the known ones, read one page after another, as they're usually on the first ones
     * @return null when they aren't within [KNOWN_MAX_PAGES]
     */
    private fun readDownToKnownTV(firstItems: List<ItemWrapper?>?, firstKey: String?, knownVideoIds: Collection<String>,
                                  channelIds: Set<String>, newestVideoIds: List<String>, options: MediaGroupOptions): ChannelSubscriptions? {
        val channelItems = mutableListOf<ItemWrapper?>()
        var items = firstItems
        var key = firstKey
        var pages = 1

        while (true) {
            val knownIndex = items.orEmpty().indexOfFirst { it?.getVideoId() in knownVideoIds }

            if (knownIndex != -1) {
                channelItems.addAll(items.orEmpty().take(knownIndex).ofChannels(channelIds))
                return ChannelSubscriptions(channelItems, newestVideoIds, isKnownReached = true, isComplete = true)
            }

            channelItems.addAll(items.ofChannels(channelIds))

            if (key == null || pages >= KNOWN_MAX_PAGES) {
                return null
            }

            val continuationResult =
                mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, key))
            val continuation = RetrofitHelper.get(continuationResult)
                ?: return ChannelSubscriptions(channelItems, newestVideoIds, isKnownReached = false, isComplete = false)

            items = continuation.getItems()
            key = continuation.getContinuationToken()
            pages++
        }
    }

    /**
     * The pages after the first one down to [CHANNEL_ITEMS_MAX_AGE_S], in [CHANNEL_ITEMS_PARTS] parts of time read at once,
     * joined newest first. The continuation of each part is moved to its time (see SubscriptionsCursor).
     * The parts after one that stops short at its most pages are left out, so that none are missing between the ones joined.
     * @return null when the continuation isn't understood, or a moved one doesn't start at its time: to be read one page after another
     */
    private fun readPartsTV(key: String, channelIds: Set<String>, options: MediaGroupOptions): PagesRead? {
        val startTime = SubscriptionsCursor.getTime(key) ?: return null
        val times = (0..CHANNEL_ITEMS_PARTS).map { startTime - CHANNEL_ITEMS_MAX_AGE_S * it / CHANNEL_ITEMS_PARTS }
        val keys = (0 until CHANNEL_ITEMS_PARTS).map { if (it == 0) key else SubscriptionsCursor.withTime(key, times[it]) ?: return null }

        val parts = try {
            runBlocking {
                keys.mapIndexed { index, partKey ->
                    async(Dispatchers.IO) {
                        // The first part starts where the first page ends
                        readPagesTV(partKey, channelIds, options, CHANNEL_ITEMS_MAX_PAGES, if (index == 0) null else times[index], times[index + 1])
                    }
                }.awaitAll()
            }
        } catch (e: InterruptedException) {
            // Left: not complete, so not kept (see NotificationFeed)
            Thread.currentThread().interrupt()
            return PagesRead(emptyList(), isComplete = false, isEnded = false)
        }

        val readParts = parts.filterNotNull()

        if (readParts.size < parts.size) {
            return null
        }

        val shortPart = readParts.indexOfFirst { !it.isEnded }
        val joinedParts = if (shortPart == -1) readParts else readParts.take(shortPart + 1)

        return PagesRead(joinedParts.flatMap { it.items }, joinedParts.all { it.isComplete }, joinedParts.last().isEnded)
    }

    /**
     * The channels' ones on the pages from the given one on
     * @param startTime the time the first page has to start at, if any: one of a moved continuation
     * @param endTime the time to stop at, if any (see SubscriptionsCursor)
     * @return null when the first page doesn't start at [startTime]
     */
    private fun readPagesTV(key: String, channelIds: Set<String>, options: MediaGroupOptions, maxPages: Int,
                            startTime: Long? = null, endTime: Long? = null): PagesRead? {
        val channelItems = mutableListOf<ItemWrapper?>()
        var nextKey: String? = key
        var pages = 0

        while (nextKey != null && pages < maxPages) {
            val continuationResult =
                mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, nextKey))
            val continuation = RetrofitHelper.get(continuationResult) ?: return PagesRead(channelItems, isComplete = false, isEnded = false)

            channelItems.addAll(continuation.getItems().ofChannels(channelIds))
            nextKey = continuation.getContinuationToken()
            pages++

            val nextTime = nextKey?.let { SubscriptionsCursor.getTime(it) }

            // Newer than asked: the moved continuation was read from the top instead
            if (pages == 1 && startTime != null && nextTime != null && nextTime > startTime) {
                return null
            }

            if (endTime != null && (nextTime == null || nextTime <= endTime)) {
                return PagesRead(channelItems, isComplete = true, isEnded = true)
            }
        }

        return PagesRead(channelItems, isComplete = true, isEnded = nextKey == null)
    }

    /**
     * @param isComplete no page failed
     * @param isEnded down to the time asked, or the end of the Subscriptions: not stopped short at the most pages
     */
    private class PagesRead(val items: List<ItemWrapper?>, val isComplete: Boolean, val isEnded: Boolean)

    /**
     * The bell of a channel on the account, from its page: the index of its state among All, Personalized and None
     * @return null when it can't be read, e.g. the channel isn't subscribed
     */
    open fun getNotificationStateIndex(channelId: String): Int? {
        val browseResult = mBrowseApi.getChannelBellResultTV(BrowseApiHelper.getChannelQuery(AppClient.TV, channelId))

        return RetrofitHelper.get(browseResult)?.getNotificationPreference()?.getCurrentStateIndex()
    }

    private fun getSubscribedChannelsTV(sortByName: Boolean = false, withChannelIds: Boolean = false): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))

        return RetrofitHelper.get(browseResult)?.let { it.getTabs()?.let {
            ChannelListMediaGroup(it, options, if (sortByName) SORT_BY_NAME else SORT_DEFAULT, withChannelIds) } }
    }

    /**
     * The subscribed channels by name, each with its channel id (unlike [getSubscribedChannelsByName], whose cards open the
     * channel's tab of the Subscriptions)
     */
    open fun getSubscribedChannelsWithIds(): MediaGroup? {
        return getSubscribedChannelsTV(sortByName = true, withChannelIds = true) ?: getSubscribedChannelsByNameWeb()
    }

    open fun getSubscribedChannelsByName(): MediaGroup? {
        return getSubscribedChannelsTV(sortByName = true) ?: getSubscribedChannelsByNameWeb()
    }

    private fun getSubscribedChannelsByNameWeb(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val guideResult = mBrowseApi.getGuideResult(PostDataHelper.createQueryWeb(""))

        return RetrofitHelper.get(guideResult)?.let { GuideMediaGroup(it, options, SORT_BY_NAME) }
    }

    open fun getSubscribedChannelsByNewContent(): MediaGroup? {
        return getSubscribedChannelsByNewContentTV()
    }

    /**
     * The subscribed channels, the most relevant first, as YouTube's apps list them sorted Most relevant. The TV list has the first
     * few of those (7 so far), then all of them by name, and the TV token can't read any other list in that order (the web guide,
     * the web and mobile lists of channels refuse it: HTTP 400). The first few stay first, the others follow by how many of their
     * videos are in History, the ones watched most first (see WatchedChannelsCache), then the ones not watched, by name. A TV list
     * in YouTube's order all along, without the ones by name, is kept as it is.
     */
    open fun getSubscribedChannelsByRelevance(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))
        val tabs = RetrofitHelper.get(browseResult)?.getTabs() ?: return getSubscribedChannelsWeb()
        // Read only for a list with the channels by name, as History isn't used otherwise (see ChannelListMediaGroup)
        val watchedChannelIds = if (tabs.drop(1).any { it.isChannelListDivider() }) getWatchedChannelIds(options) else emptyList()

        return ChannelListMediaGroup(tabs, options, SORT_BY_RELEVANCE, watchedChannelIds = watchedChannelIds)
    }

    /**
     * The channels of the latest videos of History, one a video, the latest watched first: the ones kept for the account, with the
     * ones watched since on top (see WatchedChannelsCache). The ones kept when History can't be read.<br/>
     * History is newest first, a video listed again on each day it was watched: the ones watched since the kept ones were read are
     * on the pages before the first kept one, read down to it, [WATCHED_CHANNELS_MAX_PAGES] at most. Usually the first page alone.
     */
    private fun getWatchedChannelIds(options: MediaGroupOptions): List<String> {
        val kept = WatchedChannelsCache.get().orEmpty()

        try {
            val firstPage = RetrofitHelper.get(
                mBrowseApi.getBrowseResultTV(BrowseApiHelper.getMyHistoryQuery(options.clientTV))) ?: return kept.map { it.channelId }
            val keptIds = kept.mapTo(HashSet()) { it.videoId }
            val read = firstPage.getItems().toWatchedVideos().toMutableList()
            var key = firstPage.getContinuationToken()
            var pages = 1
            // A page that failed (e.g. the load was cancelled)
            var isComplete = true

            // None on the first page (e.g. History is paused): the next ones aren't read each time
            while (read.isNotEmpty() && read.last().videoId !in keptIds && key != null && pages < WATCHED_CHANNELS_MAX_PAGES) {
                val page = RetrofitHelper.get(
                    mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, key)))

                if (page == null) {
                    isComplete = false
                    break
                }

                // Read as the next pages of History are (see getHistoryRows)
                val lastShelf = page.getShelves()?.lastOrNull()

                read.addAll((page.getItems() ?: lastShelf?.getItems()).toWatchedVideos())
                key = page.getContinuationToken() ?: lastShelf?.getContinuationToken()
                pages++
            }

            // History lists a video again on each day it was watched: a kept one goes for each time it's on the pages read, the
            // latest first, and its older days stay
            val onPages = read.groupingBy { it.videoId }.eachCount().toMutableMap()
            val older = kept.filter { video ->
                val count = onPages[video.videoId] ?: 0

                if (count > 0) onPages[video.videoId] = count - 1

                count == 0
            }
            // All of History was read: the kept ones not on it were removed from it
            val videos = if (key == null) read else read + older

            // Kept, the ones between the pages read and the kept ones would be missing for good: they're read again next time
            if (isComplete) {
                WatchedChannelsCache.put(videos)
            }

            return videos.take(WatchedChannelsCache.MAX_VIDEOS).map { it.channelId }
        } finally {
            // Only the order needs it: a page that failed isn't the reason of anything else on this thread (see RxHelper.NULL_RESULT)
            RetrofitHelper.takeFailureReason()
        }
    }

    private fun List<ItemWrapper?>?.toWatchedVideos(): List<WatchedChannelsCache.Video> = orEmpty().mapNotNull {
        val videoId = it?.getVideoId()
        val channelId = it?.getChannelId()

        if (videoId != null && channelId != null) WatchedChannelsCache.Video(videoId, channelId) else null
    }

    private fun getSubscribedChannelsByNewContentTV(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))

        return RetrofitHelper.get(browseResult)?.let { it.getTabs()?.let { ChannelListMediaGroup(it, options, SORT_BY_NEW_CONTENT) } }
    }

    fun getShorts(): MediaGroup? {
        return getShortsTV() ?: getShortsWeb()
    }

    fun getShorts2(): MediaGroup? {
        return getShortsWeb()
    }

    private fun getShortsWeb(auth: Boolean = false): MediaGroup? {
        val firstResult = mBrowseApi.getReelResult(BrowseApiHelper.getReelQuery())

        return RetrofitHelper.get(firstResult, auth) ?.let { firstItem ->
            val result = continueShortsWeb(firstItem.getContinuationToken(), auth)
            result?.mediaItems?.add(0, ShortsMediaItem(null, firstItem))

            if (auth)
                getSubscribedShortsWeb()?.let { result?.mediaItems?.addAll(0, it) }

            return result
        }
    }

    private fun getShortsTV(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_SHORTS)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getSubscriptionsQuery(options.clientTV))

        return RetrofitHelper.get(browseResult)?.let {
            it.getShortItems()?.let { SubscribedShortsMediaGroup(it) }
        }
    }

    fun getMusic(): Pair<List<MediaGroup?>?, String?>? {
        return getBrowseRowsTV(BrowseApiHelper::getMusicQuery, MediaGroup.TYPE_MUSIC)
    }

    fun getLikedMusic(): MediaGroup? {
        return getLikedMusicTV() ?: getLikedMusicWeb()
    }

    fun getNews(): Pair<List<MediaGroup?>?, String?>? {
        return getBrowseRowsTV(BrowseApiHelper::getNewsQuery, MediaGroup.TYPE_NEWS)
    }

    fun getGaming(): Pair<List<MediaGroup?>?, String?>? {
        return getBrowseRowsTV(BrowseApiHelper::getGamingQuery, MediaGroup.TYPE_GAMING)
    }

    fun getHistory(): MediaGroup? {
        return getBrowseGridTV(BrowseApiHelper::getMyHistoryQuery, MediaGroup.TYPE_HISTORY)
    }

    /**
     * The videos of History without its shorts, as a grid: the row of videos of getHistoryRows on its own. Its next pages keep
     * leaving the shorts out (see MediaGroupOptions.part).
     */
    fun getHistoryVideos(): MediaGroup? {
        return getBrowseGridTV(BrowseApiHelper::getMyHistoryQuery, MediaGroup.TYPE_HISTORY, part = FeedPart.VIDEOS)
    }

    /**
     * History as two rows, like My videos: its videos, then its shorts. Both are made of the same pages of the history, in its
     * order, and each one keeps its kind on its next pages (see MediaGroupOptions.part).<br/>
     * The next pages are read while a row has no card, HISTORY_ROWS_MAX_PAGES at most, so the rows are shown together rather than
     * one popping in under the other: a row without one by then is left out.<br/>
     * The shorts are the kept ones when they're still those of History (see HistoryShortsCache): only the row of videos reads pages then.
     */
    fun getHistoryRows(): List<MediaGroup>? {
        val videosOptions = MediaGroupOptions.create(MediaGroup.TYPE_HISTORY, FeedPart.VIDEOS)
        val shortsOptions = MediaGroupOptions.create(MediaGroup.TYPE_HISTORY, FeedPart.SHORTS)
        val firstPage = RetrofitHelper.get(
            mBrowseApi.getBrowseResultTV(BrowseApiHelper.getMyHistoryQuery(videosOptions.clientTV))) ?: return null

        var items: List<ItemWrapper?>? = firstPage.getItems()
        var key: String? = firstPage.getContinuationToken()
        var pageCount = 1
        val pageIds = items.orEmpty().mapNotNull { it?.getVideoId() }
        val kept = HistoryShortsCache.get()
        val keptShorts = kept?.let { getKeptHistoryShorts(it, firstPage, shortsOptions) }

        // The row of the pages read, continued from the page after them
        fun row(options: MediaGroupOptions) =
            BrowseMediaGroupTV(firstPage, options, overrideItems = items, overrideKey = key, isLiveFirst = false)

        // False when there's no next page, or it isn't read (e.g. the load is cancelled)
        fun readNextPage(): Boolean {
            val nextKey = key ?: return false
            val page = RetrofitHelper.get(
                mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(videosOptions.clientTV, nextKey))) ?: return false
            // Read as the next pages of the rows are (see WatchNexContinuationMediaGroup of continueGroupTV)
            val lastShelf = page.getShelves()?.lastOrNull()

            items = (items ?: emptyList()) + (page.getItems() ?: lastShelf?.getItems() ?: emptyList())
            key = page.getContinuationToken() ?: lastShelf?.getContinuationToken()
            pageCount++

            return true
        }

        // The kept shorts, continued from the page after them, or the ones of the pages read
        fun shortsRow() = if (keptShorts != null)
            BrowseMediaGroupTV(firstPage, shortsOptions, overrideItems = keptShorts, overrideKey = kept?.nextKey, isLiveFirst = false)
        else row(shortsOptions)

        var videos = row(videosOptions)
        var shorts = shortsRow()

        while ((videos.isEmpty || (shorts.isEmpty && keptShorts == null)) && pageCount < HISTORY_ROWS_MAX_PAGES && readNextPage()) {
            videos = row(videosOptions)
            shorts = shortsRow()
        }

        HistoryShortsCache.put(HistoryShortsCache.Entry(shorts.getKeptItemWrappers(), shorts.nextPageKey, pageIds))

        return listOf(videos, shorts).filter { !it.isEmpty }
    }

    /**
     * The shorts of History, as a grid: the row of shorts of getHistoryRows on its own. The kept shorts when they're still those of
     * History (see HistoryShortsCache), else the shorts of its first page, continued with the shorts of the next pages (see
     * MediaGroupOptions.part). The pages read are kept for the next time as getHistoryRows keeps them.
     */
    fun getHistoryShorts(): MediaGroup? {
        val shortsOptions = MediaGroupOptions.create(MediaGroup.TYPE_HISTORY, FeedPart.SHORTS)
        val firstPage = RetrofitHelper.get(
            mBrowseApi.getBrowseResultTV(BrowseApiHelper.getMyHistoryQuery(shortsOptions.clientTV))) ?: return null
        val pageIds = firstPage.getItems().orEmpty().mapNotNull { it?.getVideoId() }
        val kept = HistoryShortsCache.get()
        val keptShorts = kept?.let { getKeptHistoryShorts(it, firstPage, shortsOptions) }

        val shorts = if (keptShorts != null)
            BrowseMediaGroupTV(firstPage, shortsOptions, overrideItems = keptShorts, overrideKey = kept?.nextKey, isLiveFirst = false)
        else BrowseMediaGroupTV(firstPage, shortsOptions, isLiveFirst = false)

        HistoryShortsCache.put(HistoryShortsCache.Entry(shorts.getKeptItemWrappers(), shorts.nextPageKey, pageIds))

        return shorts
    }

    /**
     * The kept shorts of History with the ones of its first page watched since on top, a short watched again moving up. Null when more
     * than a page was watched since: the last video of the page wasn't on the page they were checked with, so shorts watched since can
     * be on the next pages.<br/>
     * The videos at the bottom of the page that keep the order they had on that page weren't watched since. The ones above them were.
     */
    private fun getKeptHistoryShorts(kept: HistoryShortsCache.Entry, firstPage: BrowseResultTV, shortsOptions: MediaGroupOptions): List<ItemWrapper?>? {
        val page = firstPage.getItems().orEmpty().filter { it?.getVideoId() != null }
        val keptIndexById = kept.pageIds.withIndex().associate { it.value to it.index }
        var watchedCount = page.size
        var keptIndex = Int.MAX_VALUE

        while (watchedCount > 0) {
            val index = page[watchedCount - 1]?.getVideoId()?.let { keptIndexById[it] } ?: break

            if (index >= keptIndex) {
                break
            }

            keptIndex = index
            watchedCount--
        }

        if (watchedCount == page.size) {
            return null
        }

        val watchedShorts = BrowseMediaGroupTV(firstPage, shortsOptions, overrideItems = page.subList(0, watchedCount), isLiveFirst = false)
            .getKeptItemWrappers()
        val watchedIds = watchedShorts.mapNotNull { it.getVideoId() }.toSet()
        val shorts = watchedShorts + kept.shorts.filter { short -> short?.getVideoId().let { it == null || it !in watchedIds } }

        return shorts.takeIf { it.size <= HistoryShortsCache.MAX_SHORTS }
    }

    /**
     * The playlist opened as a channel, like [getWatchLaterVideoIds]
     */
    fun getWatchLater(): MediaGroup? {
        return getWatchLater(FeedPart.ALL)
    }

    /**
     * The videos of Watch later without its shorts, as a grid: each page without the shorts, its next pages too (see
     * MediaGroupOptions.part)
     */
    fun getWatchLaterVideos(): MediaGroup? {
        return getWatchLater(FeedPart.VIDEOS)
    }

    /**
     * The shorts of Watch later, as a grid: each page with its shorts only, its next pages too
     */
    fun getWatchLaterShorts(): MediaGroup? {
        return getWatchLater(FeedPart.SHORTS)
    }

    private fun getWatchLater(part: FeedPart): MediaGroup? {
        return getBrowseGridTV({ BrowseApiHelper.getChannelQuery(it, BrowseApiHelper.WATCH_LATER_CHANNEL_ID) }, MediaGroup.TYPE_WATCH_LATER,
            part = part)?.also { probeWatchLaterShorts(it) }
    }

    /**
     * A page of Watch later's grid of videos or of shorts: its shorts that its tiles don't mark go to the grid of shorts (see
     * ShortsProbe). Not History's grids: their shorts come marked.
     */
    private fun probeWatchLaterShorts(group: MediaGroup) {
        if (group.type == MediaGroup.TYPE_WATCH_LATER) {
            (group as? BaseMediaGroup)?.probeShorts()
        }
    }

    private fun getLikedMusicWeb(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_MUSIC)
        val result = mBrowseApi.getBrowseResult(BrowseApiHelper.getLikedMusicQuery(AppClient.WEB))

        return RetrofitHelper.get(result)?.let { BrowseMediaGroup(it, options) }
    }

    private fun getLikedMusicTV(): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_MUSIC)
        val result = mBrowseApi.getContinuationResultTV(BrowseApiHelper.getLikedMusicContinuation(options.clientTV))

        return RetrofitHelper.get(result)?.let { WatchNexContinuationMediaGroup(it, options) }
    }

    fun getNewMusicAlbums(): MediaGroup? {
        val result = mBrowseApi.getBrowseResult(BrowseApiHelper.getNewMusicAlbumsQuery())

        return RetrofitHelper.get(result, false)?.let { BrowseMediaGroup(it, MediaGroupOptions.create(MediaGroup.TYPE_MUSIC)) }
    }

    fun getNewMusicVideos(): MediaGroup? {
        val result = mBrowseApi.getBrowseResult(BrowseApiHelper.getNewMusicVideosQuery())

        return RetrofitHelper.get(result, false)?.let { BrowseMediaGroup(it, MediaGroupOptions.create(MediaGroup.TYPE_MUSIC)) }
    }

    /**
     * The Playlists section: Watch later and Liked videos on top, then by title, so that they don't move around
     */
    open fun getMyPlaylists(): MediaGroup? {
        return getMyPlaylistsTV(playlistsByTitle = true)
    }

    /**
     * The Playlists section as YouTube gives it, the latest edited first
     */
    open fun getMyPlaylistsByLastEdited(): MediaGroup? {
        return getMyPlaylistsTV(playlistsByTitle = false)
    }

    private fun getMyPlaylistsTV(playlistsByTitle: Boolean): MediaGroup? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_USER_PLAYLISTS, playlistsByTitle = playlistsByTitle)
        val result = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getMyPlaylistQuery(options.clientTV))

        return RetrofitHelper.get(result)?.let {
            BrowseMediaGroupTV(it, options)
        }

        //return RetrofitHelper.get(result)?.let {
        //    if (it.getItems()?.firstOrNull { it?.getPlaylistId().equals(BrowseApiHelper.WATCH_LATER_PLAYLIST) } != null) {
        //        BrowseMediaGroupTV(it, options)
        //    } else { // No Watch Later (moved to the dedicated subsection)
        //        val library = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getMyLibraryQuery(options.clientTV))
        //
        //        val outer = it
        //
        //        RetrofitHelper.get(library)?.let {
        //            val watchLater = it.getItems()?.getOrNull(1) // Watch Later subsection
        //            BrowseMediaGroupTV(outer, options, watchLater?.let { outer.getItems()?.toMutableList()?.apply { add(0, it) } })
        //        }
        //    }
        //}
    }

    /**
     * The ids of every video in the signed-in account's Watch later (see [getPlaylistVideoIds])
     */
    fun getWatchLaterVideoIds(): List<String>? {
        return getPlaylistVideoIds(BrowseApiHelper.WATCH_LATER_CHANNEL_ID)
    }

    /**
     * The ids of every video in a playlist, page after page. Nothing is filtered out (e.g. shorts or watched videos).
     * @param channelId the playlist opened as a channel ("VL" + the playlist id)
     * @return null when a page failed, so a partial list is never taken for the whole
     */
    fun getPlaylistVideoIds(channelId: String): List<String>? {
        return getPlaylistItems(channelId)?.mapNotNull { it.videoId }
    }

    /**
     * The first page of a playlist, unfiltered, continued as any grid. Of the TV client alone: the page of the web one, signed out, has
     * no videos of a private playlist, which would look like an empty one.
     * @param playlistId the playlist's id, not "VL" + it
     * @return empty when the playlist has no videos, null when it can't be read. YouTube answers 404 for a playlist it doesn't know, and
     * for Watch later signed out (2026-12-28).
     */
    open fun getPlaylist(playlistId: String): MediaGroup? {
        return getBrowseGridTV({ BrowseApiHelper.getChannelQuery(it, "VL$playlistId") }, MediaGroup.TYPE_UNDEFINED)
    }

    /**
     * Every video of a playlist in one group, for a search inside it (see ContentService.getPlaylistVideosObserve)
     * @param playlistId the playlist's id, not "VL" + it
     * @return null when a page failed, as [getPlaylistItems]
     */
    open fun getPlaylistVideos(playlistId: String): MediaGroup? {
        return getPlaylistItems("VL$playlistId")?.let { items ->
            // Marked as the grids mark them, with the guess for the tiles of the client they're read with (see BaseMediaGroup)
            val isLegacyUI = MediaGroupOptions.create(MediaGroup.TYPE_UNDEFINED).enableLegacyUI
            items.forEach { if (it is BaseMediaItem && YouTubeHelper.isShort(it, isLegacyUI)) it.setShorts(true) }
            // A search tells the shorts from the videos as the grids of the playlist do (see probeWatchLaterShorts and
            // ContentService.markShortsObserve): only a playlist with the Videos/Shorts toggle is searched
            ShortsProbe.markShorts(items, isLegacyUI)
            YouTubeMediaGroup(MediaGroup.TYPE_CHANNEL_UPLOADS).apply { mediaItems = items }
        }
    }

    /**
     * Every video in a playlist with its title, channel and thumbnail, page after page. Nothing is filtered out, as in [getPlaylistVideoIds].
     * @param channelId the playlist opened as a channel ("VL" + the playlist id)
     * @return null when a page failed, so a partial list is never taken for the whole
     */
    fun getPlaylistItems(channelId: String): List<MediaItem>? {
        val startTimeMs = System.currentTimeMillis()
        val options = MediaGroupOptions.create(MediaGroup.TYPE_UNDEFINED)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getChannelQuery(options.clientTV, channelId))
        val firstPage = RetrofitHelper.get(browseResult) ?: return null
        val result = mutableListOf<MediaItem>()

        firstPage.getItems()?.forEach { addPlaylistItem(result, it) }
        val nextKey = firstPage.getContinuationToken() ?: return result

        val pagesAtOnce = readPlaylistPagesAtOnce(nextKey, firstPage.getItems()?.size ?: 0, options)
        val pages = if (pagesAtOnce != null) pagesAtOnce.items else readPlaylistPagesInOrder(nextKey, options)

        Log.d(TAG, "Playlist %s: %s videos in %s ms, %s", channelId, pages?.let { result.size + it.size },
            System.currentTimeMillis() - startTimeMs, if (pagesAtOnce != null) "${pagesAtOnce.pageCount} pages at once" else "one page after another")

        return pages?.let { result + it }
    }

    /**
     * The pages after the first one, one after another
     * @return null when a page failed
     */
    private fun readPlaylistPagesInOrder(key: String, options: MediaGroupOptions): List<MediaItem>? {
        val result = mutableListOf<MediaItem>()
        var nextKey: String? = key

        // The cap stops a key that never ends
        for (i in 0 until PLAYLIST_MAX_PAGES) {
            if (nextKey == null)
                return result

            val continuation = mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, nextKey))
            val page = RetrofitHelper.get(continuation) ?: return null

            page.getItems()?.forEach { addPlaylistItem(result, it) }
            nextKey = page.getContinuationToken()
        }

        return result
    }

    /**
     * A page of a playlist read on its own (see [readPlaylistPagesAtOnce])
     * @param start the entry it starts at, counted from 0 (the hidden ones too, e.g. a deleted video)
     * @param size its cards, the ones without a video too
     * @param end the entry the next page starts at, null for the last page
     */
    private class PlaylistPage(val start: Int, val items: List<MediaItem>, val size: Int, val end: Int?, val isUnderstood: Boolean = true) {
        companion object {
            // Its continuation, or the next one, isn't understood (see PlaylistCursor)
            val NOT_UNDERSTOOD = PlaylistPage(0, emptyList(), 0, null, isUnderstood = false)
        }
    }

    /**
     * @param items the videos of the pages after the first one, or null when the thread was interrupted
     * @param pageCount the pages read, the ones past the last one too
     */
    private class PlaylistPagesRead(val items: List<MediaItem>?, val pageCount: Int)

    /**
     * The pages after the first one, [PLAYLIST_PAGES_AT_ONCE] at a time, rather than each after the one before (about 0.25 s a page).
     * The continuation of each one is the first one moved to its position (see PlaylistCursor), [pageSize] entries past the one before:
     * a page shows that many cards, from the entries it doesn't skip (e.g. a deleted video), so it starts by the next one's start at
     * the latest. The ones read past the last page are left out.
     * @param pageSize the cards of the first page
     * @return null when a page failed, a continuation isn't understood, a moved one doesn't start at its position (see [readPlaylistPage]),
     * or the pages are shorter than the first one (see [joinPlaylistPages]): to be read one page after another
     */
    private fun readPlaylistPagesAtOnce(key: String, pageSize: Int, options: MediaGroupOptions): PlaylistPagesRead? {
        val firstStart = PlaylistCursor.getPosition(key) ?: return null

        if (pageSize <= 0) {
            return null
        }

        val pages = ConcurrentHashMap<Int, PlaylistPage>()
        // The first page without a next one, the first one that failed, and the first one not understood, once they're read.
        // Only the ones up to the last page count: the ones past it are read while it's not known yet.
        val lastPage = AtomicInteger(PLAYLIST_MAX_PAGES)
        val failedPage = AtomicInteger(Int.MAX_VALUE)
        val notUnderstoodPage = AtomicInteger(Int.MAX_VALUE)
        val stopPage = { minOf(lastPage.get(), failedPage.get(), notUnderstoodPage.get()) }
        var pageCount = 0

        try {
            // Returns once each page launched is read
            runBlocking {
                val semaphore = Semaphore(PLAYLIST_PAGES_AT_ONCE)

                // The next page as soon as one is read, until the last one is known
                while (pageCount < stopPage()) {
                    semaphore.acquire()

                    if (pageCount >= stopPage()) {
                        semaphore.release()
                        break
                    }

                    val number = ++pageCount

                    launch(Dispatchers.IO) {
                        try {
                            val page = readPlaylistPage(key, firstStart + (number - 1) * pageSize, number, options)

                            when {
                                page == null -> failedPage.accumulateAndGet(number) { first, read -> minOf(first, read) }
                                !page.isUnderstood -> notUnderstoodPage.accumulateAndGet(number) { first, read -> minOf(first, read) }
                                else -> {
                                    pages[number] = page

                                    if (page.end == null) {
                                        lastPage.accumulateAndGet(number) { last, read -> minOf(last, read) }
                                    }

                                    // Shorter pages than the first one: stopped at once rather than once all are read (see joinPlaylistPages)
                                    if (!isJoined(pages[number - 1], page) || !isJoined(page, pages[number + 1])) {
                                        notUnderstoodPage.accumulateAndGet(number) { first, read -> minOf(first, read) }
                                    }
                                }
                            }
                        } finally {
                            semaphore.release()
                        }
                    }
                }
            }
        } catch (e: InterruptedException) {
            // Left: not read, no playlist
            Thread.currentThread().interrupt()
            return PlaylistPagesRead(null, pageCount)
        }

        if (notUnderstoodPage.get() <= lastPage.get()) {
            Log.d(TAG, "Playlist pages at once: the continuation of page %s isn't understood", notUnderstoodPage.get())
            return null
        }

        // Read again one page after another, as before: several requests at once mustn't fail a playlist that can be read
        if (failedPage.get() <= lastPage.get()) {
            Log.d(TAG, "Playlist pages at once: page %s failed", failedPage.get())
            return null
        }

        val items = joinPlaylistPages(pages, lastPage.get()) ?: return null

        return PlaylistPagesRead(items, pageCount)
    }

    /**
     * The first page is the continuation as YouTube wrote it, the others it moved to their position
     * @param number of the page, the first after the first one being 1
     * @return null when it failed twice
     */
    private fun readPlaylistPage(key: String, start: Int, number: Int, options: MediaGroupOptions): PlaylistPage? {
        val pageKey = if (number == 1) key else PlaylistCursor.withPosition(key, start, number) ?: return PlaylistPage.NOT_UNDERSTOOD

        // A request of the several at once failing doesn't fail the playlist at once
        repeat(2) {
            val continuation = mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, pageKey))
            // A network error (e.g. a timeout) is thrown rather than null (see RetrofitHelper.getResponse)
            val page = try {
                RetrofitHelper.get(continuation)
            } catch (e: IllegalStateException) {
                Log.d(TAG, "Playlist pages at once: page %s: %s", number, e.message)
                null
            } ?: return@repeat
            val items = mutableListOf<MediaItem>()

            page.getItems()?.forEach { addPlaylistItem(items, it) }
            val end = page.getContinuationToken()?.let { PlaylistCursor.getPosition(it) ?: return PlaylistPage.NOT_UNDERSTOOD }
            val size = page.getItems()?.size ?: 0

            // Its cards are of the entries from its start on. One that YouTube read from elsewhere (e.g. as the first one) ends before:
            // known at once rather than once every page is read, as none would be the last one.
            if (end != null && end < start + size) {
                Log.d(TAG, "Playlist pages at once: page %s doesn't start at %s", number, start)
                return PlaylistPage.NOT_UNDERSTOOD
            }

            return PlaylistPage(start, items, size, end)
        }

        return null
    }

    /**
     * The page ends where the next one starts or past it, or one of them isn't read yet
     */
    private fun isJoined(page: PlaylistPage?, next: PlaylistPage?): Boolean {
        val end = page?.end ?: return true // the last page or not read

        return next == null || end >= next.start
    }

    /**
     * The pages in their order, each video once: a page that skipped entries ends past the next one's start, and the videos of those
     * entries end it and start the next one
     * @return null when a page ends before the next one starts (pages shorter than the first one)
     */
    private fun joinPlaylistPages(pages: Map<Int, PlaylistPage>, lastPage: Int): List<MediaItem>? {
        val result = mutableListOf<MediaItem>()
        var previous: PlaylistPage? = null

        for (number in 1..lastPage) {
            val page = pages[number] ?: return null
            var shared = 0

            if (previous != null) {
                // Only the last page has none
                val previousEnd = previous.end ?: return null

                if (previousEnd < page.start) {
                    Log.d(TAG, "Playlist pages at once: page %s ends at %s, before %s", number - 1, previousEnd, page.start)
                    return null
                }

                shared = countSharedItems(previous.items, page.items, previousEnd - page.start)
            }

            result.addAll(page.items.subList(shared, page.items.size))
            previous = page
        }

        return result
    }

    /**
     * The videos the page before ends with that the page starts with
     * @param maxCount the entries both pages have: their videos, the hidden ones aside
     */
    private fun countSharedItems(previous: List<MediaItem>, items: List<MediaItem>, maxCount: Int): Int {
        for (count in minOf(maxCount, previous.size, items.size) downTo 1) {
            if ((0 until count).all { previous[previous.size - count + it].videoId == items[it].videoId }) {
                return count
            }
        }

        return 0
    }

    private fun addPlaylistItem(result: MutableList<MediaItem>, item: ItemWrapper?) {
        if (item?.getVideoId() != null) {
            result.add(WrapperMediaItem(item))
        }
    }

    private fun continueShortsWeb(continuationKey: String?, auth: Boolean = false): MediaGroup? {
        if (continuationKey == null) {
            return null
        }

        val continuation = mBrowseApi?.getReelContinuationResult(BrowseApiHelper.getReelContinuationQuery(AppClient.WEB, continuationKey))

        return RetrofitHelper.get(continuation, auth)?.let {
            val result = mutableListOf<MediaItem?>()

            it.getItems()?.forEach {
                if (it?.videoId != null && it.params != null) {
                    val details = mBrowseApi?.getReelResult(BrowseApiHelper.getReelDetailsQuery(AppClient.WEB, it.videoId, it.params))

                    RetrofitHelper.get(details, auth)?.let {
                            info -> result.add(ShortsMediaItem(it, info))
                    }
                }
            }

            ShortsMediaGroup(result, it.getContinuationToken(), MediaGroupOptions.create(MediaGroup.TYPE_SHORTS))
        }
    }

    open fun getChannelAsGrid(channelId: String?): MediaGroup? {
        return getChannelVideosTV(channelId) ?: getChannelVideosWeb(channelId)
    }

    private fun getChannelVideosTV(channelId: String?): MediaGroup? {
        if (channelId == null) {
            return null
        }

        val rows = getBrowseRowsTV({ BrowseApiHelper.getChannelVideosQuery(it, channelId) }, MediaGroup.TYPE_CHANNEL_UPLOADS)?.first
        val firstRow = rows?.firstOrNull()
        return firstRow?.let { if (it.nextPageKey != null) it else
            MergedMediaGroup(MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS), rows.getOrNull(1), it)
        }
    }

    private fun getChannelVideosWeb(channelId: String?, auth: Boolean = false): MediaGroup? {
        if (channelId == null) {
            return null
        }

        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val videos = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelVideosQuery(AppClient.WEB, channelId))
        val live = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelLiveQuery(AppClient.WEB, channelId))

        RetrofitHelper.get(videos, auth)?.let { return BrowseMediaGroup(it, options, RetrofitHelper.get(live)) }

        RetrofitHelper.get(live, auth)?.let { return LiveMediaGroup(it, options) }

        return null
    }

    /**
     * A page of the channel's videos (15 on TV), newest first, without its shorts and live streams.
     * Unlike its page (see [getChannelAsGrid]), which the TV client opens on its Home whatever tab is asked for.
     * @return empty when the channel has none, null when they can't be read
     */
    fun getChannelVideos(channelId: String): List<ItemWrapper?>? {
        return getChannelPlaylistTV(channelId, VIDEOS_PLAYLIST_PREFIX)
    }

    /**
     * A page of the channel's live streams (15 on TV), newest first: on air, upcoming and ended
     * @return empty when the channel has none, null when they can't be read
     */
    fun getChannelLiveStreams(channelId: String): List<ItemWrapper?>? {
        return getChannelPlaylistTV(channelId, LIVE_PLAYLIST_PREFIX)
    }

    /**
     * A page of the channel's shorts (15 on TV), newest first: its playlist of shorts. Their tiles open the short as a reel, which
     * marks them (see TileItem.isShorts), the legacy UI's too (2026-12-16).
     * @return empty when the channel has none, null when they can't be read
     */
    fun getChannelShorts(channelId: String): List<ItemWrapper?>? {
        return getChannelPlaylistTV(channelId, SHORTS_PLAYLIST_PREFIX)
    }

    /**
     * The shorts of the item's channel, newest first, a page at a time: its playlist of shorts (see [getChannelShorts]), as a grid of
     * shorts, none hidden for being one (see MediaGroupOptions.create). A card of the Channels section opens the channel's tab of the
     * Subscriptions and has no channel id: its tab has it (see TabMediaItem.subscribedChannelId).
     * @return empty when the channel has none, null when they can't be read or the item isn't a channel's
     */
    fun getChannelShortsAsGrid(item: MediaItem?): MediaGroup? {
        val channelId = item?.channelId ?: (item as? TabMediaItem)?.subscribedChannelId

        if (channelId == null || !channelId.startsWith(CHANNEL_ID_PREFIX)) {
            return null
        }

        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS, FeedPart.SHORTS)
        val playlistId = "VL" + SHORTS_PLAYLIST_PREFIX + channelId.removePrefix(CHANNEL_ID_PREFIX)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getChannelQuery(options.clientTV, playlistId))

        val response = try {
            RetrofitHelper.getAuthResponse(browseResult, true)
        } catch (e: IllegalStateException) { // network error
            return null
        }

        // YouTube doesn't know the playlist: the channel has no shorts
        if (response?.code() == 404) {
            return YouTubeMediaGroup(MediaGroup.TYPE_CHANNEL_UPLOADS).apply { mediaItems = emptyList() }
        }

        return response?.body()?.let { BrowseMediaGroupTV(it, options) }
    }

    /**
     * The first page of one of the channel's playlists: the prefix + the channel id without "UC"
     * @return empty when the channel doesn't have it (YouTube doesn't know the playlist), null when it can't be read
     */
    private fun getChannelPlaylistTV(channelId: String, prefix: String): List<ItemWrapper?>? {
        if (!channelId.startsWith(CHANNEL_ID_PREFIX)) {
            return null
        }

        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val playlistId = "VL" + prefix + channelId.removePrefix(CHANNEL_ID_PREFIX)
        val browseResult = mBrowseApi.getBrowseResultTV(BrowseApiHelper.getChannelQuery(options.clientTV, playlistId))

        val response = try {
            RetrofitHelper.getAuthResponse(browseResult, true)
        } catch (e: IllegalStateException) { // network error
            return null
        }

        if (response?.code() == 404) {
            return emptyList()
        }

        return response?.body()?.let { it.getItems().orEmpty() }
    }

    fun getChannelAsGridOld(channelId: String?): MediaGroup? {
        if (channelId == null) {
            return null
        }

        val videos = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelVideosQuery(AppClient.WEB, channelId))

        return RetrofitHelper.get(videos)?.let { BrowseMediaGroup(it, MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)) }
    }

    fun getChannelLive(channelId: String?): MediaGroup? {
        if (channelId == null) {
            return null
        }

        val live = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelLiveQuery(AppClient.WEB, channelId))

        return RetrofitHelper.get(live)?.let { LiveMediaGroup(it, MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)) }
    }

    fun getChannelSearch(channelId: String?, query: String?): MediaGroup? {
        return getChannelSearchWeb(channelId, query)
    }

    private fun getChannelSearchWeb(channelId: String?, query: String?, auth: Boolean = false): MediaGroup? {
        if (channelId == null || query == null) {
            return null
        }

        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val search = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelSearchQuery(AppClient.WEB, channelId, query))

        return RetrofitHelper.get(search, auth)?.let { BrowseMediaGroup(it, options) }
    }

    /**
     * Latest, Popular, Oldest
     */
    fun getChannelSortingOptions(channelId: String?): List<MediaGroup?>? {
        return getChannelSortingOptionsWeb(channelId)
    }

    /**
     * Latest, Popular, Oldest
     */
    private fun getChannelSortingOptionsWeb(channelId: String?, auth: Boolean = false): List<MediaGroup?>? {
        if (channelId == null) {
            return null
        }

        val options = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val videos = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelVideosQuery(AppClient.WEB, channelId))

        return RetrofitHelper.get(videos, auth)?.let {
            it.getChips()?.mapNotNull { if (it != null) ChipMediaGroup(it, options) else null }
        }
    }

    open fun getChannel(channelId: String?, params: String?): Pair<List<MediaGroup?>?, String?>? {
        return getChannelTV(channelId, params) ?: getChannelWeb(channelId)?.let { Pair(it, null) }
    }

    private fun getChannelWeb(channelId: String?, auth: Boolean = false): List<MediaGroup?>? {
        if (channelId == null) {
            return null
        }

        val channelOptions = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL)
        val uploadOptions = MediaGroupOptions.create(MediaGroup.TYPE_CHANNEL_UPLOADS)
        val result = mutableListOf<MediaGroup>()

        val homeResult = getBrowseRedirect(channelId) {
            val home = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelHomeQuery(AppClient.WEB, it))
            RetrofitHelper.get(home, auth)
        }

        var shortTab: MediaGroup? = null

        homeResult?.let { it.getTabs()?.drop(1)?.forEach { // skip first tab - Home (repeats Videos)
            if (it?.title?.contains("Shorts") == true) { // move Shorts tab lower
                shortTab = TabMediaGroup(it, channelOptions)
                return@forEach
            }
            val title = it?.getTitle()
            if (title != null && result.firstOrNull { it.title == title } == null) // only unique rows
                result.add(TabMediaGroup(it, channelOptions)) } }

        shortTab?.let { result.add(it) } // move Shorts tab lower

        homeResult?.let { it.getNestedShelves()?.forEach {
            val title = it?.getTitle()
            if (it != null && result.firstOrNull { it.title == title } == null) // only unique rows
                result.add(ItemSectionMediaGroup(it, if (title == null) uploadOptions else channelOptions)) } } // playlists don't have a title

        if (result.isEmpty()) {
            val playlist = mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelQuery(AppClient.WEB, channelId))
            RetrofitHelper.get(playlist, auth)?.let {
                if (it.getTitle() != null) result.add(BrowseMediaGroup(it, uploadOptions))
            }
        }

        //if (result.isEmpty()) {
        //    getChannelResult(AppClient.WEB_REMIX, channelId)?.let {
        //        if (it.getTitle() != null) result.add(BrowseMediaGroup(it, MediaGroupOptions.createOptions(MediaGroup.TYPE_CHANNEL_UPLOADS)))
        //    }
        //}

        return result.ifEmpty { null }
    }

    private fun getChannelTV(channelId: String?, params: String?): Pair<List<MediaGroup?>?, String?>? {
        if (channelId == null) {
            return null
        }

        return getBrowseRowsTV({ BrowseApiHelper.getChannelQuery(it, channelId, params) }, MediaGroup.TYPE_CHANNEL, MediaGroup.TYPE_CHANNEL_UPLOADS)
    }

    /**
     * A special type of a channel that could be found inside Music section (see Liked row More button)
     */
    fun getGridChannel(channelId: String, params: String? = null): MediaGroup? {
        return getBrowseGridTV({ BrowseApiHelper.getChannelQuery(it, channelId, params) }, MediaGroup.TYPE_CHANNEL_UPLOADS)
    }

    open fun getGroup(reloadPageKey: String, type: Int, title: String?): MediaGroup? {
        return continueGroupTV(EmptyMediaGroup(reloadPageKey, type, title), true)
    }

    fun continueGroup(group: MediaGroup?): MediaGroup? {
        return when (group) {
            is ShortsMediaGroup -> continueShortsWeb(group.nextPageKey)
            is ShelfSectionMediaGroup -> continueGroupTV(group)
            is BrowseMediaGroupTV, is MergedMediaGroup -> continueGroupTV(group)
            is WatchNexContinuationMediaGroup -> continueGroupTV(group)
            else -> continueGroupWeb(group)?.firstOrNull()
        }
    }

    fun continueEmptyGroup(group: MediaGroup?): List<MediaGroup?>? {
        if (group?.nextPageKey != null) {
            return continueGroupTV(group)?.let { listOf(it) } ?: continueGroupWeb(group)
        } else if (group?.channelId != null) {
            return continueTabWeb(group)?.let { listOf(it) }
        }

        return null
    }

    fun continueSectionList(nextPageKey: String?, groupType: Int): Pair<List<MediaGroup?>?, String?>? {
        return continueSectionListTV(nextPageKey, groupType)
    }

    private fun continueSectionListTV(nextPageKey: String?, groupType: Int): Pair<List<MediaGroup?>?, String?>? {
        if (nextPageKey == null) {
            return null
        }

        val options = MediaGroupOptions.create(groupType)
        val continuationResult =
            mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, nextPageKey))

        return RetrofitHelper.get(continuationResult)?.let {
            val result = mutableListOf<MediaGroup?>()
            it.getShelves()?.forEach { if (it != null) addOrMerge(result, ShelfSectionMediaGroup(it, options)) }
            Pair(result, it.getContinuationToken())
        }
    }

    private fun continueTabWeb(group: MediaGroup?, auth: Boolean = false): MediaGroup? {
        if (group?.channelId == null) {
            return null
        }

        val options = MediaGroupOptions.create(group.type)
        val browseResult =
            mBrowseApi.getBrowseResult(BrowseApiHelper.getChannelQuery(AppClient.WEB, group.channelId, group.params))

        return RetrofitHelper.get(browseResult, auth)?.let { BrowseMediaGroup(it, options).apply { title = group.title } }
    }

    /**
     * NOTE: Can continue Chip or Group
     */
    private fun continueGroupWeb(group: MediaGroup?, auth: Boolean = false): List<MediaGroup?>? {
        if (group?.nextPageKey == null) {
            return null
        }

        val options = MediaGroupOptions.create(group.type)
        val continuationResult =
            mBrowseApi.getContinuationResult(BrowseApiHelper.getContinuationQuery(AppClient.WEB, group.nextPageKey))

        return RetrofitHelper.get(continuationResult, auth)?.let {
            val result = mutableListOf<MediaGroup?>()

            result.add(ContinuationMediaGroup(it, options).apply { title = group.title })
            it.getSections()?.forEach { if (it != null) result.add(RichSectionMediaGroup(it, options)) }

            result
        }
    }

    private fun continueGroupTV(group: MediaGroup?, continueIfNeeded: Boolean = false): MediaGroup? {
        if (group?.nextPageKey == null) {
            return null
        }

        // A row of a feed split by kind keeps its kind (e.g. the row of shorts of History, see getHistoryRows), the Playlists section
        // its order (see getMyPlaylistsByLastEdited)
        val options = MediaGroupOptions.create(group.type, (group as? BaseMediaGroup)?.part ?: FeedPart.ALL,
            (group as? BaseMediaGroup)?.playlistsByTitle ?: true)
        val continuationResult =
            mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, group.nextPageKey))

        val result = RetrofitHelper.get(continuationResult)?.let {
            // Prepare to move LIVE items to the top. Multiple results should be combined first.
            val (overrideItems, overrideKey) = if (continueIfNeeded) continueIfNeededTV(it.getItems(), it.getContinuationToken(), options) else Pair(null, null)

            WatchNexContinuationMediaGroup(it, options, overrideItems = overrideItems, overrideKey = overrideKey).apply { title = group.title }
        }

        result?.let { probeWatchLaterShorts(it) }

        // The kept shorts of History get the shorts of their next pages, so they're there the next time it's shown (see HistoryShortsCache)
        if (group.type == MediaGroup.TYPE_HISTORY && options.part == FeedPart.SHORTS) {
            if (result == null) {
                HistoryShortsCache.onNextPageFailed(group.nextPageKey)
            } else {
                // Not the shorts the row has already (see HistoryShortsCache.getKeptIds)
                HistoryShortsCache.getKeptIds(group.nextPageKey)?.let { keptIds ->
                    result.setMediaItems(result.mediaItems?.filter { it?.videoId == null || it.videoId !in keptIds })
                }
                HistoryShortsCache.append(group.nextPageKey, result.getKeptItemWrappers(), result.nextPageKey)
            }
        }

        return result
    }

    private fun getBrowseRowsTV(query: (AppClient) -> String, sectionType: Int, gridType: Int = MediaGroup.TYPE_UNDEFINED): Pair<List<MediaGroup?>?, String?>? {
        val rowsOptions = MediaGroupOptions.create(sectionType)
        val gridOptions = MediaGroupOptions.create(gridType)
        val browseResult = mBrowseApi.getBrowseResultTV(query(rowsOptions.clientTV))

        return RetrofitHelper.get(browseResult)?.let {
            val result = mutableListOf<MediaGroup?>()
            it.getShelves()?.forEach { if (it != null) addOrMerge(result, ShelfSectionMediaGroup(it, rowsOptions)) }

            if (result.isEmpty()) // playlist
                addOrMerge(result, BrowseMediaGroupTV(it, gridOptions))

            // A channel's page: the art of the channel behind it, whether the account is subscribed to it, its header
            val bannerUrl = it.getChannelBannerUrl()
            val isSubscribed = it.isChannelSubscribed()
            val header = it.getChannelHeaderInfo()
            // How long YouTube says the rows stay fresh (e.g. 1200 s for Home): the app loads them again when shown after that
            val maxAgeMs = (it.responseContext?.maxAgeSeconds ?: 0).coerceAtLeast(0) * 1_000L
            result.forEach { group ->
                (group as? BaseMediaGroup)?.apply {
                    setChannelBannerUrl(bannerUrl)
                    setChannelSubscribed(isSubscribed)
                    setChannelHeader(header)
                    setMaxAgeMs(maxAgeMs)
                }
            }

            Pair(result, it.getContinuationToken())
        }
    }

    /**
     * @param part the items of the grid when the feed is split into rows by kind (see MediaGroupOptions.part), kept by its next pages
     */
    private fun getBrowseGridTV(query: (AppClient) -> String, sectionType: Int, shouldContinue: Boolean = false,
                                part: FeedPart = FeedPart.ALL): MediaGroup? {
        val options = MediaGroupOptions.create(sectionType, part)
        val browseResult = mBrowseApi.getBrowseResultTV(query(options.clientTV))

        return RetrofitHelper.get(browseResult)?.let {
            // Prepare to move LIVE items to the top. Multiple results should be combined first.
            var continuation: Pair<List<ItemWrapper?>?, String?>? = null
            if (shouldContinue) {
                continuation = continueIfNeededTV(it.getItems(), it.getContinuationToken(), options)
            }

            BrowseMediaGroupTV(it, options, overrideItems = continuation?.first, overrideKey = continuation?.second)
        }
    }

    private fun addOrMerge(result: MutableList<MediaGroup?>, group: MediaGroup) {
        // Always add, merging will be done later
        result.add(group)
    }

    private fun getRecommendedWeb(): List<MediaGroup?>? {
        val options = MediaGroupOptions.create(MediaGroup.TYPE_HOME)
        val guideResult = mBrowseApi.getGuideResult(PostDataHelper.createQueryWeb(""))

        return RetrofitHelper.get(guideResult)?.let {
            val result = mutableListOf<MediaGroup?>()

            it.getRecommended()?.forEach { if (it != null) result.add(RecommendedMediaGroup(it, options)) }

            result
        }
    }

    private fun getSubscribedShortsWeb(): List<MediaItem?>? {
        val browseResult = mBrowseApi.getBrowseResult(BrowseApiHelper.getSubscriptionsQuery(AppClient.WEB))

        return RetrofitHelper.get(browseResult)?.let { it.getShortItems()?.let { SubscribedShortsMediaGroup(it) } }?.mediaItems
    }

    private fun getBrowseRedirect(browseId: String, browseExpression: (String) -> BrowseResult?): BrowseResult? {
        val result = browseExpression(browseId)
        return if (result?.getRedirectBrowseId() != null) browseExpression(result.getRedirectBrowseId()!!) else result
    }

    fun setBrowseApi(browseApi: BrowseApi) {
        mBrowseApi = browseApi
    }

    private fun continueIfNeededTV(items: List<ItemWrapper?>?, continuationKey: String?, options: MediaGroupOptions): Pair<List<ItemWrapper?>?, String?> {
        var combinedItems: List<ItemWrapper?>? = items
        var combinedKey: String? = continuationKey
        for (i in 0 until 10) {
            // NOTE: bigger max value help moving live videos to the top (e.g. sorting)
            if (combinedKey == null || (combinedItems?.size ?: 0) > 60)
                break

            val result =
                mBrowseApi.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(options.clientTV, combinedKey))

            combinedKey = null

            RetrofitHelper.get(result)?.let {
                combinedItems = (combinedItems ?: emptyList()) + (it.getItems() ?: emptyList())
                combinedKey = it.getContinuationToken()
            }
        }

        return Pair(combinedItems, combinedKey)
    }
}