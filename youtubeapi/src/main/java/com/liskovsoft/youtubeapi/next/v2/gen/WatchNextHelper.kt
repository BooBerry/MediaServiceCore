package com.liskovsoft.youtubeapi.next.v2.gen

import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.youtubeapi.browse.v2.gen.PlaylistVideoListRenderer
import com.liskovsoft.youtubeapi.browse.v2.gen.Shelf
import com.liskovsoft.youtubeapi.browse.v2.gen.getContinuationToken
import com.liskovsoft.youtubeapi.browse.v2.gen.getItems
import com.liskovsoft.youtubeapi.common.models.V2.MetadataBadge
import com.liskovsoft.youtubeapi.common.models.gen.*

private const val ICON_TYPE_MUSIC = "YOUTUBE_MUSIC_FILLED"
private const val TOPIC_CHANNEL_MUSIC = "UC-9-kyTW8ZkZNDHQJ6FgpwQ"
private const val TOPIC_CHANNEL_GAMING = "UCOpNcN46UbXVtpKMrmU4Abg"
private const val TOPIC_CHANNEL_SPORTS = "UCEgdi0XIXXZ-qJOFPf4JSKw"
private const val TOPIC_CHANNEL_NEWS = "UCYfdidRxbB8Qhf0Nx7ioOYw"
/**
 * An item of a kind that isn't read, e.g. an ad among the videos of Recommended (adSlotRenderer)
 */
private val UNKNOWN_ITEM = ItemWrapper()
/**
 * The rows of Home TV that are on every load, by the source of their tiles (see TileItem.getSourceId)
 */
private val ROW_KINDS_BY_SOURCE = mapOf(
    158 to MediaGroup.ROW_KIND_RECOMMENDED,
    198 to MediaGroup.ROW_KIND_RECENTLY_UPLOADED,
    197 to MediaGroup.ROW_KIND_CONTINUE_WATCHING,
    1865 to MediaGroup.ROW_KIND_WATCH_LATER // "From your Watch later playlist"
)

//////

internal fun VideoOwnerItem.isSubscribed() = subscriptionButton?.subscribed ?: subscribed ?: subscribeButton?.subscribeButtonRenderer?.subscribed
    ?: navigationEndpoint?.getOverlayToggleButton()?.isToggled ?: navigationEndpoint?.getOverlaySubscribeButton()?.subscribed
internal fun VideoOwnerItem.getChannelId() = navigationEndpoint?.getBrowseId() ?: subscribeButton?.subscribeButtonRenderer?.channelId
internal fun VideoOwnerItem.getThumbnails() = thumbnail
internal fun VideoOwnerItem.getParams() =
    navigationEndpoint?.getOverlayToggleButton()?.getParams() ?: navigationEndpoint?.getOverlaySubscribeButton()?.getParams()
    ?: subscribeButton?.subscribeButtonRenderer?.getParams()
internal fun VideoOwnerItem.getNotificationPreference() = subscribeButton?.subscribeButtonRenderer?.notificationPreferenceButton
internal fun VideoOwnerItem.getSubscriberCount() = subscriberCountText?.getText()
    ?: subscribeButton?.subscribeButtonRenderer?.longSubscriberCountText?.getText()
internal fun VideoOwnerItem.getShortSubscriberCount() = subscribeButton?.subscribeButtonRenderer?.shortSubscriberCountText?.getText()

/////

private const val MARKER_TYPE_HEATMAP = "MARKER_TYPE_HEATMAP"
private const val MARKER_TYPE_CHAPTERS = "MARKER_TYPE_CHAPTERS"
/**
 * The panel of the chapters YouTube made by itself, and the one of the creator's (the time codes of the description). Seen 2026-12-24
 * in the TV client's reply: 12 videos with the first, 6 with the other, none with both.
 */
private const val AUTO_CHAPTERS_PANEL = "engagement-panel-macro-markers-auto-chapters"
private const val DESCRIPTION_CHAPTERS_PANEL = "engagement-panel-macro-markers-description-chapters"
private const val ICON_TYPE_SHUFFLE = "SHUFFLE"
private const val COLLABORATOR_PANEL_PREFIX = "channel-actions-panel-" // + the channel id
/**
 * The part of the description the AI notice opens at ("How this was made"). The same in every language, unlike the notice's text
 * ("AI", "KI"). Seen 2026-12-15 on 17 of 240 videos, shorts too.
 */
