package com.liskovsoft.youtubeapi.channelgroups.models

import com.liskovsoft.googleapi.youtubedata3.impl.ItemMetadata
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup.Item
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.helpers.DateHelper
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryService

private const val ITEM_DELIM = "&ci;"
private const val VIDEO_THUMBNAIL_URL = "https://i.ytimg.com/vi/%s/hqdefault.jpg"

internal data class ItemImpl @JvmOverloads constructor(
    private val channelId: String? = null,
    private val title: String? = null,
    private val iconUrl: String? = null,
    private val videoId: String? = null,
    private val subtitle: CharSequence? = null,
    private val badge: String? = null,
    private val likeCount: Int = -1,
    /**
     * The publish time (ms) of the video, -1 when it isn't known. The age on its card comes from it, not from [subtitle], whose
     * age (e.g. "2 minutes ago") and view count are the ones of the time it was saved (see PlaylistItemInfo).
     */
    val publishedMs: Long = -1,
    /**
     * The channel's name, for the card along with the age. Null when it isn't known: the card shows [subtitle] then.
     */
    val author: String? = null,
): Item {
    override fun getTitle(): String? {
        return title
    }

    /**
     * A video kept without an image (e.g. added to a playlist of this device from the player, or a link of a playlists file) has the
     * thumbnail it has now, there as long as the video is (as the app's cards fall back to, see CardImageUrls). Its playlist's card in
     * the Playlists section, which has no video of its own, takes its first video's (see BrowseService2Wrapper.getCachedPlaylists).
     * The item is saved as it came, without it (see toString).
     */
    override fun getIconUrl(): String? {
        return iconUrl ?: videoId?.let { String.format(VIDEO_THUMBNAIL_URL, it) }
    }

    override fun getChannelId(): String? {
        return channelId
    }

    override fun getVideoId(): String? {
        return videoId
    }

    override fun getSubtitle(): CharSequence? {
        return subtitle
    }

    override fun getBadge(): String? {
        return badge
    }

    override fun getLikeCount(): Int {
        return likeCount
    }

    override fun toString(): String {
        return Helpers.merge(ITEM_DELIM, title, iconUrl, channelId, videoId, subtitle, badge, likeCount, publishedMs, author)
    }

    override fun equals(other: Any?): Boolean {
        if (other is Item) {
            return other.channelId == channelId && other.videoId == videoId
        }

        return super.equals(other)
    }

    override fun hashCode(): Int {
        return super.hashCode()
    }

    companion object {
        @JvmStatic
        fun fromString(spec: String?): Item? {
            if (spec == null)
                return null

            val split = Helpers.split(spec, ITEM_DELIM)

            val title = Helpers.parseStr(split, 0)
            val groupIconUrl = Helpers.parseStr(split, 1)
            val channelId = Helpers.parseStr(split, 2)
            val videoId = Helpers.parseStr(split, 3)
            val subtitle = Helpers.parseStr(split, 4)
            val badge = Helpers.parseStr(split, 5)
            val likeCount = Helpers.parseInt(split, 6, -1)
            // Saved before they were kept: not there
            val publishedMs = Helpers.parseLong(split, 7, -1)
            val author = Helpers.parseStr(split, 8)

            if (channelId == null && videoId == null) {
                return null
            }

            return ItemImpl(channelId, title, groupIconUrl, videoId, subtitle, badge, likeCount, publishedMs, author)
        }

        @JvmStatic
        fun fromMetadata(metadata: ItemMetadata): Item {
            val secondTitle = ServiceHelper.createInfo(metadata.channelTitle, DateHelper.toShortDate(metadata.publishedAt, true, true, false))
            val badge = ServiceHelper.convertIsoDurationToHHMMSS(metadata.durationIso)
            return ItemImpl(metadata.channelId, metadata.title, metadata.cardImageUrl, metadata.videoId, secondTitle, badge,
                publishedMs = metadata.publishedAt?.let { VideoCategoryService.parseDateMs(it) } ?: -1, author = metadata.channelTitle)
        }

        @JvmStatic
        fun fromMediaItem(mediaItem: MediaItem): Item {
            return ItemImpl(mediaItem.channelId, mediaItem.title, mediaItem.cardImageUrl, mediaItem.videoId, mediaItem.secondTitle, mediaItem.badgeText,
                author = mediaItem.author)
        }
    }
}
