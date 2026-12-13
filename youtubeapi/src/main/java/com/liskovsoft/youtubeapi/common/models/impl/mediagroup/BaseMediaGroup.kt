package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.mediaserviceinterfaces.data.ChannelHeader
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.common.models.gen.*
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.playlist.PlaylistOrder
import com.liskovsoft.youtubeapi.service.internal.ContentFilter

internal abstract class BaseMediaGroup(private val options: MediaGroupOptions): MediaGroup {
    private var _titleItem: String? = null
        get() = field ?: titleItem
    private var _mediaItemList: List<MediaItem?>? = null
        get() = field ?: mediaItemList
    private var _nextPageKeyVal: String? = null
        get() = if (field == "") null else field ?: nextPageKeyItem
        set(value) { field = value ?: "" }

    // The videos the filters left out, counted while the items are made
    private var filteredVideoCount = 0
    // Every item, also the ones the filters left out, while some are (see getAllMediaItems)
    private var allItemList: List<MediaItem?>? = null
    // The items were given (see setMediaItems): the ones made here aren't the row's any more
    private var isMediaItemListSet = false
    // The rows of a channel's page: the art of the channel and whether the account is subscribed to it (see BrowseService2.getBrowseRowsTV)
    private var _channelBannerUrl: String? = null
    private var _channelSubscribed: Boolean? = null
    private var _channelHeader: ChannelHeader? = null

    private val titleItem by lazy { getTitleInt() }
    protected open val mediaItemList: List<MediaItem?>? by lazy {
        val items = getItemWrappersInt()?.mapIndexedNotNull { index, wrapper -> wrapper
            ?.let { if (it.isEmpty()) { countFiltered(it.getVideoId()); null } else it }
            ?.let { WrapperMediaItem(it).apply { playlistIndex = index; setContentFlags(findContentFlags(it, this)) } }
        } ?: return@lazy null

        val hiddenFlags = ContentFilter.getHiddenFlags(options)
        val shown = mutableListOf<MediaItem>()
        val all = mutableListOf<MediaItem>()

        for (item in items) {
            // Counted though it's on the other row, as it was before it's looked at there
            if ((item.getContentFlags() and hiddenFlags) != 0) {
                countFiltered(item.getVideoId())

                if (!isOnOtherPart(item)) all.add(item)

                continue
            }

            if (isOnOtherPart(item)) continue

            shown.add(item)
            all.add(item)
        }

        // Watch later and Liked videos on top, then by title. Or as YouTube gives them (see BrowseService2.getMyPlaylistsByLastEdited).
        val isSorted = options.groupType == MediaGroup.TYPE_USER_PLAYLISTS && options.playlistsByTitle

        if (all.size != shown.size) {
            allItemList = if (isSorted) PlaylistOrder.sort(all) else all
        }

        if (isSorted) PlaylistOrder.sort(shown) else shown
    }
    private val nextPageKeyItem by lazy { getNextPageKeyInt() }
    private val paramsItem by lazy { getParamsInt() }
    private val channelIdItem by lazy { getChannelIdInt() }

    protected abstract fun getItemWrappersInt(): List<ItemWrapper?>?
    protected abstract fun getNextPageKeyInt(): String?
    protected abstract fun getTitleInt(): String?
    protected open fun getParamsInt(): String? = null
    protected open fun getChannelIdInt(): String? = null
    protected open fun getTopicInt(): Int = MediaGroup.TOPIC_NONE
    protected open fun isChannelRowInt(): Boolean = false
    protected open fun isSearchTopicRowInt(): Boolean = false
    protected open fun getRowKindInt(): Int = MediaGroup.ROW_KIND_NONE

    override fun getType(): Int {
        return options.groupType
    }

    override fun getMediaItems(): List<MediaItem?>? {
        return _mediaItemList
    }

    override fun getAllMediaItems(): List<MediaItem?>? {
        if (isMediaItemListSet) {
            return null
        }

        // The items are made first
        return if (mediaItemList == null) null else allItemList
    }

    fun setMediaItems(list: List<MediaItem?>?) {
        _mediaItemList = list
        isMediaItemListSet = true
    }

    override fun getTitle(): String? {
        return _titleItem
    }

    fun setTitle(title: String?) {
        _titleItem = title
    }

    override fun getChannelId(): String? {
        return channelIdItem
    }

    override fun getParams(): String? {
        return paramsItem
    }

