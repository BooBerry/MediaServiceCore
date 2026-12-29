package com.liskovsoft.youtubeapi.common.models.impl.mediaitem

import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.youtubeapi.browse.v2.gen.*
import com.liskovsoft.youtubeapi.common.models.gen.*
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackEndpoint
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.next.v2.gen.*
import com.liskovsoft.youtubeapi.panel.PanelService
import com.liskovsoft.youtubeapi.notifications.gen.*

/**
 * @param itemWrapper as it came (e.g. to be kept between the runs, see BaseMediaGroup.getKeptItemWrappers)
 */
internal open class WrapperMediaItem(internal val itemWrapper: ItemWrapper): BaseMediaItem() {
    override val typeItem by lazy { itemWrapper.getType() }
    override val videoIdItem by lazy { itemWrapper.getVideoId() }
    override val titleItem by lazy { itemWrapper.getTitle() }
    override val secondTitleItem by lazy {
        val videoInfo = arrayOf(userName, viewCountText, publishedTime, upcomingEventText)
        val hasVideoInfo = !Helpers.allNulls(*videoInfo)
        if (hasVideoInfo) {
            YouTubeHelper.createInfo(*videoInfo)
        } else {
            YouTubeHelper.createInfo(subTitle)
        }
    }
    override val secondTitleChannelItem by lazy { userName ?: itemWrapper.getLinesChannel() }
    override val subTitle by lazy { itemWrapper.getSubTitle() } // quality tag (e.g. 4K, LIVE) or full second title
    override val userName by lazy { itemWrapper.getUserName() }
    override val publishedTime by lazy { itemWrapper.getPublishedTime() }
    override val viewCountText by lazy { itemWrapper.getViewCountText() }
    override val upcomingEventText by lazy { itemWrapper.getUpcomingEventText() }
    override val cardThumbImageUrl by lazy { itemWrapper.getThumbnails()?.getOptimalResThumbnailUrl() }
    override val backgroundThumbImageUrl by lazy { itemWrapper.getThumbnails()?.getHighResThumbnailUrl() }
    override val previewUrl: String? by lazy { itemWrapper.getMovingThumbnails()?.getOptimalResThumbnailUrl() }
    override val playlistIdItem by lazy { itemWrapper.getPlaylistId() }
    override val playlistIndexItem by lazy { itemWrapper.getPlaylistIndex() }
    override val badgeTextItem by lazy { itemWrapper.getBadgeText() }
    override val lengthText by lazy { itemWrapper.getLengthText() }
    override val channelIdItem by lazy { itemWrapper.getChannelId() }
    override val channelHandleItem by lazy { itemWrapper.getChannelHandle() }
    override val playlistParamsItem by lazy { itemWrapper.getChannelParams() }
    override val isLiveItem by lazy { itemWrapper.isLive() }
    override val isUpcomingItem by lazy { itemWrapper.isUpcoming() }
    override val isShortsItem by lazy { itemWrapper.isShorts() }
    override val hasPortraitThumbnailItem by lazy { itemWrapper.getThumbnails()?.isPortrait() }
    override val isDateMissingItem by lazy { itemWrapper.isDateMissing() }
    override val isMovieItem by lazy { itemWrapper.isMovie() }
    override val isShowItem by lazy { itemWrapper.isShow() }
    override val membersLabelItem by lazy { itemWrapper.getMembersLabel() }
    override val descBadgesItem by lazy { itemWrapper.getDescBadges() }
    override val channelTabItem by lazy { itemWrapper.getChannelTab() }
    override val feedbackTokenItem by lazy { itemWrapper.getFeedbackToken() }
    override val feedbackTokenItem2 by lazy { itemWrapper.getFeedbackToken2() }
    override val feedbackEndpointItem by lazy { itemWrapper.getFeedbackEndpoint()?.let {
            // Ignore endpoint on channels. It mainly contains only channel id (useless)
            if (videoId == null)
                return@let null

            val (tag, params) = it
            object : FeedbackEndpoint {
                override fun getPanelId(): String = tag
                override fun getParams(): String = params
            }
        }
    }
    override val percentWatchedItem by lazy { itemWrapper.getPercentWatched() }
    override val startTimeSecondsItem by lazy { itemWrapper.getStartTimeSeconds() }
    override val searchQueryItem by lazy { itemWrapper.getQuery() }
    override val clickTrackingParamsItem by lazy { itemWrapper.getClickTrackingParams() }
    //override val playlistParamsItem by lazy { itemWrapper.getParams() }
    val descriptionText by lazy { itemWrapper.getDescriptionText() }
}

/**
 * A video whose tile has no feedback of its own (e.g. of Kids): the one of its Home context menu ("Not interested"), which
 * YouTube gives for any video (see PanelService.getHomeFeedbackEndpoint). Not a playlist: its video id is the first video's.
 */
internal class HomeFeedbackMediaItem(itemWrapper: ItemWrapper): WrapperMediaItem(itemWrapper) {
    override val feedbackEndpointItem by lazy { videoId?.takeIf { type == MediaItem.TYPE_VIDEO }?.let { PanelService.getHomeFeedbackEndpoint(it) } }
}

