package com.liskovsoft.youtubeapi.browse.v2

import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.channelfeed.ChannelFeedService
import com.liskovsoft.youtubeapi.channelgroups.ChannelGroupServiceImpl
import com.liskovsoft.youtubeapi.channelgroups.models.ItemGroupImpl
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.BaseMediaGroup
import com.liskovsoft.youtubeapi.playlist.PlaylistOrder
import com.liskovsoft.youtubeapi.playlist.PlaylistServiceWrapper
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistGroupServiceImpl
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistItemInfo
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import java.text.Collator

internal object BrowseService2Wrapper: BrowseService2() {
    override fun getSubscriptions(): MediaGroup? {
        val subscriptions = super.getSubscriptions()

        // The channels kept on the device are the selected account's: not another's (see YouTubeSignInService.callAs)
        if ((subscriptions == null || subscriptions.isEmpty) && YouTubeSignInService.instance().isSelectedAccountCall) {
            val channelIds = ChannelGroupServiceImpl.getSubscribedChannelIds()

            return channelIds?.let { ChannelFeedService.getFeed(it.toList(), MediaGroup.TYPE_SUBSCRIPTIONS) }
        }

        return subscriptions
    }

    override fun getSubscribedChannelIds(): List<String>? {
        val channelIds = if (YouTubeSignInService.instance().isSigned) super.getSubscribedChannelIds() else null

        if (channelIds != null) {
            return channelIds
        }

        // Signed out, all of them are kept on the device. Signed in, the ones seen in the player (see WatchNextService.getMetadata).
        // Only the selected account's (see getSubscriptions).
        return if (YouTubeSignInService.instance().isSelectedAccountCall)
            ChannelGroupServiceImpl.getSubscribedChannelIds()?.toList() ?: emptyList() else null
    }

    override fun getSubscribedChannelIdsByNewContent(): List<String>? {
        val isSigned = YouTubeSignInService.instance().isSigned
        val channelIds = if (isSigned) super.getSubscribedChannelIdsByNewContent() else null

        if (channelIds != null) {
            return channelIds
        }

        if (!YouTubeSignInService.instance().isSelectedAccountCall) {
            return null
        }

        // The ones kept on the device, as getSubscribedChannelIds gives them: they don't tell new content. Signed in, YouTube's couldn't
        // be read: none kept isn't none subscribed to, the failure says why (see RetrofitHelper.takeFailureReason)
        val kept = ChannelGroupServiceImpl.getSubscribedChannelIds()?.toList().orEmpty()

        return if (isSigned && kept.isEmpty()) null else kept
    }

    override fun getSubscribedChannels(): MediaGroup? {
        // Backup channels ones
        // Add each channel on subscribe
        return getCachedChannels(super.getSubscribedChannels())
    }

    override fun getSubscribedChannelsByName(): MediaGroup? {
        // Backup channels ones
        // Add each channel on subscribe
        return getCachedChannels(super.getSubscribedChannelsByName(), byName = true)
    }

    override fun getSubscribedChannelsWithIds(): MediaGroup? {
        // The channels kept on the device have their ids
        return getCachedChannels(super.getSubscribedChannelsWithIds())
    }

    override fun getSubscribedChannelsByNewContent(): MediaGroup? {
        // Backup channels ones
        // Add each channel on subscribe
        return getCachedChannels(super.getSubscribedChannelsByNewContent())
    }

    override fun getSubscribedChannelsByRelevance(): MediaGroup? {
        // The ones kept on the device when YouTube gives none (e.g. signed out), in the order they were subscribed to
        return getCachedChannels(super.getSubscribedChannelsByRelevance())
    }

    /**
     * YouTube's channels, or the ones kept on this device when it gives none (e.g. signed out), in the order they were subscribed to,
     * or by name, as YouTube gives its own for Alphabetically
     */
    internal fun getCachedChannels(subscribedChannels: MediaGroup?, byName: Boolean = false): MediaGroup? {
        if (subscribedChannels == null || subscribedChannels.isEmpty) {
            val channelGroup = ChannelGroupServiceImpl.getSubscribedChannelGroup()

            return if (channelGroup.isEmpty) null else channelGroup.let {
                val items = if (byName) Collator.getInstance().let { collator ->
                    it.items?.sortedWith(Comparator<ItemGroup.Item> { first, second -> collator.compare(first.title ?: "", second.title ?: "") })
                } else it.items

                YouTubeMediaGroup(MediaGroup.TYPE_CHANNEL_UPLOADS).apply {
                    mediaItems = items?.map {
                        YouTubeMediaItem().apply {
                            title = it.title
                            secondTitle = it.subtitle
                            channelId = it.channelId
                            cardImageUrl = it.iconUrl
                            badgeText = it.badge
                        }
                    }
                }
            }
        }

        // NOTE: Can't backup. ReloadPageKey cannot be used without an account.
        // The channels contain reloadPageKey instead of channelId field.

        return subscribedChannels
    }

