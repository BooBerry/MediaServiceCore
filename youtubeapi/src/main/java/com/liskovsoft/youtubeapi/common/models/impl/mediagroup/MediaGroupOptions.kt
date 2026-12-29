package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData

internal class MediaGroupOptions private constructor(val removeShorts: Boolean = false,
                                      val removeLive: Boolean = false,
                                      val removeUpcoming: Boolean = false,
                                      val removeWatched: Boolean = false,
                                      val removeMixes: Boolean = false,
                                      val removeStations: Boolean = false,
                                      val groupType: Int,
                                      val enableLegacyUI: Boolean = false,
                                      val part: FeedPart = FeedPart.ALL,
                                      val playlistsByTitle: Boolean = true) {
    val clientTV by lazy { if (enableLegacyUI) AppClient.TV_LEGACY else AppClient.TV }

    companion object {
        /**
         * @param part the row of a feed split by kind the group is (see BrowseService2.getHistoryRows)
         * @param playlistsByTitle the Playlists section by title, or as YouTube gives it, the latest edited first
         * (see BrowseService2.getMyPlaylistsByLastEdited)
         */
        fun create(groupType: Int, part: FeedPart = FeedPart.ALL, playlistsByTitle: Boolean = true): MediaGroupOptions {
            val data = MediaServiceData.instance()
            // Not History: its shorts are a row of their own (see BrowseService2.getHistoryRows). Not a grid of shorts (e.g. the
            // Videos/Shorts toggle of Channels): it shows them whatever Hide content hides in its section.
            val removeShorts = part != FeedPart.SHORTS && (
                    (MediaGroup.TYPE_SUBSCRIPTIONS == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_SUBSCRIPTIONS))
                    || (MediaGroup.TYPE_HOME == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_HOME))
                    || (MediaGroup.TYPE_CHANNEL == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_CHANNEL))
                    || (MediaGroup.TYPE_CHANNEL_UPLOADS == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_CHANNEL))
                    || (MediaGroup.TYPE_SEARCH == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_SEARCH))
                    || (MediaGroup.TYPE_NEWS == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_NEWS))
                    || (MediaGroup.TYPE_GAMING == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_GAMING))
                    || (MediaGroup.TYPE_MUSIC == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_MUSIC))
                    || (MediaGroup.TYPE_SPORTS == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_SPORTS))
                    || (MediaGroup.TYPE_LIVE == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_LIVE))
                    || (MediaGroup.TYPE_MY_VIDEOS == groupType && data.isContentHidden(MediaServiceData.CONTENT_SHORTS_MY_VIDEOS)))
            val removeLive = (MediaGroup.TYPE_SUBSCRIPTIONS == groupType && data.isContentHidden(MediaServiceData.CONTENT_STREAMS_SUBSCRIPTIONS))
            val removeUpcoming = (MediaGroup.TYPE_SUBSCRIPTIONS == groupType && data.isContentHidden(MediaServiceData.CONTENT_UPCOMING_SUBSCRIPTIONS)) ||
                    (MediaGroup.TYPE_CHANNEL == groupType && data.isContentHidden(MediaServiceData.CONTENT_UPCOMING_CHANNEL)) ||
                    (MediaGroup.TYPE_CHANNEL_UPLOADS == groupType && data.isContentHidden(MediaServiceData.CONTENT_UPCOMING_CHANNEL)) ||
                    (MediaGroup.TYPE_HOME == groupType && data.isContentHidden(MediaServiceData.CONTENT_UPCOMING_HOME))
            val removeWatched = (MediaGroup.TYPE_SUBSCRIPTIONS == groupType && data.isContentHidden(MediaServiceData.CONTENT_WATCHED_SUBSCRIPTIONS)) ||
                    (MediaGroup.TYPE_HOME == groupType && data.isContentHidden(MediaServiceData.CONTENT_WATCHED_HOME))
            // Every section: the legacy groups hide them the same (see YouTubeHelper#filterIfNeeded)
            val removeMixes = data.isContentHidden(MediaServiceData.CONTENT_MIXES)
            // Every section, as the mixes. Not the legacy groups: their tiles don't tell a station from a live stream.
            val removeStations = data.isContentHidden(MediaServiceData.CONTENT_STATIONS)
            // NOTE: The modern grid ui contains shorts on a separate row
            // NOTE: The legacy ui subscriptions is out of order and cannot be fixed
            val isBrowseSection = groupType != MediaGroup.TYPE_SUGGESTIONS // legacy suggestions ui doesn't have chapters
            val enableLegacyUI = data.isLegacyUIEnabled && isBrowseSection

            return MediaGroupOptions(
                removeShorts,
                removeLive,
                removeUpcoming,
                removeWatched,
                removeMixes,
                removeStations,
                groupType,
                enableLegacyUI,
                part,
                playlistsByTitle
            )
        }
    }
}

/**
 * The items a row keeps of a feed that's split into rows by kind (e.g. History: its videos, then its shorts)
 */
internal enum class FeedPart {
    ALL, VIDEOS, SHORTS
}