private const val HOW_THIS_WAS_MADE_SECTION = "how-this-was-made-section-item-section"

private fun WatchNextResult.getWatchNextResults() = contents?.singleColumnWatchNextResults
private fun WatchNextResult.getPlayerOverlays() = playerOverlays?.playerOverlayRenderer
internal fun WatchNextResult.getSuggestedSections() =
    getWatchNextResults()?.pivot?.let { it.pivot ?: it.sectionListRenderer }?.contents?.mapNotNull { it?.shelfRenderer }
internal fun WatchNextResult.getVideoMetadata() = getWatchNextResults()?.results?.results?.contents?.getOrNull(0)
    ?.itemSectionRenderer?.contents?.map { it?.videoMetadataRenderer ?: it?.musicWatchMetadataRenderer }?.firstOrNull()

internal fun WatchNextResult.getNextVideoItem() = getAutoplaySet()?.nextVideoRenderer?.getNextVideoItem()
internal fun WatchNextResult.getAutoplayVideoItem() = getAutoplaySet()?.autoplayVideoRenderer?.getNextVideoItem()
internal fun WatchNextResult.getShuffleVideoItem() =
    getWatchNextResults()?.pivot?.sectionListRenderer?.contents
        ?.firstOrNull()?.shelfRenderer?.headerRenderer?.shelfHeaderRenderer?.buttons
        ?.firstOrNull { it?.buttonRenderer?.icon?.iconType == ICON_TYPE_SHUFFLE }?.buttonRenderer?.navigationEndpoint

internal fun WatchNextResult.getVideoDetails() = getReplayItemWrapper()?.pivotVideoRenderer
internal fun WatchNextResult.getReplayItemWrapper() = getWatchNextResults()?.autoplay?.autoplay?.replayVideoRenderer
internal fun WatchNextResult.getButtonStateItem() = transportControls?.transportControlsRenderer
internal fun WatchNextResult.getLiveChatToken() =
    getWatchNextResults()?.conversationBar?.liveChatRenderer?.continuations?.getOrNull(0)?.reloadContinuationData?.continuation
internal fun WatchNextResult.getPlaylistInfo() = getWatchNextResults()?.playlist?.playlist
internal fun WatchNextResult.getChapters() = getPlayerOverlays()?.decoratedPlayerBarRenderer?.decoratedPlayerBarRenderer
    ?.playerBar?.multiMarkersPlayerBarRenderer?.markersMap?.firstOrNull()?.value?.chapters
    ?: engagementPanels?.firstNotNullOfOrNull { it?.engagementPanelSectionListRenderer?.content?.macroMarkersListRenderer?.contents }
    ?: frameworkUpdates?.entityBatchUpdate?.mutations
        ?.firstNotNullOfOrNull { it?.payload?.macroMarkersListEntity?.markersList?.takeIf { it.markerType == MARKER_TYPE_CHAPTERS }?.markers }
/**
 * YouTube made the chapters by itself (e.g. txJiZYraM40), not the video's creator
 */
internal fun WatchNextResult.isAutoChapters(): Boolean = hasPanel(AUTO_CHAPTERS_PANEL) && !hasPanel(DESCRIPTION_CHAPTERS_PANEL)
private fun WatchNextResult.hasPanel(identifier: String): Boolean =
    engagementPanels?.any { it?.engagementPanelSectionListRenderer?.panelIdentifier == identifier } == true
/**
 * The most replayed graph: its parts (startMillis, durationMillis, intensityScoreNormalized) and the heights it's drawn between. Seen
 * in the TV client's reply of 2026-10-05 (mY8W8kTtIuU, UCgVlHlNWpA), 100 parts, scores from 0 to 1.
 */
internal fun WatchNextResult.getHeatmapMarkers() = frameworkUpdates?.entityBatchUpdate?.mutations
    ?.firstNotNullOfOrNull { it?.payload?.macroMarkersListEntity?.markersList?.takeIf { it.markerType == MARKER_TYPE_HEATMAP } }
