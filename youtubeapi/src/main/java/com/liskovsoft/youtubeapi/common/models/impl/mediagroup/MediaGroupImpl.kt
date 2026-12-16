package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.browse.v2.gen.*
import com.liskovsoft.youtubeapi.common.models.gen.ItemWrapper
import com.liskovsoft.youtubeapi.common.models.gen.getBrowseId
import com.liskovsoft.youtubeapi.common.models.gen.getParams
import com.liskovsoft.youtubeapi.common.models.gen.isLive
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.GuideMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.HomeFeedbackMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.NotificationMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.TabMediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResultContinuation
import com.liskovsoft.youtubeapi.next.v2.gen.getItems
import com.liskovsoft.youtubeapi.next.v2.gen.getContinuationToken
import com.liskovsoft.youtubeapi.next.v2.gen.getRowKind
import com.liskovsoft.youtubeapi.next.v2.gen.getShelves
import com.liskovsoft.youtubeapi.next.v2.gen.getTopic
import com.liskovsoft.youtubeapi.next.v2.gen.isChannelRow
import com.liskovsoft.youtubeapi.next.v2.gen.isSearchTopicRow
import com.liskovsoft.youtubeapi.notifications.gen.NotificationsResult
import com.liskovsoft.youtubeapi.notifications.gen.getItems
import com.liskovsoft.youtubeapi.search.v2.gen.SearchSection

/**
 *  Always renders first tab
 */
internal data class BrowseMediaGroup(
    private val browseResult: BrowseResult,
    private val options: MediaGroupOptions,
    private val liveResult: BrowseResult? = null
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?> =
        listOfNotNull(liveResult?.getLiveItems(), browseResult.getItems()).flatten()
    override fun getNextPageKeyInt(): String? = browseResult.getContinuationToken()
    override fun getTitleInt(): String? = browseResult.getTitle()
}

/**
 * @param isLiveFirst the live videos of the pages read at once (overrideItems) on top, or their order kept (e.g. of History)
 */
internal data class BrowseMediaGroupTV(
    private val browseResult: BrowseResultTV,
    private val options: MediaGroupOptions,
    private val overrideItems: List<ItemWrapper?>? = null,
    private val overrideKey: String? = null,
    private val isLiveFirst: Boolean = true
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? =
        overrideItems?.let { items -> if (isLiveFirst) items.sortedByDescending { it?.isLive() ?: false } else items } ?: browseResult.getItems()
    override fun getNextPageKeyInt(): String? = if (overrideItems != null) overrideKey else browseResult.getContinuationToken()
    override fun getTitleInt(): String? = null
}

/**
 * Items read before, e.g. kept between visits (see NotificationFeed)
 */
internal data class ItemsMediaGroup(
    private val items: List<ItemWrapper?>,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?> = items
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = null
}

internal data class LiveMediaGroup(
    private val liveResult: BrowseResult,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?> = listOfNotNull(liveResult.getLiveItems(), liveResult.getPastLiveItems()).flatten()
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = liveResult.getTitle()
}

internal data class ContinuationMediaGroup(
    private val continuationResult: ContinuationResult,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = continuationResult.getItems()
    override fun getNextPageKeyInt(): String? = continuationResult.getContinuationToken()
    override fun getTitleInt(): String? = null
}

internal data class WatchNexContinuationMediaGroup(
    private val continuation: WatchNextResultContinuation,
    private val options: MediaGroupOptions,
    private val overrideItems: List<ItemWrapper?>? = null,
    private val overrideKey: String? = null
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = overrideItems?.sortedByDescending { it?.isLive() ?: false } ?: continuation.getItems() ?: getLastShelf()?.getItems()
    override fun getNextPageKeyInt(): String? = if (overrideItems != null) overrideKey else continuation.getContinuationToken() ?: getLastShelf()?.getContinuationToken()
    override fun getTitleInt(): String? = null
    private fun getLastShelf() = continuation.getShelves()?.lastOrNull() // Get main content of Channels section and skip SHORTS
}

internal data class RichSectionMediaGroup(
    private val richSectionRenderer: RichSectionRenderer,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = richSectionRenderer.getItems()
    override fun getNextPageKeyInt(): String? = richSectionRenderer.getContinuationToken()
    override fun getTitleInt(): String? = richSectionRenderer.getTitle()
}

internal data class ShelfSectionMediaGroup(
    private val shelf: Shelf,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = shelf.getItems()
    override fun getNextPageKeyInt(): String? = shelf.getContinuationToken()
    override fun getTitleInt(): String? = shelf.getTitle()
    override fun getTopicInt(): Int = shelf.shelfRenderer?.getTopic() ?: MediaGroup.TOPIC_NONE
    override fun isChannelRowInt(): Boolean = shelf.shelfRenderer?.isChannelRow() ?: false
    override fun isSearchTopicRowInt(): Boolean = shelf.shelfRenderer?.isSearchTopicRow() ?: false
    override fun getRowKindInt(): Int = shelf.shelfRenderer?.getRowKind() ?: MediaGroup.ROW_KIND_NONE
}

