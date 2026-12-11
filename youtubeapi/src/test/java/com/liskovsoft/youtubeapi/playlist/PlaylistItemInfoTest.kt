package com.liskovsoft.youtubeapi.playlist

import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.browse.v2.BrowseService2Wrapper
import com.liskovsoft.youtubeapi.channelgroups.models.ItemGroupImpl
import com.liskovsoft.youtubeapi.channelgroups.models.ItemImpl
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistGroupServiceImpl
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistItemInfo
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import com.liskovsoft.youtubeapi.videocategory.VideoCardDetails
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale

private const val MINUTE_MS = 60 * 1_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS

/**
 * A playlist kept on this device saved each video with the text of its card then (e.g. "260 views • 2 minutes ago"), which never
 * changed: its cards said videos weeks old were minutes old. Now the age comes from the publish date kept with the video, found
 * when it's saved or, for the ones saved before, when the playlist is opened, and the view count is the one looked up then.
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistItemInfoTest {
    private val climbing = ItemGroupImpl.playlistGroupId("Climbing") { null }
    private val nowMs = System.currentTimeMillis()
    private val found = mutableMapOf<String, VideoCardDetails>()
    private val lookups = mutableListOf<Pair<List<String>, Collection<String>>>()
    private lateinit var mDefaultLocale: Locale

    @Before
    fun setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        PlaylistGroupServiceImpl.onDataSynced("")
        mDefaultLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        PlaylistItemInfo.resetForTesting { videoIds, playerVideoIds ->
            lookups.add(videoIds to playerVideoIds)
            found.filterKeys { it in videoIds }
        }
    }

    @After
    fun tearDown() {
        PlaylistGroupServiceImpl.onDataSynced("")
        PlaylistGroupServiceImpl.cachedItem = null
        PlaylistItemInfo.resetForTesting(VideoCategoryService::getVideoCardDetails)
        Locale.setDefault(mDefaultLocale)
    }

    @Test
    fun ageComesFromTheDateNotTheSavedText() {
        val item = ItemImpl(videoId = "video1", subtitle = "Chef • 260 views • 2 minutes ago", publishedMs = nowMs - 3 * DAY_MS, author = "Chef")

        assertEquals("Chef • 3 days ago", PlaylistItemInfo.getSecondTitle(item, null, nowMs).toString())
    }

    @Test
    fun lookedUpDetailsGiveTheViewCount() {
        val item = ItemImpl(videoId = "video1", subtitle = "Chef • 260 views • 2 minutes ago")
        val details = VideoCardDetails("Chef", 1_234_567, nowMs - 61 * DAY_MS)

        assertEquals("Chef • 1.2M views • 2 months ago", PlaylistItemInfo.getSecondTitle(item, details, nowMs).toString())
    }

    /**
     * Saved before the date was kept, and not found yet: the text it was saved with, as before
     */
    @Test
    fun withoutADateTheSavedText() {
        val item = ItemImpl(videoId = "video1", subtitle = "Chef • 260 views • 2 minutes ago")

        assertEquals("Chef • 260 views • 2 minutes ago", PlaylistItemInfo.getSecondTitle(item, null, nowMs).toString())
    }

    @Test
    fun ageReadsLikeYouTubes() {
        val ages = listOf(30 * 1_000L, 5 * MINUTE_MS, 3 * HOUR_MS, 2 * DAY_MS, 15 * DAY_MS, 45 * DAY_MS, 400 * DAY_MS)

        assertEquals(listOf("30 seconds ago", "5 minutes ago", "3 hours ago", "2 days ago", "2 weeks ago", "1 month ago", "1 year ago"),
            ages.map { PlaylistItemInfo.formatAge(nowMs - it, nowMs) })
        assertEquals(listOf("1 view", "260 views", "8.2K views"), listOf(1L, 260L, 8_200L).map { PlaylistItemInfo.formatViews(it) })
    }

    /**
     * Opened, the playlist's videos are looked up: the player only for the ones without a date. The dates and channels found are
     * kept with the videos, in their places, and read again with them.
     */
    @Test
    fun openingKeepsTheDatesFound() {
        restore(group(climbing, "Climbing",
            ItemImpl(videoId = "video1", title = "Pasta", subtitle = "Chef • 260 views • 2 minutes ago"),
            ItemImpl(videoId = "video2", title = "Bread", subtitle = "Baker • 9 views • 1 minute ago"),
            ItemImpl(videoId = "video3", title = "Soup", subtitle = "Cook • 5 views • 3 minutes ago", publishedMs = nowMs - 5 * DAY_MS,
                author = "Cook")))
        found["video1"] = VideoCardDetails("Chef", 1_234_567, nowMs - 10 * DAY_MS)

        val row = BrowseService2Wrapper.getCachedGroup(climbing, MediaGroup.TYPE_CHANNEL_UPLOADS)

        assertEquals(listOf("Chef • 1.2M views • 1 week ago", "Baker • 9 views • 1 minute ago", "Cook • 5 days ago"),
            row?.mediaItems?.map { it.secondTitle.toString() })
        assertEquals(listOf(listOf("video1", "video2", "video3") to listOf("video1", "video2")), lookups)

        restore(*PlaylistGroupServiceImpl.getPlaylistGroups().toTypedArray())
        val items = PlaylistGroupServiceImpl.findPlaylistGroup(climbing)?.items.orEmpty().map { it as ItemImpl }

        assertEquals(listOf("video1", "video2", "video3"), items.map { it.videoId })
        assertEquals(listOf(nowMs - 10 * DAY_MS, -1L, nowMs - 5 * DAY_MS), items.map { it.publishedMs })
        assertEquals(listOf("Chef", null, "Cook"), items.map { it.author })
    }

    /**
     * The card's channel is the channel by itself, also where the second line is the text the video was saved with: a search inside
     * the playlist (see getPlaylistVideos) and the channel's name on the card read it, not the first part of that text ("260 views").
     */
    @Test
    fun cardsHaveTheirChannel() {
        restore(group(climbing, "Climbing",
            ItemImpl(videoId = "video1", title = "Pasta", subtitle = "260 views • 2 minutes ago"),
            ItemImpl(videoId = "video2", title = "Bread", subtitle = "9 views • 1 minute ago"),
            ItemImpl(videoId = "video3", title = "Soup", subtitle = "5 views • 3 minutes ago", publishedMs = nowMs - 5 * DAY_MS,
                author = "Cook")))
        found["video1"] = VideoCardDetails("Chef", 1_234_567, nowMs - 10 * DAY_MS)

        val row = BrowseService2Wrapper.getCachedGroup(climbing, MediaGroup.TYPE_CHANNEL_UPLOADS)

        assertEquals(listOf("Chef", null, "Cook"), row?.mediaItems?.map { it.author })
    }

    /**
     * A search reads the videos as they were kept when the playlist was opened: no lookup again, which waits for the requests
     */
    @Test
    fun searchReadsTheKeptVideosWithoutLookingThemUp() {
        restore(group(climbing, "Climbing",
            ItemImpl(videoId = "video1", title = "Pasta", subtitle = "Chef • 260 views • 2 minutes ago"),
            ItemImpl(videoId = "video2", title = "Soup", subtitle = "Cook • 5 views • 3 minutes ago", publishedMs = nowMs - 5 * DAY_MS,
                author = "Cook")))
        found["video1"] = VideoCardDetails("Chef", 1_234_567, nowMs - 10 * DAY_MS)

        val videos = BrowseService2Wrapper.getPlaylistVideos(climbing)

        assertEquals(listOf("Pasta", "Soup"), videos?.mediaItems?.map { it.title })
        assertEquals(listOf(null, "Cook"), videos?.mediaItems?.map { it.author })
        assertEquals(listOf(climbing, climbing), videos?.mediaItems?.map { it.playlistId })
        assertEquals(emptyList<Pair<List<String>, Collection<String>>>(), lookups)
    }

    /**
     * Nothing to find, not a failure: a failure has no group (see ContentService.getPlaylistVideosObserve)
     */
    @Test
    fun searchOfAnEmptyPlaylistHasNoVideos() {
        restore(group(climbing, "Climbing"))

        assertEquals(emptyList<Any>(), BrowseService2Wrapper.getPlaylistVideos(climbing)?.mediaItems)
    }

    @Test
    fun savedVideoKeepsItsDate() {
        restore(group(climbing, "Climbing"))
        found["video1"] = VideoCardDetails("Chef", 5, nowMs - MINUTE_MS)
        PlaylistGroupServiceImpl.cachedItem = YouTubeMediaItem().apply {
            videoId = "video1"
            title = "Pasta"
            secondTitle = "Chef • 5 views • 1 minute ago"
            author = "Chef"
        }

        PlaylistServiceWrapper.instance().addToCachedPlaylist(climbing, "video1")

        val item = PlaylistGroupServiceImpl.findPlaylistGroup(climbing)?.items?.single() as ItemImpl
        assertEquals(nowMs - MINUTE_MS, item.publishedMs)
        assertEquals("Chef", item.author)
        assertEquals(listOf(listOf("video1") to listOf("video1")), lookups)
    }

    @Test
    fun savedBeforeTheDateWasKeptHasNone() {
        val item = ItemImpl.fromString("Pasta&ci;&ci;UCchef&ci;video1&ci;Chef • 2 days ago&ci;12:34&ci;-1") as ItemImpl

        assertEquals(-1L, item.publishedMs)
        assertNull(item.author)

        val saved = ItemImpl.fromString(item.copy(publishedMs = nowMs, author = "Chef").toString()) as ItemImpl

        assertEquals(nowMs, saved.publishedMs)
        assertEquals("Chef", saved.author)
    }

    private fun group(id: String, title: String, vararg items: ItemGroup.Item): ItemGroup =
        ItemGroupImpl(id, title, null, items.toMutableList(), null, onChange = {})

    private fun restore(vararg playlists: ItemGroup) {
        PlaylistGroupServiceImpl.onDataSynced(Helpers.mergeData(playlists.toList()))
    }
}