/**
 * YouTube labels the video as made with AI: the notice over the player that opens the description at "How this was made".
 * The same kind of notice says other things without that link (e.g. "PBS is an American public broadcast service."), and the
 * section of the description is there for an auto-dubbed video too, with no notice: neither is the label.
 */
internal fun WatchNextResult.isAiLabelled(): Boolean = getPlayerOverlays()?.playerDisclosure?.paidContentOverlayRenderer
    ?.navigationEndpoint?.showEngagementPanelEndpoint?.engagementPanelExtras?.sectionListEngagementPanelExtras
    ?.scrollToItemSectionIdentifier == HOW_THIS_WAS_MADE_SECTION
/**
 * The text of the AI notice in the language of the app (e.g. "AI"). Null when the video isn't labelled.
 */
internal fun WatchNextResult.getAiNoticeText(): String? =
    if (isAiLabelled()) getPlayerOverlays()?.playerDisclosure?.paidContentOverlayRenderer?.text?.getText()?.takeIf { it.isNotBlank() } else null
internal fun WatchNextResult.getCommentPanel() = engagementPanels?.firstOrNull { it?.isCommentsSection() == true }
internal fun WatchNextResult.getDescriptionPanel() = engagementPanels?.firstOrNull { it?.isDescriptionSection() == true }
internal fun WatchNextResult.getCollaboratorPanel() = engagementPanels?.firstOrNull { it?.isCollaboratorSection() == true }
internal fun WatchNextResult.getCollaboratorPanels() = engagementPanels?.filter { it?.isCollaboratorSection() == true }
internal fun WatchNextResult.isEmpty(): Boolean = getSuggestedSections()?.isEmpty() ?: true
private fun WatchNextResult.getAutoplaySet() = getWatchNextResults()?.autoplay?.autoplay?.sets?.getOrNull(0)

///////

internal fun WatchNextResultContinuation.isEmpty(): Boolean = getItems() == null
internal fun WatchNextResultContinuation.getItems(): List<ItemWrapper?>? = getGridContinuation()?.getItems()
    ?: getSectionContinuation()?.getItems()
internal fun WatchNextResultContinuation.getContinuationToken(): String? = getGridContinuation()?.getContinuationToken()
    ?: getSectionContinuation()?.getContinuationToken()
internal fun WatchNextResultContinuation.getShelves(): List<Shelf?>? = getSectionContinuation()?.getShelves()
private fun WatchNextResultContinuation.getGridContinuation() = continuationContents?.horizontalListContinuation
    ?: continuationContents?.gridContinuation
    ?: continuationContents?.playlistVideoListContinuation
    ?: continuationContents?.tvSurfaceContentContinuation?.content?.gridRenderer
private fun WatchNextResultContinuation.getSectionContinuation() = continuationContents?.sectionListContinuation
    ?: continuationContents?.tvSurfaceContentContinuation?.content?.sectionListRenderer

///////

internal fun SectionListContinuation.getItems(): List<ItemWrapper?>? = getShelves()?.getItems()
internal fun SectionListContinuation.getContinuationToken(): String? = continuations?.getContinuationToken()
    ?: getShelves()?.firstOrNull()?.getContinuationToken()
internal fun SectionListContinuation.getShelves(): List<Shelf?>? = contents

///////

internal fun GridContinuationWrapper.getItems(): List<ItemWrapper?>? = items ?: contents
internal fun GridContinuationWrapper.getContinuationToken(): String? = continuations?.getContinuationToken()

///////

