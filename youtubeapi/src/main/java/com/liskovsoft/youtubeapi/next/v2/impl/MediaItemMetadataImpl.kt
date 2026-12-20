package com.liskovsoft.youtubeapi.next.v2.impl

import com.liskovsoft.mediaserviceinterfaces.data.*
import com.liskovsoft.mediaserviceinterfaces.data.ChapterItem
import com.liskovsoft.mediaserviceinterfaces.data.NotificationState
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import com.liskovsoft.youtubeapi.common.models.gen.*
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResult
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SuggestionsGroup
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.NextMediaItem
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.ShuffleMediaItem
import com.liskovsoft.youtubeapi.next.v2.gen.*
import com.liskovsoft.youtubeapi.browse.v2.gen.getShelfItems
import com.liskovsoft.youtubeapi.common.models.impl.NotificationStateImpl
import com.liskovsoft.youtubeapi.actions.ActionsServiceWrapper

internal data class MediaItemMetadataImpl(private val watchNextResult: WatchNextResult,
                                 private val suggestionsResult: WatchNextResult? = null) : MediaItemMetadata {
    private val channelIdItem by lazy {
        videoDetails?.getChannelId() ?: videoOwner?.getChannelId() ?: channelOwner?.getChannelId()
    }
    private val percentWatchedItem by lazy {
        videoMetadata?.getPercentWatched() ?: 0
    }
    private val suggestedSections by lazy {
        (suggestionsResult ?: watchNextResult).getSuggestedSections()
    }
    private val videoMetadata by lazy {
        watchNextResult.getVideoMetadata()
    }
    private val commentsPanel by lazy {
        watchNextResult.getCommentPanel()
    }
    private val descriptionPanel by lazy {
        watchNextResult.getDescriptionPanel()
    }
    private val collaboratorPanel by lazy {
        watchNextResult.getCollaboratorPanel()
    }
    /**
     * One per channel of a collaboration, in the order of the byline. The video of one channel has no such panel.
     */
    val collaboratorList: List<CollaboratorImpl> by lazy {
        watchNextResult.getCollaboratorPanels()
            ?.mapNotNull { panel -> panel?.getCollaboratorChannelId()?.let { CollaboratorImpl(panel, it) } }
            ?.takeIf { it.size > 1 }
            ?: emptyList()
    }
    private val liveChatKeyItem by lazy {
        watchNextResult.getLiveChatToken()
    }
    private val commentsKeyItem: String? by lazy {
        commentsPanel?.getTopCommentsToken()
    }
    private val commentCountItem: String? by lazy {
        commentsPanel?.getCommentCount()
    }
    private val videoOwner by lazy {
        videoMetadata?.getVideoOwner()
    }
    val channelHandle: String? by lazy {
        videoOwner?.navigationEndpoint?.getChannelHandle()
    }
    /**
     * The owner's handle or, for a collaboration, whose owner links to no channel, each collaborator's
     */
    val channelHandles: Map<String, String?> by lazy {
        channelHandle?.let { mapOf(it to videoOwner?.navigationEndpoint?.getBrowseId()) }
            ?: watchNextResult.getCollaboratorPanels()?.mapNotNull { panel -> panel?.getChannelHandle()?.let { it to panel.getCollaboratorChannelId() } }?.toMap()
            ?: emptyMap()
    }
    private val channelOwner by lazy {
        buttonStateItem?.getChannelOwner()
    }
    private val notificationPreference by lazy {
        videoOwner?.getNotificationPreference()
    }
    /**
     * The bell of the channel on the account, among All, Personalized and None. Null when unknown, e.g. not subscribed.
     */
    val notificationStateIndex by lazy {
        notificationPreference?.getCurrentStateIndex()
    }
    private val videoDetails by lazy {
        watchNextResult.getVideoDetails()
    }
    private val nextMediaItem by lazy {
        watchNextResult.getNextVideoItem()?.let { NextMediaItem(it) }
    }
    private val shuffleMediaItem by lazy {
        watchNextResult.getShuffleVideoItem()?.let { ShuffleMediaItem(it) }
    }
    var isSubscribedOverrideItem: Boolean? = null
    private val isSubscribedItem by lazy {
        buttonStateItem?.isSubscribeToggled() ?: videoOwner?.isSubscribed() ?: channelOwner?.isSubscribed() ?: false
    }
    private val paramsItem by lazy {
        videoOwner?.getParams() ?: channelOwner?.getParams()
    }
    private val replayItemWrapper by lazy {
        watchNextResult.getReplayItemWrapper()
    }
    private val buttonStateItem by lazy {
        watchNextResult.getButtonStateItem()
    }
    private val videoTitle by lazy {
        videoDetails?.getTitle() ?: videoMetadata?.getTitle()
    }
    private val isUpcomingItem by lazy {
        videoMetadata?.isUpcoming() ?: false
    }
    private val likeStatusItem by lazy {
        when (videoMetadata?.getLikeStatus() ?: buttonStateItem?.getLikeStatus()) {
            LIKE_STATUS_LIKE -> MediaItemMetadata.LIKE_STATUS_LIKE
            LIKE_STATUS_DISLIKE -> MediaItemMetadata.LIKE_STATUS_DISLIKE
            LIKE_STATUS_INDIFFERENT -> MediaItemMetadata.LIKE_STATUS_INDIFFERENT
            else -> {
                when {
                    buttonStateItem?.isLikeToggled() == true -> MediaItemMetadata.LIKE_STATUS_LIKE
                    buttonStateItem?.isDislikeToggled() == true -> MediaItemMetadata.LIKE_STATUS_DISLIKE
                    else -> MediaItemMetadata.LIKE_STATUS_INDIFFERENT
                }
            }
        }
    }
    private val videoDescription by lazy {
        descriptionPanel?.getDescriptionText() ?:
        videoMetadata?.description?.getText() ?:
        // Scroll to the end till we find description tile
        suggestionList?.lastOrNull()?.shelf?.getItemWrappers()?.firstOrNull()?.getDescriptionText()
    }
    private val videoSecondTitle by lazy {
        YouTubeHelper.createInfo(
            collaborationByline ?: videoAuthor, albumName, viewCountText, publishedTime
        )
    }
    /**
     * A collaboration's channels, as the byline shows them (e.g. "X and Y"). The author is the uploader alone.
     */
    private val collaborationByline by lazy {
        if (collaboratorList.isNotEmpty()) videoOwner?.title?.getText()?.takeIf { it.isNotBlank() } else null
    }
    private val videoAuthor by lazy { videoDetails?.getUserName() }
    private val subscriberCountItem by lazy { videoOwner?.getSubscriberCount() ?: collaboratorPanel?.getSubscribersCount() }
    private val videoAuthorImageUrl by lazy {
        (videoOwner?.getThumbnails() ?: channelOwner?.getThumbnails() ?: collaboratorPanel?.getThumbnails())?.getOptimalResThumbnailUrl()
    }
    private val suggestionList by lazy {
        // NOTE: the result also contains unnamed sections (new suggestions type)
        val list = suggestedSections
            ?.filter { it.getItemWrappers() != null }
            ?.mapIndexed { idx, it -> SuggestionsGroup(it).apply {
                // Replace "Up Next" with real playlist name
                if (idx == 0 && playlistInfo?.title != null) {
                    title = playlistInfo?.title
                }
                // Unnamed sections have space in names " ". Remove spaces to improve further parsing
                title = title?.trim()
            }}
        if (list?.isNotEmpty() == true)
            list
        else
            // In rare cases first chip item contains all shelfs
            suggestedSections?.firstOrNull()?.getChipItems()?.firstOrNull()?.run {
                val chipTitle = getTitle() // shelfs inside a chip aren't have a titles
                getShelfItems()?.map { it?.let { SuggestionsGroup(it).apply { title = title ?: chipTitle } } }
            }
    }

    private val albumName by lazy { videoMetadata?.getAlbumName() }

    private val viewCountText by lazy {
        videoMetadata?.getViewCountText() ?: videoMetadata?.getLongViewCountText()
    }

    private val publishedTime by lazy {  // absolute date (e.g 1 september 2019)
        videoMetadata?.getPublishedTime() ?: descriptionPanel?.getPublishDate()
    }

    private val publishedDateText by lazy { // relative date (e.g. 1 hour ago)
        videoMetadata?.getDateText() ?: videoDetails?.getPublishedTimeText()
    }

    private val videoIdItem by lazy {
        videoMetadata?.videoId ?: videoDetails?.videoId
    }

    private val isLiveStream by lazy {
        videoMetadata?.isLive() ?: (liveChatKeyItem != null)
    }

    private val playlistInfoItem by lazy {
        watchNextResult.getPlaylistInfo()?.let {
            object: PlaylistInfo {
                override fun getTitle() = it.title
                override fun getPlaylistId() = it.playlistId
                override fun isSelected() = false
                override fun getSize() = it.totalVideos ?: -1
                override fun getCurrentIndex() = it.currentIndex ?: -1
            }
        }
    }

    private val chapterList by lazy {
        watchNextResult.getChapters()?.map {
            object: ChapterItem {
                override fun getTitle() = it?.getTitle()
                override fun getStartTimeMs() = it?.getStartTimeMs() ?: -1
                override fun getCardImageUrl() = it?.getThumbnailUrl()
            }
        }
    }

    private val heatmapItem: Heatmap? by lazy {
        watchNextResult.getHeatmapMarkers()?.let { HeatmapImpl.from(it) }
    }

    private val notificationStateList by lazy {
        val currentId = notificationPreference?.getCurrentStateId()
        val result = notificationPreference?.getItems()?.mapNotNull {
            it?.let { NotificationStateImpl(it, currentId, channelId, params, isSubscribed) }
        }

        result?.forEach { it.allStates = result }

        result
    }

    private val likeCountItem by lazy {
        videoMetadata?.getLikeCountInt()?.let { ServiceHelper.prettyCount(it) } ?: descriptionPanel?.getLikeCount()
    }

    private val dislikeCountItem by lazy {
        // Fake count based on 'returnyoutubedislike' plugin algorithm
        videoMetadata?.getLikeCountInt()?.let { if (it > 0) ServiceHelper.prettyCount(it * 0.032) else null }
    }

    private val durationMsItem by lazy { ServiceHelper.timeTextToMillis(videoDetails?.getLengthText()) }

    private val badgeTextItem by lazy { videoDetails?.getLengthText() }

    /**
     * Usually one: "Made with AI" or "Auto-dubbed"
     */
    private val howThisWasMadeSections by lazy { descriptionPanel?.getHowThisWasMadeSections() ?: emptyList() }

    private val isAiLabelledItem by lazy { watchNextResult.isAiLabelled() }

    /**
     * The section's own words when it's the only one (the notice opens the description at it), else the notice's ("AI"):
     * nothing tells which of several sections is the label's
     */
    private val aiLabelNoticeItem by lazy {
        if (isAiLabelledItem) {
            howThisWasMadeSections.singleOrNull()?.bodyHeader?.getText()?.takeIf { it.isNotBlank() } ?: watchNextResult.getAiNoticeText()
        } else {
            null
        }
    }

    private val howThisWasMadeItem by lazy {
        howThisWasMadeSections
            .flatMapIndexed { index, section ->
                // The title once, over every section
                listOf(if (index == 0) section.sectionTitle?.getText() else null, section.bodyHeader?.getText(), section.bodyText?.getText())
            }
            .filter { !it.isNullOrBlank() }
            .joinToString("\n")
            .takeIf { it.isNotEmpty() }
    }

    override fun getTitle(): String? {
        return videoTitle
    }

    override fun getSecondTitle(): CharSequence? {
        return videoSecondTitle
    }

    override fun getDescription(): String? {
        return videoDescription
    }

    override fun getAuthor(): String? {
        return videoAuthor
    }

    override fun getAuthorImageUrl(): String? {
        return videoAuthorImageUrl
    }

    override fun getViewCount(): String? {
        return viewCountText
    }

    override fun getPublishedDate(): String? {
        return publishedTime
    }

    override fun getVideoId(): String? {
        return videoIdItem
    }

    override fun getNextVideo(): MediaItem? {
        return nextMediaItem
    }

    override fun getShuffleVideo(): MediaItem? {
        return shuffleMediaItem
    }

    override fun isSubscribed(): Boolean {
        return isSubscribedOverrideItem ?: isSubscribedItem
    }

    override fun getParams(): String? {
        return paramsItem
    }

    override fun isLive(): Boolean {
        return isLiveStream
    }

    override fun getLiveChatKey(): String? {
        return liveChatKeyItem
    }

    override fun getCommentsKey(): String? {
        return commentsKeyItem
    }

    override fun getCommentCount(): String? {
        return commentCountItem
    }

    override fun getMembersLabel(): String? {
        return videoMetadata?.getMembersLabel()
    }

    override fun isUpcoming(): Boolean {
        return isUpcomingItem
    }

    override fun getChannelId(): String? {
        return channelIdItem
    }

    override fun getPercentWatched(): Int {
        return percentWatchedItem
    }

    override fun getLikeStatus(): Int {
        // YouTube tells about the rating given in the app only a while after it's saved
        return ActionsServiceWrapper.getRecentLikeStatus(videoIdItem) ?: likeStatusItem
    }

    override fun getLikeCount(): String? {
        return likeCountItem
    }

    override fun getDislikeCount(): String? {
        return dislikeCountItem
    }

    override fun getSubscriberCount(): String? {
        return subscriberCountItem
    }

    override fun getCollaborators(): List<Collaborator> {
        return collaboratorList
    }

    override fun getSuggestions(): List<MediaGroup?>? {
        return suggestionList
    }

    override fun getPlaylistInfo(): PlaylistInfo? {
        return playlistInfoItem
    }

    override fun getChapters(): List<ChapterItem>? {
        return chapterList
    }

    override fun getHeatmap(): Heatmap? {
        return heatmapItem
    }

    override fun getNotificationStates(): List<NotificationState?>? {
        return notificationStateList
    }

    override fun getDurationMs(): Long {
        return durationMsItem
    }

    override fun getBadgeText(): String? {
        return badgeTextItem
    }

    override fun isAiLabelled(): Boolean {
        return isAiLabelledItem
    }

    override fun getAiLabelNotice(): String? {
        return aiLabelNoticeItem
    }

    override fun getHowThisWasMade(): String? {
        return howThisWasMadeItem
    }
}
