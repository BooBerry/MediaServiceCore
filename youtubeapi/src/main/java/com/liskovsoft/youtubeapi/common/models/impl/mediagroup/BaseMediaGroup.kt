package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.mediaserviceinterfaces.data.ChannelHeader
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.common.models.gen.*
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.playlist.PlaylistOrder

internal abstract class BaseMediaGroup(private val options: MediaGroupOptions): MediaGroup {
    private val filter: ((ItemWrapper) -> Boolean) = {
        it.isEmpty() ||
        (options.removeShorts && it.isShorts()) ||
        (options.removeLive && it.isLive()) ||
        (options.removeUpcoming && it.isUpcoming()) ||
        (options.removeWatched && (it.getPercentWatched() ?: 0) > 80 && !it.isLive()) ||
        (options.removeMixes && it.isMix()) ||
        (options.removeStations && it.isStation())
    }
    // TODO: remove the filter when yt will able to mark shorts longer than one minute
    private val legacyFilter: ((WrapperMediaItem) -> Boolean) = {
        options.removeShorts
                && options.groupType == MediaGroup.TYPE_HOME
                && YouTubeHelper.isShorts(it, options.enableLegacyUI)
    }
    private var _titleItem: String? = null
        get() = field ?: titleItem
    private var _mediaItemList: List<MediaItem?>? = null
        get() = field ?: mediaItemList
    private var _nextPageKeyVal: String? = null
        get() = if (field == "") null else field ?: nextPageKeyItem
        set(value) { field = value ?: "" }

    // The videos the filters left out, counted while the items are made
    private var filteredVideoCount = 0
    // The rows of a channel's page: the art of the channel and whether the account is subscribed to it (see BrowseService2.getBrowseRowsTV)
    private var _channelBannerUrl: String? = null
    private var _channelSubscribed: Boolean? = null
    private var _channelHeader: ChannelHeader? = null

    private val titleItem by lazy { getTitleInt() }
    protected open val mediaItemList: List<MediaItem?>? by lazy { getItemWrappersInt()
        ?.mapIndexedNotNull { index, it -> it
            ?.let { if (filter.invoke(it)) { countFiltered(it.getVideoId()); null } else it }
            ?.let { WrapperMediaItem(it).apply { playlistIndex = index } }
            ?.let { if (legacyFilter.invoke(it)) { countFiltered(it.videoId); null } else it }
            ?.let { if (isOnOtherPart(it)) null else it }
        }?.let {
            // Watch later and Liked videos on top, then by title. Or as YouTube gives them (see BrowseService2.getMyPlaylistsByLastEdited).
            if (options.groupType != MediaGroup.TYPE_USER_PLAYLISTS || !options.playlistsByTitle)
                return@let it

            PlaylistOrder.sort(it)
        }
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

    fun setMediaItems(list: List<MediaItem?>?) {
        _mediaItemList = list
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