const val LIKE_STATUS_LIKE = "LIKE"
const val LIKE_STATUS_DISLIKE = "DISLIKE"
const val LIKE_STATUS_INDIFFERENT = "INDIFFERENT"
internal fun VideoMetadataRenderer.getVideoOwner() = owner?.videoOwnerRenderer
internal fun VideoMetadataRenderer.getTitle() = title?.getText()
internal fun VideoMetadataRenderer.getLongViewCountText() = viewCount?.videoViewCountRenderer?.viewCount?.getText() ?: viewCountText?.getText()
internal fun VideoMetadataRenderer.getViewCountText() = viewCount?.videoViewCountRenderer?.shortViewCount?.getText() ?: shortViewCountText?.getText()
internal fun VideoMetadataRenderer.isLive() = viewCount?.videoViewCountRenderer?.isLive
internal fun VideoMetadataRenderer.getDateText() = dateText?.getAccessibilityLabel() // contains relative published date (e.g. 1 hour ago)
internal fun VideoMetadataRenderer.getPublishedTime() = publishedTimeText?.getText() ?: publishedTime?.getText()
internal fun VideoMetadataRenderer.getAlbumName() = albumName?.getText()
internal fun VideoMetadataRenderer.getLikeStatus() = likeStatus ?: likeButton?.likeButtonRenderer?.likeStatus
internal fun VideoMetadataRenderer.getLikeCount() = likeStatus ?: likeButton?.likeButtonRenderer?.likeCountText?.getText()
internal fun VideoMetadataRenderer.getLikeCountInt() = likeButton?.likeButtonRenderer?.likeCount
// See MediaItemMetadata#getMembersLabel
internal fun VideoMetadataRenderer.getMembersLabel() =
    badges?.firstNotNullOfOrNull { it?.metadataBadgeRenderer?.takeIf { it.style == MetadataBadge.STYLE_MEMBERS }?.let { it.label ?: "" } }
internal fun VideoMetadataRenderer.isUpcoming() = badges?.firstNotNullOfOrNull { it?.upcomingEventBadge?.label?.getText() }?.let { true } ?: false
internal fun VideoMetadataRenderer.getPercentWatched() =
    thumbnailOverlays?.firstNotNullOfOrNull { it?.thumbnailOverlayResumePlaybackRenderer?.percentDurationWatched } ?: 0

////////

private const val TYPE_CHANNEL = "TRANSPORT_CONTROLS_BUTTON_TYPE_CHANNEL_BUTTON"
private const val TYPE_SKIP_PREVIOUS = "TRANSPORT_CONTROLS_BUTTON_TYPE_SKIP_PREVIOUS"
private const val TYPE_SKIP_NEXT = "TRANSPORT_CONTROLS_BUTTON_TYPE_SKIP_NEXT"
private const val TYPE_LIKE = "TRANSPORT_CONTROLS_BUTTON_TYPE_LIKE_BUTTON"
private const val TYPE_DISLIKE = "TRANSPORT_CONTROLS_BUTTON_TYPE_DISLIKE_BUTTON"
private const val TYPE_SUBSCRIBE = "TRANSPORT_CONTROLS_BUTTON_TYPE_SUBSCRIBE"
private const val TYPE_ADD_TO_PLAYLIST = "TRANSPORT_CONTROLS_BUTTON_TYPE_ADD_TO_PLAYLIST"
private const val TVHTML5_SHELF_RENDERER_TYPE_SHORTS = "TVHTML5_SHELF_RENDERER_TYPE_SHORTS"

internal fun ButtonStateItem.isLikeToggled() = getButton(TYPE_LIKE)?.toggleButtonRenderer?.isToggled ?: likeButton?.toggleButtonRenderer?.isToggled
internal fun ButtonStateItem.isDislikeToggled() =
    getButton(TYPE_DISLIKE)?.toggleButtonRenderer?.isToggled ?: dislikeButton?.toggleButtonRenderer?.isToggled
internal fun ButtonStateItem.isSubscribeToggled() = getButton(TYPE_SUBSCRIBE)?.subscribeButtonRenderer?.subscribed ?: subscribeButton?.toggleButtonRenderer?.isToggled
internal fun ButtonStateItem.getChannelId() = getChannelOwner()?.getChannelId()
internal fun ButtonStateItem.getChannelOwner() = getButton(TYPE_CHANNEL)?.videoOwnerRenderer ?: channelButton?.videoOwnerRenderer
internal fun ButtonStateItem.getLikeStatus() = getButton(TYPE_LIKE)?.likeButtonRenderer?.likeStatus
private fun ButtonStateItem.getButton(type: String) = buttons?.firstOrNull { it?.type == type }?.button

///////