internal data class ItemSectionMediaGroup(
    private val itemSectionRenderer: ShelfListWrapper,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    // Fix row continuation (no next key but has channel) by reporting empty content (will be continued as a chip). Example https://www.youtube.com/@hdtvtest
    private val fixContinuation = nextPageKey == null && channelId != null
    override fun getItemWrappersInt(): List<ItemWrapper?>? = if (fixContinuation) null else itemSectionRenderer.getItems()
    override fun getNextPageKeyInt(): String? = if (fixContinuation) null else itemSectionRenderer.getContinuationToken()
    override fun getTitleInt(): String? = itemSectionRenderer.getTitle()
    override fun getChannelIdInt(): String? = itemSectionRenderer.getBrowseId()
    override fun getParamsInt(): String? = itemSectionRenderer.getParams()
}

internal data class TabMediaGroup(
    private val tabRenderer: TabRenderer,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = tabRenderer.getItems()
    override fun getNextPageKeyInt(): String? = tabRenderer.getContinuationToken()
    override fun getTitleInt(): String? = tabRenderer.getTitle()
    override fun getChannelIdInt(): String? = tabRenderer.endpoint?.getBrowseId()
    override fun getParamsInt(): String? = tabRenderer.endpoint?.getParams()
}

internal data class KidsSectionMediaGroup(
    private val anchoredSectionRenderer: AnchoredSectionRenderer,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = anchoredSectionRenderer.getItems()
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = anchoredSectionRenderer.getTitle()

    /**
     * The tiles of Kids have no feedback. "Not interested" by the Home one takes the video out of Recommended at once, while the
     * other sections keep it (tested 2026-12-13, SmartTube #4459): only Recommended's videos have it.
     */
    override fun createMediaItem(itemWrapper: ItemWrapper): WrapperMediaItem =
        if (anchoredSectionRenderer.isRecommended()) HomeFeedbackMediaItem(itemWrapper) else super.createMediaItem(itemWrapper)
}

internal data class ChipMediaGroup(
    private val chipItemWrapper: ChipItemWrapper,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = chipItemWrapper.getContinuationToken()
    override fun getTitleInt(): String? = chipItemWrapper.getTitle()
}

internal const val SORT_DEFAULT: Int = 0
internal const val SORT_BY_NAME: Int = 1
internal const val SORT_BY_NEW_CONTENT: Int = 2
// The most relevant first (see BrowseService2.getSubscribedChannelsByRelevance)
internal const val SORT_BY_RELEVANCE: Int = 3

internal data class GuideMediaGroup(
    private val guideResult: GuideResult,
    private val options: MediaGroupOptions,
    private val sort: Int = SORT_DEFAULT
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = null
    override val mediaItemList by lazy {
        val result = mutableListOf<MediaItem>()

        guideResult.getFirstSubs()?.forEach {
            it?.let { if (it.thumbnail != null) result.add(GuideMediaItem(it)) } // exclude 'special' items
        }

        guideResult.getCollapsibleSubs()?.forEach {
            it?.let { if (it.thumbnail != null) result.add(GuideMediaItem(it)) } // exclude 'special' items
        }

        if (sort == SORT_BY_NAME) result.sortBy { it.title?.lowercase() }

        result
    }
}

/**
 * @param watchedChannelIds for [SORT_BY_RELEVANCE]: the channels of the videos of History, one a video, the latest watched first
 */
