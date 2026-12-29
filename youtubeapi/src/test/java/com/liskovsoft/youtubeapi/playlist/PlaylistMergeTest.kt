package com.liskovsoft.youtubeapi.playlist

import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.channelgroups.models.ItemGroupImpl
import com.liskovsoft.youtubeapi.channelgroups.models.ItemImpl
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistGroupServiceImpl
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

private const val MUSIC = "PLmusicplaylist00000000000000000000"

/**
 * Merging a playlist kept on this device into one on YouTube adds the videos that one hasn't yet, and nothing else: none twice,
 * none removed, and the one here stays (see PlaylistServiceWrapper.mergeCachedPlaylist)
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistMergeTest {
    private val climbing = ItemGroupImpl.playlistGroupId("Climbing") { null } // kept here only
    private val music = ItemGroupImpl.playlistGroupId("Music") { null } // kept here only, of the title of a YouTube one

    @Before
    fun setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        PlaylistGroupServiceImpl.onDataSynced("")
    }

    @After
    fun tearDown() {
        PlaylistGroupServiceImpl.onDataSynced("")
    }

    @Test
    fun addsOnlyTheVideosYouTubesHasnt() {
        val result = PlaylistServiceWrapper.getVideosToMerge(items("video1", "video2", "video3"), videos("video2"), emptyMap())

        assertEquals(listOf("video1", "video3"), result)
    }

    /**
     * As the playlist here has them, YouTube's order aside
     */
    @Test
    fun keepsTheOrderOfThePlaylistHere() {
        val result = PlaylistServiceWrapper.getVideosToMerge(items("video3", "video1", "video2"), videos("video9", "video1"), emptyMap())

        assertEquals(listOf("video3", "video2"), result)
    }

    /**
     * The playlist here has its newest first. YouTube dates each video with the time it's added: the newest is added last, so it's
     * the newest there too, and a playlist that shows the newest first (e.g. Watch later) shows them in this one's order.
     */
    @Test
    fun addsTheOldestFirst() {
        val videoIds = PlaylistServiceWrapper.getVideosToMerge(items("newest", "middle", "oldest"), videos(), emptyMap())

        assertEquals(listOf("oldest", "middle", "newest"), PlaylistServiceWrapper.getMergeOrder(videoIds))
    }

    @Test
    fun addsAVideoOnce() {
        val result = PlaylistServiceWrapper.getVideosToMerge(items("video1", "video2", "video1"), videos(), emptyMap())

        assertEquals(listOf("video1", "video2"), result)
    }

    @Test
    fun nothingWhenYouTubesHasThemAll() {
        val result = PlaylistServiceWrapper.getVideosToMerge(items("video1", "video2"), videos("video2", "video1", "video5"), emptyMap())

        assertEquals(emptyList<String>(), result)
    }

    /**
     * An item without a video id (e.g. a broken one) is skipped, as by Copy to YouTube, and so is a video of YouTube's without one
     */
    @Test
    fun skipsItemsWithoutAVideo() {
        val result = PlaylistServiceWrapper.getVideosToMerge(items("video1", null, "video2"), videos(null, "video2"), emptyMap())

        assertEquals(listOf("video1"), result)
    }

    /**
     * Into a playlist kept here too, of the title of a YouTube one or not: refused before anything is read or sent
     */
    @Test
    fun refusesAPlaylistKeptHereAsTheTarget() {
        restore(group(climbing, "Climbing", "video1"), group(music, "Music", "video2"))

        assertThrows(IllegalStateException::class.java) { PlaylistServiceWrapper.instance().mergeCachedPlaylist(climbing, music) }
        assertThrows(IllegalStateException::class.java) { PlaylistServiceWrapper.instance().mergeCachedPlaylist(climbing, null) }
        assertEquals(listOf("video1"), videoIds(climbing))
        assertEquals(listOf("video2"), videoIds(music))
    }

    @Test
    fun refusesAPlaylistThatIsntKeptHere() {
        assertThrows(IllegalStateException::class.java) { PlaylistServiceWrapper.instance().mergeCachedPlaylist(MUSIC, MUSIC) }
    }

    private fun items(vararg videoIds: String?): List<ItemGroup.Item> = videoIds.map { ItemImpl(videoId = it, title = it) }

    private fun videos(vararg videoIds: String?): List<MediaItem> = videoIds.map { YouTubeMediaItem().apply { this.videoId = it } }

    private fun group(id: String, title: String, vararg videoIds: String): ItemGroup =
        ItemGroupImpl(id, title, null, videoIds.map { ItemImpl(videoId = it, title = it) }.toMutableList<ItemGroup.Item>(), null,
            onChange = {})

    private fun restore(vararg playlists: ItemGroup) {
        PlaylistGroupServiceImpl.onDataSynced(Helpers.mergeData(playlists.toList()))
    }

    private fun videoIds(playlistId: String): List<String?>? =
        PlaylistGroupServiceImpl.findPlaylistGroup(playlistId)?.items?.map { it.videoId }
}