internal fun ShelfRenderer.getTitle() = title?.getText() ?: getShelf()?.title?.getText() ?: getShelf()?.avatarLockup?.avatarLockupRenderer?.title?.getText()
internal fun ShelfRenderer.getItemWrappers() =
    content?.let { it.horizontalListRenderer?.items ?: it.expandedShelfContentsRenderer?.items ?: it.gridRenderer?.items }
internal fun ShelfRenderer.getContinuationToken() = content?.horizontalListRenderer?.continuations?.getContinuationToken()
internal fun ShelfRenderer.getChipItems() = headerRenderer?.chipCloudRenderer?.chips
internal fun ShelfRenderer.containsShorts() = tvhtml5ShelfRendererType == TVHTML5_SHELF_RENDERER_TYPE_SHORTS
/**
 * Home TV music shelves have the music icon. Some topic shelves link to the topic channel (e.g. "Gaming").
 */
internal fun ShelfRenderer.getTopic(): Int = when {
    icon?.iconType == ICON_TYPE_MUSIC -> MediaGroup.TOPIC_MUSIC
    else -> when (endpoint?.getBrowseId()) {
        TOPIC_CHANNEL_MUSIC -> MediaGroup.TOPIC_MUSIC
        TOPIC_CHANNEL_GAMING -> MediaGroup.TOPIC_GAMING
        TOPIC_CHANNEL_SPORTS -> MediaGroup.TOPIC_SPORTS
        TOPIC_CHANNEL_NEWS -> MediaGroup.TOPIC_NEWS
        else -> MediaGroup.TOPIC_NONE
    }
}
/**
 * Every item is the avatar of a channel, e.g. "Top channels you watch" of Home TV. A pivot shelf has a channel among videos,
 * and the games of "Top live games" are channels with box art.
 */
internal fun ShelfRenderer.isChannelRow() =
    getItemWrappers()?.filterNotNull()?.let { items -> items.isNotEmpty() && items.all { it.isChannelAvatar() } } ?: false
/**
 * Every item is a topic that opens a search, e.g. "Explore more topics" of Home TV
 */
internal fun ShelfRenderer.isSearchTopicRow() =
    getItemWrappers()?.filterNotNull()?.let { items -> items.isNotEmpty() && items.all { it.isSearchTopic() } } ?: false
/**
 * Which row of Home TV that's on every load it is, by its tiles and its type, e.g. "Recently uploaded" or "Recommended shows"
 * (every tile a show). The first tile with a source tells. The ads among them don't count.
 */
internal fun ShelfRenderer.getRowKind(): Int {
    val items = getItemWrappers()?.filterNotNull()?.filterNot { it == UNKNOWN_ITEM }

    return when {
        containsShorts() -> MediaGroup.ROW_KIND_SHORTS
        items.isNullOrEmpty() -> MediaGroup.ROW_KIND_NONE
        isChannelRow() -> MediaGroup.ROW_KIND_TOP_CHANNELS
        isSearchTopicRow() -> MediaGroup.ROW_KIND_SEARCH_TOPICS
        items.all { it.isShow() } -> MediaGroup.ROW_KIND_SHOWS
        else -> items.firstNotNullOfOrNull { it.getSourceId() }?.let { ROW_KINDS_BY_SOURCE[it] } ?: MediaGroup.ROW_KIND_NONE
    }
}
private fun ShelfRenderer.getShelf() = headerRenderer?.shelfHeaderRenderer

///////

internal fun PlaylistVideoListRenderer.getContinuationToken() = continuations?.firstOrNull()?.getContinuationToken() ?: contents?.lastOrNull()?.getContinuationToken()

////////

internal fun NextVideoItem.getVideoId() = endpoint?.watchEndpoint?.videoId
internal fun NextVideoItem.getTitle() = item?.previewButtonRenderer?.title?.getText()
internal fun NextVideoItem.getAuthor() = item?.previewButtonRenderer?.byline?.getText()
internal fun NextVideoItem.getThumbnails() = item?.previewButtonRenderer?.thumbnail
internal fun NextVideoItem.getPlaylistId() = endpoint?.watchEndpoint?.playlistId
internal fun NextVideoItem.getPlaylistIndex() = endpoint?.watchEndpoint?.index
internal fun NextVideoItem.getParams() = endpoint?.watchEndpoint?.params