internal class NextMediaItem(private val nextVideoItem: NextVideoItem): BaseMediaItem() {
    override val videoIdItem by lazy { nextVideoItem.getVideoId() }
    override val channelIdItem: String? = null
    override val titleItem by lazy { nextVideoItem.getTitle() }
    override val secondTitleItem by lazy { YouTubeHelper.createInfo(nextVideoItem.getAuthor()) }
    override val secondTitleChannelItem by lazy { nextVideoItem.getAuthor() }
    override val cardThumbImageUrl by lazy { nextVideoItem.getThumbnails()?.getOptimalResThumbnailUrl() }
    override val backgroundThumbImageUrl by lazy { nextVideoItem.getThumbnails()?.getHighResThumbnailUrl() }
    override val playlistIdItem by lazy { nextVideoItem.getPlaylistId() }
    override val playlistIndexItem by lazy { nextVideoItem.getPlaylistIndex() }
    override val playlistParamsItem by lazy { nextVideoItem.getParams() }
}

internal class ShuffleMediaItem(private val navigationEndpointItem: NavigationEndpointItem): BaseMediaItem() {
    override val videoIdItem by lazy { navigationEndpointItem.getVideoId() }
    override val channelIdItem: String? = null
    override val titleItem by lazy { navigationEndpointItem.getTitle() }
    override val playlistIdItem by lazy { navigationEndpointItem.getPlaylistId() }
    override val playlistParamsItem by lazy { navigationEndpointItem.getParams() }
}

internal class GuideMediaItem(private val guideItem: GuideItem): BaseMediaItem() {
    override val titleItem by lazy { guideItem.getTitle() }
    override val channelIdItem by lazy { guideItem.getBrowseId() }
    override val cardThumbImageUrl by lazy { guideItem.getThumbnails()?.getOptimalResThumbnailUrl() }
    override val backgroundThumbImageUrl by lazy { guideItem.getThumbnails()?.getHighResThumbnailUrl() }
    override val hasNewContentItem by lazy { guideItem.hasNewContent() }
    override val hasUploadsItem = true
}

/**
 * @param withChannelId with the id of the channel the tab filters the Subscriptions by. Not for the Channels section: its cards open
 * the tab (the reload page key), and a channel id would make them channels.
 */
internal class TabMediaItem(private val tabItem: TabRenderer, private val groupType: Int, private val withChannelId: Boolean = false): BaseMediaItem() {
    override val titleItem by lazy { tabItem.getTitle() }
    override val reloadPageKeyItem by lazy { tabItem.getReloadToken() }
    //override val channelIdItem by lazy { tabItem.getBrowseId() }
    override val channelIdItem by lazy { if (withChannelId) tabItem.getSubscribedChannelId() else null }
    /**
     * The channel of the tab, also when the card has no channel id: its shorts are read by it (see BrowseService2.getChannelShortsAsGrid)
     */
    val subscribedChannelId: String? by lazy { tabItem.getSubscribedChannelId() }
    //override val playlistParamsItem by lazy { tabItem.getBrowseParams() }
    override val cardThumbImageUrl by lazy { tabItem.getThumbnails()?.getOptimalResThumbnailUrl() }
    override val backgroundThumbImageUrl by lazy { tabItem.getThumbnails()?.getHighResThumbnailUrl() }
    override val hasNewContentItem by lazy { tabItem.hasNewContent() }
    override val hasUploadsItem = true
    override val typeItem = groupType
}

internal class ShortsMediaItem(private val reel: ReelWatchEndpoint?, private val reelDetails: ReelResult): BaseMediaItem() {
    override val videoIdItem by lazy { reel?.getVideoId() ?: reelDetails.getVideoId() }
    override val cardThumbImageUrl by lazy { getThumbnails()?.getOptimalResThumbnailUrl() }
    override val backgroundThumbImageUrl by lazy { getThumbnails()?.getHighResThumbnailUrl() }
    override val titleItem by lazy { reelDetails.getTitle() }
    override val secondTitleItem by lazy { reelDetails.getSubtitle() }
    override val channelIdItem by lazy { reelDetails.getBrowseId() }
    override val isShortsItem by lazy { true }
    override val feedbackTokenItem by lazy { reelDetails.getFeedbackTokens()?.getOrNull(0) }
    override val feedbackTokenItem2 by lazy { reelDetails.getFeedbackTokens()?.getOrNull(1) }
    private fun getThumbnails() = reel?.getThumbnails() ?: reelDetails.getThumbnails()
}

internal class NotificationMediaItem(private val item: NotificationItem): BaseMediaItem() {
    override val videoIdItem by lazy { item.getVideoId() }
    override val cardThumbImageUrl by lazy { item.getThumbnails()?.getOptimalResThumbnailUrl() }
    override val backgroundThumbImageUrl by lazy { item.getThumbnails()?.getHighResThumbnailUrl() }
    override val titleItem by lazy { item.getTitle() }
    override val secondTitleItem by lazy { YouTubeHelper.createInfo(item.getUserName(), item.getPublishedTime()) }
    override val secondTitleChannelItem by lazy { item.getUserName() }
    val hideNotificationToken: String? by lazy { item.getNotificationToken() }
}