internal data class ChannelListMediaGroup(
    private val tabs: List<TabRenderer>,
    private val options: MediaGroupOptions,
    private val sortBy: Int = SORT_DEFAULT,
    private val withChannelIds: Boolean = false, // see TabMediaItem
    private val watchedChannelIds: List<String> = emptyList()
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = null
    override val mediaItemList by lazy {
        val result = mutableListOf<MediaItem>()
        // Those of the items, in their order
        val channelIds = mutableListOf<String?>()
        // The first one after the "A-Z" divider, if any
        var byNameFrom: Int? = null

        val added = mutableSetOf<String>()

        tabs.forEachIndexed { index, it ->
            // Not a channel: All subscriptions, the "A-Z" divider before the channels by name
            if (it.getThumbnails() == null) {
                if (index > 0 && it.isChannelListDivider() && byNameFrom == null) {
                    byNameFrom = result.size
                }

                return@forEachIndexed
            }

            // The recent channels are listed again among the ones by name. Every tab opens the Subscriptions (FEsubscriptions):
            // the channel id in its params tells them apart, else the name.
            val channelId = it.getSubscribedChannelId()
            val key = channelId ?: it.getTitle()

            if (key != null && !added.add(key)) {
                return@forEachIndexed
            }

            result.add(TabMediaItem(it, options.groupType, withChannelIds))
            channelIds.add(channelId)
        }

        if (sortBy == SORT_BY_NAME) result.sortBy { it.title?.lowercase() }

        if (sortBy == SORT_BY_NEW_CONTENT) {
            result.sortBy { it.title?.lowercase() }
            result.sortByDescending { it.hasNewContent() }
        }

        // Without the divider, YouTube lists all of them in its order
        if (sortBy == SORT_BY_RELEVANCE) byNameFrom?.let { sortByWatched(result, channelIds, it) }

        result
    }

    /**
     * The channels from [from] on, YouTube's by name, by how many of their videos are in History, then by the latest watched. The ones
     * not watched keep their order, by name.
     */
    private fun sortByWatched(items: MutableList<MediaItem>, channelIds: List<String?>, from: Int) {
        val counts = mutableMapOf<String, Int>()
        val latest = mutableMapOf<String, Int>()

        watchedChannelIds.forEachIndexed { index, channelId ->
            counts[channelId] = (counts[channelId] ?: 0) + 1
            latest.getOrPut(channelId) { index }
        }

        // A stable sort
        val sorted = (from until items.size).sortedWith(
            compareByDescending<Int> { channelIds[it]?.let { id -> counts[id] } ?: 0 }
                .thenBy { channelIds[it]?.let { id -> latest[id] } ?: Int.MAX_VALUE }
        ).map { items[it] }

        sorted.forEachIndexed { index, item -> items[from + index] = item }
    }
}

internal data class RecommendedMediaGroup(
    private val guideItem: GuideItem,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = guideItem.getTitle()
    override fun getChannelIdInt(): String? = guideItem.getBrowseId()
    override fun getParamsInt(): String? = guideItem.getParams()
}

internal data class ShortsMediaGroup(
    private val items: List<MediaItem?>,
    private val continuation: String? = null,
    private val options: MediaGroupOptions
): BaseMediaGroup(options) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = continuation
    override fun getTitleInt(): String? = null
    override val mediaItemList = items
}

internal data class NotificationsMediaGroup(
    private val result: NotificationsResult
): BaseMediaGroup(MediaGroupOptions.create(groupType = MediaGroup.TYPE_NOTIFICATIONS)) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = null
    override val mediaItemList by lazy { result.getItems()?.mapNotNull { it?.let { NotificationMediaItem(it) } } }
}

internal data class SubscribedShortsMediaGroup(
    private val items: List<ItemWrapper?>
): BaseMediaGroup(MediaGroupOptions.create(groupType = MediaGroup.TYPE_SHORTS)) {
    override fun getItemWrappersInt(): List<ItemWrapper?> = items
    override fun getNextPageKeyInt(): String? = null
    override fun getTitleInt(): String? = null
}

internal data class EmptyMediaGroup(
    private val reloadPageKey: String,
    private val type: Int,
    private val title: String? = null
): BaseMediaGroup(MediaGroupOptions.create(groupType = type)) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String = reloadPageKey
    override fun getTitleInt(): String? = title
}

internal data class MergedMediaGroup(
    private val options: MediaGroupOptions,
    private val videos: MediaGroup?,
    private val live: MediaGroup?
): BaseMediaGroup(options) {
    init {
        mediaItems = listOfNotNull(live?.mediaItems, videos?.mediaItems).flatten()
    }

    override fun getItemWrappersInt(): List<ItemWrapper?>? = null
    override fun getNextPageKeyInt(): String? = videos?.nextPageKey
    override fun getTitleInt(): String? = videos?.title
}

internal data class SearchSectionMediaGroup(
    private val searchSection: SearchSection
): BaseMediaGroup(MediaGroupOptions.create(groupType = MediaGroup.TYPE_SEARCH)) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = searchSection.itemWrappers
    override fun getNextPageKeyInt(): String? = searchSection.nextPageKey
    override fun getTitleInt(): String? = searchSection.title
}

internal data class SearchContinuationMediaGroup(
    private val continuation: WatchNextResultContinuation,
): BaseMediaGroup(MediaGroupOptions.create(groupType = MediaGroup.TYPE_SEARCH)) {
    override fun getItemWrappersInt(): List<ItemWrapper?>? = continuation.getItems()
    override fun getNextPageKeyInt(): String? = continuation.getContinuationToken()
    override fun getTitleInt(): String? = null
}