/////// Chapters wrapper

internal fun ChapterItemWrapper.getTitle() = chapterRenderer?.getTitle() ?: macroMarkersListItemRenderer?.getTitle() ?: title?.toString()
internal fun ChapterItemWrapper.getStartTimeMs() = chapterRenderer?.getStartTimeMs() ?: macroMarkersListItemRenderer?.getStartTimeMs() ?: startMillis?.toLong()
internal fun ChapterItemWrapper.getThumbnailUrl() =
    chapterRenderer?.getThumbnailUrl() ?: macroMarkersListItemRenderer?.getThumbnailUrl() ?: thumbnailDetails?.getOptimalResThumbnailUrl()

/////// Chapters V1

internal fun ChapterRenderer.getTitle() = title?.toString()
internal fun ChapterRenderer.getStartTimeMs() = timeRangeStartMillis
internal fun ChapterRenderer.getThumbnailUrl() = thumbnail?.getOptimalResThumbnailUrl()

/////// Chapters V2

internal fun MacroMarkersListItemRenderer.getTitle() = title?.toString()
internal fun MacroMarkersListItemRenderer.getStartTimeMs(): Long? = onTap?.watchEndpoint?.startTimeSeconds?.let { it.toLong() * 1_000 }
internal fun MacroMarkersListItemRenderer.getThumbnailUrl() = thumbnail?.getOptimalResThumbnailUrl()

/////// Chapters V3 (replaced with ChapterItemWrapper)

internal fun Marker.getTitle(): String? = title?.toString()
internal fun Marker.getStartTimeMs(): Long? = startMillis?.toLong()
internal fun Marker.getDurationTimeMs(): Long? = durationMillis?.toLong()
internal fun Marker.getThumbnailUrl(): String? = thumbnailDetails?.getOptimalResThumbnailUrl()

///////

internal fun ContinuationItem.getContinuationToken(): String? =
    nextContinuationData?.continuation ?: nextRadioContinuationData?.continuation ?: reloadContinuationData?.continuation
internal fun ContinuationItem.getLabel(): String? = nextContinuationData?.label?.getText()

internal fun List<ContinuationItem?>.getContinuationToken(): String? = firstNotNullOfOrNull { it?.getContinuationToken() }

///////

internal fun EngagementPanel.getTopCommentsToken(): String? = getSubMenuItems()?.getOrNull(0)?.continuation?.getContinuationToken() ?:
    getSections()?.firstNotNullOfOrNull { it?.itemSectionRenderer?.continuations?.getContinuationToken() }
internal fun EngagementPanel.getNewCommentsToken(): String? = getSubMenuItems()?.getOrNull(1)?.continuation?.getContinuationToken()
/**
 * The number of comments, as YouTube words it ("212", "1.1K"). Null when the panel doesn't tell it.
 */
internal fun EngagementPanel.getCommentCount(): String? =
    engagementPanelSectionListRenderer?.header?.engagementPanelTitleHeaderRenderer?.contextualInfo?.getText()?.takeIf { it.isNotBlank() }
internal fun EngagementPanel.isCommentsSection(): Boolean = engagementPanelSectionListRenderer?.panelIdentifier == "comment-item-section"
internal fun EngagementPanel.isDescriptionSection(): Boolean = engagementPanelSectionListRenderer?.panelIdentifier == "video-description-ep-identifier"
internal fun EngagementPanel.isCollaboratorSection(): Boolean = engagementPanelSectionListRenderer?.identifier?.tag?.startsWith(COLLABORATOR_PANEL_PREFIX) ?: false
/**
 * The channel of a collaborator's panel: its tag ends with the channel id
 */
internal fun EngagementPanel.getCollaboratorChannelId(): String? =
    engagementPanelSectionListRenderer?.identifier?.tag?.takeIf { it.startsWith(COLLABORATOR_PANEL_PREFIX) }?.removePrefix(COLLABORATOR_PANEL_PREFIX)
/**
 * The handle of a collaborator's panel, from its subtitle "@handle · 262K subscribers"
 */