    // Signed out, the ones kept on this device only: YouTube refuses the request (HTTP 401), and one that fails (e.g. a timeout) would
    // hide them (electriceel#299)
    override fun getMyPlaylists(): MediaGroup? {
        return getCachedPlaylists(if (YouTubeSignInService.instance().isSigned) super.getMyPlaylists() else null)
    }

    override fun getMyPlaylistsByLastEdited(): MediaGroup? {
        return getCachedPlaylists(if (YouTubeSignInService.instance().isSigned) super.getMyPlaylistsByLastEdited() else null, byTitle = false)
    }

    /**
     * YouTube's playlists and the ones kept on this device, separate playlists also when one of each has one title. Watch later and
     * Liked videos first, the rest by title, or as YouTube gives them, the ones kept on this device after YouTube's, and the ones a
     * video was added to in the app first of all (see PlaylistOrder).
     */
    internal fun getCachedPlaylists(myPlaylists: MediaGroup?, byTitle: Boolean = true): MediaGroup? {
        val playlistGroups = PlaylistGroupServiceImpl.getPlaylistGroups()
        if (playlistGroups.isNotEmpty()) {
            val result: MutableList<MediaItem> = myPlaylists?.mediaItems?.toMutableList() ?: mutableListOf()

            playlistGroups.forEach { group ->
                result.add(YouTubeMediaItem().apply {
                    title = group.title
                    cardImageUrl = group.items?.firstOrNull()?.iconUrl ?: group.iconUrl
                    playlistId = group.id
                    channelId = group.id
                    //reloadPageKey = group.id
                    badgeText = group.badge ?: "${group.items.size} videos"
                })
            }

            return YouTubeMediaGroup(myPlaylists?.type ?: MediaGroup.TYPE_USER_PLAYLISTS).apply {
                mediaItems = if (byTitle) PlaylistOrder.sort(result) else sortByEdit(result, playlistGroups)
            }
        }

        // YouTube's alone: its first page, the next ones as YouTube gives them (see BaseMediaGroup)
        if (!byTitle && myPlaylists is BaseMediaGroup) {
            myPlaylists.setMediaItems(sortByEdit(myPlaylists.mediaItems?.filterNotNull().orEmpty(), playlistGroups))
        }

        return myPlaylists
    }

    private fun sortByEdit(playlists: List<MediaItem>, playlistGroups: List<ItemGroup>): List<MediaItem> {
        return PlaylistOrder.sortByEdit(playlists, PlaylistServiceWrapper.instance().lastAdded, playlistGroups.mapTo(HashSet()) { it.id })
    }

    override fun getGroup(reloadPageKey: String, type: Int, title: String?): MediaGroup? {
        if (isPlaylistOnDevice(reloadPageKey)) {
            return getCachedGroup(reloadPageKey, type)
        }

        return super.getGroup(reloadPageKey, type, title) ?: getCachedGroup(reloadPageKey, type)
    }

    override fun getChannel(channelId: String?, params: String?): Pair<List<MediaGroup?>?, String?>? {
        if (isPlaylistOnDevice(channelId)) {
            return getCachedGroup(channelId, MediaGroup.TYPE_CHANNEL_UPLOADS)?.let { Pair(listOf(it), null) }
        }

        val channel = super.getChannel(channelId, params) ?: getCachedGroup(channelId, MediaGroup.TYPE_CHANNEL_UPLOADS)?.let { Pair(listOf(it), null) }

        // Signed out, the page is a visitor's, never subscribed: the subscriptions are the channels kept on the device
        // (see ActionsServiceWrapper.subscribe)
        if (channelId != null && !YouTubeSignInService.instance().isSigned) {
            val isSubscribed = ChannelGroupServiceImpl.getSubscribedChannelIds()?.contains(channelId) == true
            channel?.first?.forEach { (it as? BaseMediaGroup)?.setChannelSubscribed(isSubscribed) }
        }

        return channel
    }