    override fun getReloadPageKey(): String? {
        return null
    }

    override fun getNextPageKey(): String? {
        return _nextPageKeyVal
    }

    fun setNextPageKey(key: String?) {
        _nextPageKeyVal = key
    }

    override fun getChannelUrl(): String? {
        return null
    }

    override fun getChannelBannerUrl(): String? {
        return _channelBannerUrl
    }

    fun setChannelBannerUrl(url: String?) {
        _channelBannerUrl = url
    }

    override fun isChannelSubscribed(): Boolean? {
        return _channelSubscribed
    }

    fun setChannelSubscribed(subscribed: Boolean?) {
        _channelSubscribed = subscribed
    }

    override fun getChannelHeader(): ChannelHeader? {
        return _channelHeader
    }

    fun setChannelHeader(header: ChannelHeader?) {
        _channelHeader = header
    }

    override fun isEmpty(): Boolean {
        return _mediaItemList.isNullOrEmpty()
    }

    override fun getTopic(): Int {
        return getTopicInt()
    }

    override fun isChannelRow(): Boolean {
        return isChannelRowInt()
    }

    override fun isSearchTopicRow(): Boolean {
        return isSearchTopicRowInt()
    }

    override fun getRowKind(): Int {
        // The row of shorts of a feed split by kind (e.g. History's)
        return if (options.part == FeedPart.SHORTS) MediaGroup.ROW_KIND_SHORTS else getRowKindInt()
    }

    /**
     * The row of a feed split by kind the group is, kept by its next pages (see BrowseService2.continueGroupTV)
     */
    internal val part: FeedPart
        get() = options.part

    /**
     * The Playlists section by title, or as YouTube gives it, kept by its next pages (see BrowseService2.continueGroupTV)
     */
    internal val playlistsByTitle: Boolean
        get() = options.playlistsByTitle

    /**
     * The items the filters kept, as they came (e.g. to be kept between the runs, see HistoryShortsCache)
     */
    internal fun getKeptItemWrappers(): List<ItemWrapper> =
        getMediaItems()?.mapNotNull { (it as? WrapperMediaItem)?.itemWrapper } ?: emptyList()

    /**
     * What the filters look at in the item (see MediaItem.getContentFlags). A short also by its length or title in Home (see
     * YouTubeHelper.isShorts): YouTube doesn't mark the ones longer than a minute there.
     */
    private fun findContentFlags(wrapper: ItemWrapper, item: WrapperMediaItem): Int {
        var flags = 0

        // TODO: remove the check of Home when yt will able to mark shorts longer than one minute
        if (wrapper.isShorts() || (options.groupType == MediaGroup.TYPE_HOME && YouTubeHelper.isShorts(item, options.enableLegacyUI)))
            flags = flags or MediaItem.CONTENT_FLAG_SHORTS
        if (wrapper.isLive()) flags = flags or MediaItem.CONTENT_FLAG_LIVE
        if (wrapper.isUpcoming()) flags = flags or MediaItem.CONTENT_FLAG_UPCOMING
        if ((wrapper.getPercentWatched() ?: 0) > 80 && !wrapper.isLive()) flags = flags or MediaItem.CONTENT_FLAG_WATCHED
        if (wrapper.isMix()) flags = flags or MediaItem.CONTENT_FLAG_MIX
        if (wrapper.isStation()) flags = flags or MediaItem.CONTENT_FLAG_STATION

        return flags
    }

    /**
     * The item is on the other row of a feed split by kind (see MediaGroupOptions.part). It's not filtered out, so it isn't counted.
     * A short found by its length or title rather than by its tile (see YouTubeHelper.isShorts) is marked as one on the row of shorts,
     * which has the cards of shorts.
     */
    private fun isOnOtherPart(item: WrapperMediaItem): Boolean {
        if (options.part == FeedPart.ALL) {
            return false
        }

        val isShorts = item.isShorts() || YouTubeHelper.isShorts(item, options.enableLegacyUI)

        if (isShorts && options.part == FeedPart.SHORTS) {
            item.setShorts(true)
        }

        return isShorts != (options.part == FeedPart.SHORTS)
    }

    override fun getFilteredVideoCount(): Int {
        // The items are made first
        return if (mediaItemList == null) 0 else filteredVideoCount
    }

    private fun countFiltered(videoId: String?) {
        if (videoId != null) {
            filteredVideoCount++
        }
    }
}