internal fun EngagementPanel.getChannelHandle(): String? = getHeader()?.subtitle?.getText()?.let { ServiceHelper.extractChannelHandle(it) }
/**
 * The name of a collaborator's channel: the title of its panel
 */
internal fun EngagementPanel.getCollaboratorName(): String? = getHeader()?.title?.getText()
/**
 * The subscribers of a collaborator's panel, from its subtitle "@handle · 262K subscribers". Null when the channel hides them.
 */
internal fun EngagementPanel.getCollaboratorSubscriberCount(): String? = getHeader()?.subtitle?.getText()
    ?.split(YouTubeHelper.TEXT_DELIM_ALT)?.map { it.trim() }?.lastOrNull { it.isNotEmpty() && !it.startsWith("@") }
/**
 * The account is subscribed to a collaborator's channel, as its panel's subscribe button tells. Null without the button.
 */
internal fun EngagementPanel.isCollaboratorSubscribed(): Boolean? = engagementPanelSectionListRenderer?.content?.itemSectionRenderer
    ?.contents?.firstNotNullOfOrNull { it?.subscribeButtonRenderer }?.subscribed
internal fun EngagementPanel.getTitle(): String? = getDescriptionHeader()?.title?.getText()
internal fun EngagementPanel.getChannelName(): String? = getDescriptionHeader()?.channel?.getText()
internal fun EngagementPanel.getViews(): String? = getDescriptionHeader()?.views?.getText()
internal fun EngagementPanel.getPublishDate(): String? = getDescriptionHeader()?.publishDate?.getText()
internal fun EngagementPanel.getBrowseId(): String? = getDescriptionHeader()?.channelNavigationEndpoint?.getBrowseId()
internal fun EngagementPanel.getLikeCount(): String? = getDescriptionHeader()?.factoid?.firstOrNull()?.getValue()
internal fun EngagementPanel.getDescriptionText(): String? = getDescriptionBody()?.descriptionBodyText?.getText()
internal fun EngagementPanel.getThumbnails(): ThumbnailItem? = getHeader()?.image
internal fun EngagementPanel.getSubscribersCount(): String? = getHeader()?.subtitle?.getText()?.split(YouTubeHelper.TEXT_DELIM_ALT)?.last()
internal fun EngagementPanel.getMenuItems() = engagementPanelSectionListRenderer?.content?.listViewModel?.listItems
private fun EngagementPanel.getDescriptionHeader(): VideoDescriptionHeaderRenderer? =
    getDescriptionItems()?.firstNotNullOfOrNull { it?.videoDescriptionHeaderRenderer }
private fun EngagementPanel.getDescriptionBody(): ExpandableVideoDescriptionBodyRenderer? =
    getDescriptionItems()?.firstNotNullOfOrNull { it?.expandableVideoDescriptionBodyRenderer }
internal fun EngagementPanel.getHowThisWasMadeSections(): List<HowThisWasMadeSectionViewModel> =
    getDescriptionItems()?.mapNotNull { it?.howThisWasMadeSectionViewModel } ?: emptyList()
private fun EngagementPanel.getSections() = engagementPanelSectionListRenderer?.content?.sectionListRenderer?.contents
private fun EngagementPanel.getSubMenuItems() =
    engagementPanelSectionListRenderer?.header?.engagementPanelTitleHeaderRenderer?.menu?.sortFilterSubMenuRenderer?.subMenuItems
private fun EngagementPanel.getDescriptionItems() = engagementPanelSectionListRenderer?.content?.structuredDescriptionContentRenderer?.items
private fun EngagementPanel.getHeader() = engagementPanelSectionListRenderer?.header?.overlayPanelHeaderRenderer

///////

// Presents on Album Music videos (array of: likes count, view count, published date)
internal fun Factoid.getValue(): String? = factoidRenderer?.value?.getText()
internal fun Factoid.getLabel(): String? = factoidRenderer?.label?.getText()
internal fun Factoid.getAccessibilityText(): String? = factoidRenderer?.accessibilityText

///////

internal fun NextVideoRenderer.getNextVideoItem() =
    maybeHistoryEndpointRenderer ?: autoplayEndpointRenderer ?: autoplayVideoWrapperRenderer?.primaryEndpointRenderer?.autoplayEndpointRenderer