    override fun getChannelAsGrid(channelId: String?): MediaGroup? {
        if (isPlaylistOnDevice(channelId)) {
            return getCachedGroup(channelId, MediaGroup.TYPE_CHANNEL_UPLOADS)
        }

        return super.getChannelAsGrid(channelId) ?: getCachedGroup(channelId, MediaGroup.TYPE_CHANNEL_UPLOADS)
    }

    /**
     * One kept on this device as its cards show it, without looking its videos up again: opening it did (see getCachedGroup).
     * YouTube's, else a copy kept here of one from before, as getChannel opens it.
     */
    override fun getPlaylistVideos(playlistId: String): MediaGroup? {
        if (PlaylistServiceWrapper.isCachedPlaylist(playlistId)) {
            return getPlaylistOnDevice(playlistId)
        }

        return super.getPlaylistVideos(playlistId) ?: getCachedGroup(playlistId, MediaGroup.TYPE_CHANNEL_UPLOADS, isRefreshed = false)
    }

    override fun getPlaylist(playlistId: String): MediaGroup? {
        if (isPlaylistOnDevice(playlistId)) {
            return getPlaylistOnDevice(playlistId)
        }

        return super.getPlaylist(playlistId)
    }

    /**
     * A playlist kept on this device by an id of its own, opened from here without asking YouTube, which doesn't know the id: each
     * opening waited for up to three requests that failed, and so did each row of the Playlists section. Not the entry of a copy of a
     * YouTube playlist from before, which has its YouTube id: YouTube's first (see getCachedGroup).
     */
    private fun isPlaylistOnDevice(id: String?): Boolean {
        // The playlists kept on the device are the selected account's: not another's (see YouTubeSignInService.callAs)
        return YouTubeSignInService.instance().isSelectedAccountCall && PlaylistServiceWrapper.isCachedPlaylist(id)
    }

    /**
     * An empty one has no group (see getCachedGroup): it has nothing to find, it didn't fail
     */
    private fun getPlaylistOnDevice(playlistId: String): MediaGroup {
        return getCachedGroup(playlistId, MediaGroup.TYPE_CHANNEL_UPLOADS, isRefreshed = false)
            ?: YouTubeMediaGroup(MediaGroup.TYPE_CHANNEL_UPLOADS).apply { mediaItems = emptyList() }
    }

    /**
     * A playlist kept on this device, by an id YouTube can't open. The entry of a copy of a YouTube playlist from before (e.g. pinned)
     * has its YouTube id: the copy is found by the id of its own now (see PlaylistGroupServiceImpl.separated).
     * @param isRefreshed its videos looked up as they are now (see PlaylistItemInfo.refresh), else as they were kept
     */
    internal fun getCachedGroup(reloadPageKey: String?, type: Int, isRefreshed: Boolean = true): MediaGroup? {
        val group = PlaylistGroupServiceImpl.findPlaylistGroup(reloadPageKey)
            ?: reloadPageKey?.let { PlaylistGroupServiceImpl.findPlaylistGroup(ItemGroupImpl.playlistCopyId(it)) }
        if (group != null && !group.isEmpty) {
            // The view counts and the ages as they are now, not as they were when the videos were saved
            val details = if (isRefreshed) PlaylistItemInfo.refresh(group) else emptyMap()
            val nowMs = System.currentTimeMillis()

            return YouTubeMediaGroup(type).apply {
                title = group.title
                isKeptOnDevice = true
                mediaItems = group.items?.map {
                    val itemDetails = it.videoId?.let { id -> details[id] }

                    YouTubeMediaItem().apply {
                        title = it.title
                        secondTitle = PlaylistItemInfo.getSecondTitle(it, itemDetails, nowMs)
                        // The channel by itself, not read from the second line: that one may be the text it was saved with
                        // (e.g. "260 views • 2 minutes ago"), without it
                        author = PlaylistItemInfo.getAuthor(it, itemDetails)
                        cardImageUrl = it.iconUrl
                        videoId = it.videoId
                        channelId = it.channelId
                        // Its id now: an edit of the playlist is kept here (see PlaylistServiceWrapper.isCachedPlaylist)
                        playlistId = group.id
                        badgeText = it.badge
                    }
                }
            }
        }

        return null
    }
}