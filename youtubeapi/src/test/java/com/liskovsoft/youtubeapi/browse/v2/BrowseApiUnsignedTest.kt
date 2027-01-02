package com.liskovsoft.youtubeapi.browse.v2

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.browse.v2.gen.*
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.googlecommon.common.helpers.tests.TestHelpers
import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper
import com.liskovsoft.youtubeapi.common.models.gen.getParams
import com.liskovsoft.youtubeapi.common.models.gen.getFeedbackEndpoint
import com.liskovsoft.youtubeapi.common.models.gen.getFeedbackToken
import com.liskovsoft.youtubeapi.common.models.gen.getFeedbackToken2
import com.liskovsoft.youtubeapi.common.models.gen.getTitle
import com.liskovsoft.youtubeapi.common.models.gen.getVideoId
import com.liskovsoft.youtubeapi.common.models.gen.isLive
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.MediaGroupOptions
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResultContinuation
import com.liskovsoft.youtubeapi.next.v2.gen.getItems
import com.liskovsoft.youtubeapi.next.v2.gen.getContinuationToken
import com.liskovsoft.youtubeapi.next.v2.gen.containsShorts
import com.liskovsoft.youtubeapi.next.v2.gen.getShelves
import com.liskovsoft.youtubeapi.track.TrackingService
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoApi
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoApiHelper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class BrowseApiUnsignedTest {
    /**
     * Authorization should be updated each hour
     */
    private lateinit var mService: BrowseApi

    private companion object {
        /**
         * A show, trailers and songs: a few kinds, none made for kids (those aren't kept in the history)
         */
        val WATCHED_VIDEOS = listOf(TestHelpers.VIDEO_ID_2, TestHelpers.VIDEO_ID_3, TestHelpers.VIDEO_ID_CAPTIONS,
            TestHelpers.VIDEO_ID_MUSIC_2, "dQw4w9WgXcQ")
        const val HOME_TRIES = 15
        const val HOME_TRY_MS = 2_000L
        var isHomeSetUp = false
    }

    @Before
    fun setUp() {
        // fix issue: No password supplied for PKCS#12 KeyStore
        // https://github.com/robolectric/robolectric/issues/5115
        System.setProperty("javax.net.ssl.trustStoreType", "JKS")
        ShadowLog.stream = System.out // catch Log class output
        mService = RetrofitHelper.create(BrowseApi::class.java)
        RetrofitOkHttpHelper.authHeaders.clear()
        RetrofitOkHttpHelper.disableCompression = true
    }

    @Test
    fun testThatHomeNotEmpty() {
        val videos = getHomeRows().flatMap { it.getItems() ?: emptyList() }.filter { it?.getVideoId() != null }

        assertTrue("Contains videos", videos.isNotEmpty())
        assertNotNull("Video has title", videos.first()?.getTitle())
    }

    @Test
    fun testThatHomeCanBeContinued() {
        val token = getHome()?.getContinuationToken()

        assertNotNull("Contains continuation token", token)

        val nextRows = getContinuationTV(token!!)?.getShelves()

        assertTrue("Next page contains videos", nextRows?.any { row -> row?.getItems()?.any { it?.getVideoId() != null } == true } == true)
    }

    /**
     * What "Not interested" needs: both tokens, or the menu they're asked with (see BaseMediaItem.getFeedbackEndpoint), which is what
     * the videos have
     */
    @Test
    fun testThatHomeContainsAllTokens() {
        val videos = getHomeRows().filter { it.shelfRenderer?.containsShorts() == false }.flatMap { it.getItems() ?: emptyList() }
            .filter { it?.getVideoId() != null }

        assertTrue("Contains videos", videos.isNotEmpty())
        videos.forEach {
            assertTrue("Video ${it?.getVideoId()} contains feedback tokens",
                it?.getFeedbackEndpoint() != null || (it?.getFeedbackToken() != null && it.getFeedbackToken2() != null))
        }
    }

    @Test
    fun testThatHomeContainsSections() {
        val rows = getHomeRows()

        assertTrue("Contains rows", rows.isNotEmpty())
        rows.forEach {
            assertFalse("Row contains title", it.getTitle().isNullOrEmpty())
            assertTrue("Row ${it.getTitle()} contains videos", it.getItems()?.any { item -> item?.getVideoId() != null } == true)
        }
    }

    @Test
    fun testThatHomeRowsCanBeContinued() {
        val rows = getHomeRows().filter { it.getContinuationToken() != null }

        assertTrue("Contains rows to continue", rows.isNotEmpty())
        rows.forEach {
            val nextPage = getContinuationTV(it.getContinuationToken()!!)

            assertTrue("Row ${it.getTitle()} continues", nextPage?.getItems()?.any { item -> item?.getVideoId() != null } == true)
        }
    }

    @Ignore("Doesn't contains chips")
    @Test
    fun testThatAltHomeNotEmpty() {
        val home = getAltHome()

        assertNotNull("Contains videos", home?.getItems()?.getOrNull(0))
    }

    @Test
    fun testThatSportsNotEmpty() {
        val sports = getSports()

        assertNotNull("Contains sections", sports?.getShelves())
        assertNotNull("Contains title", sports?.getShelves()?.firstOrNull()?.getTitle())
        assertNotNull("Contains content", sports?.getShelves()?.firstOrNull()?.getItems())
    }

    @Test
    fun testThatSportsCanBeContinued() {
        val nextPageKeys = getSports()?.getShelves()?.mapNotNull { it?.getContinuationToken() }

        assertTrue("Contains rows with a next page", !nextPageKeys.isNullOrEmpty())

        // How long a row is changes from one answer to the next: some end with their second page
        val isContinued = nextPageKeys!!.any {
            val nextPage = getContinuationTV(it)

            assertNotNull("Contains items", nextPage?.getItems()?.getOrNull(0))

            nextPage?.getContinuationToken() != null
        }

        assertTrue("Contains next token", isContinued)
    }

    @Ignore("Don't work anymore")
    @Test
    fun testThatGuideNotEmpty() {
        val guide = getGuide()

        assertTrue("Guide contains channels", guide?.getFirstSubs()?.isNotEmpty() == true)
        assertTrue("Guide collapse contains channels", guide?.getCollapsibleSubs()?.size ?: 0 > 20)
    }

    @Test
    fun testThatReelsNotEmpty() {
        val reel = getReel()

        testFirstReelResult(reel)
    }

    @Test
    fun testThatReelDetailsNotEmpty() {
        val reels = getReel()

        val continuation = getReelContinuation(reels?.getContinuationToken())

        testReelContinuation(continuation)

        val next = getReelContinuation(continuation?.getContinuationToken())

        testReelContinuation(next)
    }

    @Ignore("Don't work anymore")
    @Test
    fun testLikedMusicNotEmpty() {
        val likedMusic = getLikedMusic()

        assertNotNull("List not empty", likedMusic?.getItems())
        assertNotNull("List has title", likedMusic?.getTitle())
    }

    @Test
    fun testNewMusicNotEmpty() {
        val newMusic = getNewMusicAlbums()

        assertNotNull("List not empty", newMusic?.getItems())
        assertNotNull("List has title", newMusic?.getTitle())
    }

    @Test
    fun testThatChannelTabsNotEmpty() {
        val home = getChannelHome(TestHelpers.CHANNEL_ID_3)

        val firstTab = home?.getTabs()?.get(0)

        assertNotNull("Tab has param", firstTab?.getParams())
    }

    @Test
    fun testThatChannelVideosTabNotEmpty() {
        val videos = getChannelVideos("UC1vCu8GeDC7_UfY7PKqsAzg")

        assertTrue("Contains videos", videos?.getItems()?.size ?: 0 > 10)
        assertNotNull("Has continuation", videos?.getContinuationToken())
    }

    @Test
    fun testThatChannelLiveTabNotEmpty() {
        val videos = getChannelLive("UCjLdcql-zKjeviGljM1RMHA")

        assertTrue("Contains videos", videos?.getItems()?.filter { it?.isLive() == true }?.size ?: 0 > 1)
        assertNotNull("Has continuation", videos?.getContinuationToken())
    }

    @Test
    fun testThatChannelLiveTabEmpty() {
        val videos = getChannelLive(TestHelpers.CHANNEL_ID_3)

        assertTrue("Contains videos", videos?.getItems()?.filter { it?.isLive() == true }?.size ?: 0 == 0)
    }

    @Test
    fun testThatChannelHomeTabNotEmpty() {
        val result = getChannelHome(TestHelpers.CHANNEL_ID_2)

        val firstShelve = result?.getNestedShelves()?.get(0)
        //assertNotNull("Contains title", firstShelve?.getTitle())
        assertNotNull("Contains nested items", firstShelve?.getItems())
    }

    @Test
    fun testThatChannelReleasesTabNotEmpty() {
        val result = getChannelReleases(TestHelpers.CHANNEL_ID_3)

        val first = result?.getItems()?.getOrNull(0)

        assertNotNull("Contains title", result?.getTitle())
        assertNotNull("Contains items", first?.getTitle())
    }

    @Test
    fun testThatChannelVideosNotEmpty() {
        val channelId = "UCkjot4p29KLU0pwc0srHeGg" // Till Lindemann all videos

        val videos = getChannelVideos(channelId)

        assertTrue("Playlist not empty", (videos?.getItems()?.size ?: 0) > 0)
    }

    @Test
    fun testThatChannelVideosHasContinuation() {
        val channelId = "UCkjot4p29KLU0pwc0srHeGg" // Till Lindemann all videos

        val videos = getChannelVideos(channelId)

        assertNotNull("Playlist has continuation", videos?.getContinuationToken())

        checkContinuationWeb(videos?.getContinuationToken())
    }

    @Test
    fun testThatChannelSearchNotEmpty() {
        val channelId = TestHelpers.CHANNEL_ID_3

        val videos = getChannelSearch(channelId, "in the army now")

        assertTrue("Has content", (videos?.getItems()?.size ?: 0) > 5)
    }

    @Test
    fun testThatPlaylistNotEmpty() {
        // Starfield songs
        val channelId = "VLPL3irMzbdU-v1liRStfWBD9i9i3AvmLpY5"

        val videos = getChannelPlaylist(channelId)

        assertNotNull("Not empty", videos?.getItems())
        //assertNotNull("Has title", videos?.getTitle())
    }

    @Test
    fun testChannelTopicContinuation() {
        // World of tanks recently uploaded
        val browse = mService.getBrowseResult(BrowseApiHelper.getChannelQuery(AppClient.WEB, "UC1dGjtlDiiDM0gc_ghB1nTQ", "EgZyZWNlbnQ%3D"))

        val result = RetrofitHelper.get(browse)

        assertTrue("Topic has continuation token", result?.getContinuationToken() != null)

        val continuation =
            mService.getContinuationResult(BrowseApiHelper.getContinuationQuery(AppClient.WEB, result?.getContinuationToken()!!))

        val continuationResult = RetrofitHelper.get(continuation)

        assertTrue("Topic can be continued", continuationResult?.getItems() != null)
    }

    private fun testReelContinuation(continuation: ReelContinuationResult?) {
        val firstEntry = continuation?.getItems()?.getOrNull(0)
        val details = getReelDetails(firstEntry?.videoId, firstEntry?.params)

        assertNotNull("Contains continuation", continuation?.getContinuationToken())

        testReelWatchEndpoint(firstEntry)
        testReelResult(details)
    }

    private fun testFirstReelResult(details: ReelResult?) {
        // Not present
        assertNotNull("Contains video id", details?.getVideoId())
        assertNotNull("Contains thumbs", details?.getThumbnails())
        assertNotNull("Contains title", details?.getTitle())
        assertNotNull("Contains subtitle", details?.getSubtitle())
        assertNotNull("Contains continuation", details?.getContinuationToken())
        //assertNotNull("Contains feedback", details?.getFeedbackTokens()?.firstOrNull())
    }

    private fun testReelWatchEndpoint(firstEntry: ReelWatchEndpoint?) {
        assertNotNull("Contains video id", firstEntry?.getVideoId())
        assertNotNull("Contains thumbs", firstEntry?.getThumbnails())
    }

    private fun testReelResult(details: ReelResult?) {
        // Not present
        assertNotNull("Contains title", details?.getTitle())
        assertNotNull("Contains subtitle", details?.getSubtitle())
        //assertNotNull("Contains feedback", details?.getFeedbackTokens()?.firstOrNull())
    }

    private fun checkContinuationWeb(token: String?, checkNextToken: Boolean = false) {
        val continuationResult = mService.getContinuationResult(BrowseApiHelper.getContinuationQuery(AppClient.WEB, token!!))

        val continuation = RetrofitHelper.get(continuationResult)

        assertNotNull("Contains items", continuation?.getItems()?.getOrNull(0))

        if (checkNextToken) {
            assertNotNull("Contains next token", continuation?.getContinuationToken())
        }
    }

    private fun getContinuationTV(token: String): WatchNextResultContinuation? {
        val continuationResult = mService.getContinuationResultTV(BrowseApiHelper.getContinuationQuery(AppClient.TV, token))

        return RetrofitHelper.get(continuationResult)
    }

    private fun getSubscriptions(): BrowseResult? {
        val subsResult = mService.getBrowseResult(BrowseApiHelper.getSubscriptionsQuery(AppClient.WEB))

        return RetrofitHelper.get(subsResult)
    }

    private fun getHomeRows(): List<Shelf> = getHome()?.getShelves()?.filterNotNull() ?: emptyList()

    /**
     * As the app asks for it (see BrowseService2.getHome). Signed out, it has no rows till the visitor has watched something ("Make
     * YouTube your own"), so a few videos are watched first, once for the class. The rows come 2-12 s later.
     */
    private fun getHome(): BrowseResultTV? {
        var home = loadHome()

        if (home?.getShelves().isNullOrEmpty() && !isHomeSetUp) {
            isHomeSetUp = true
            WATCHED_VIDEOS.forEach { watch(it) }
        }

        var tries = 0
        while (home?.getShelves().isNullOrEmpty() && tries++ < HOME_TRIES) {
            Thread.sleep(HOME_TRY_MS)
            home = loadHome()
        }

        return home
    }

    private fun loadHome(): BrowseResultTV? =
        RetrofitHelper.get(mService.getBrowseResultTV(BrowseApiHelper.getHomeQuery(AppClient.TV)))

    /**
     * Half of the video, told to YouTube as the player does (see TrackingService). Its answer is of a client that needs no signature:
     * the library that decodes it runs on a device only.
     */
    private fun watch(videoId: String) {
        val client = AppClient.VISIONOS
        val videoInfo = RetrofitHelper.get(
            RetrofitHelper.create(VideoInfoApi::class.java).getVideoInfo(
                VideoInfoApiHelper.getVideoInfoQuery(client, videoId, null), AppService.instance().visitorData,
                client.userAgent, client.innerTubeName, client.clientVersion
            )
        )
        val lengthSec = videoInfo?.videoDetails?.lengthSeconds?.toFloatOrNull()

        assertNotNull("Video $videoId plays", lengthSec)

        TrackingService.instance().updateWatchTime(videoId, lengthSec!! / 2, lengthSec, videoInfo.eventId,
            videoInfo.visitorMonitoringData, videoInfo.ofParam, YouTubeHelper.generateCPNParameter2())
    }

    private fun getAltHome(): BrowseResult? {
        val homeResult = mService.getBrowseResultMobile(BrowseApiHelper.getHomeQuery(AppClient.MWEB))

        return RetrofitHelper.get(homeResult)
    }

    private fun getChannelSearch(channelId: String?, query: String?): BrowseResult? {
        val homeResult = mService.getBrowseResult(BrowseApiHelper.getChannelSearchQuery(AppClient.WEB, channelId!!, query!!))

        return RetrofitHelper.get(homeResult)
    }

    private fun getChannelVideos(channelId: String?): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getChannelVideosQuery(AppClient.WEB, channelId!!))

        return RetrofitHelper.get(result)
    }

    private fun getChannelLive(channelId: String?): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getChannelLiveQuery(AppClient.WEB, channelId!!))

        return RetrofitHelper.get(result)
    }

    private fun getChannelHome(channelId: String?): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getChannelHomeQuery(AppClient.WEB, channelId!!))

        return RetrofitHelper.get(result)
    }

    private fun getChannelReleases(channelId: String?): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getChannelReleasesQuery(AppClient.WEB, channelId!!))

        return RetrofitHelper.get(result)
    }

    private fun getChannelPlaylist(channelId: String?): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getChannelQuery(AppClient.WEB, channelId!!))

        return RetrofitHelper.get(result)
    }

    private fun getGuide(): GuideResult? {
        val guideResult = mService.getGuideResult(PostDataHelper.createQueryWeb(""))

        return RetrofitHelper.get(guideResult)
    }

    private fun getSports(): BrowseResultTV? {
        val kidsResult = mService.getBrowseResultTV(BrowseApiHelper.getSportsQuery(AppClient.TV))

        return RetrofitHelper.get(kidsResult)
    }

    private fun getReel(): ReelResult? {
        val reelsResult = mService.getReelResult(BrowseApiHelper.getReelQuery())

        return RetrofitHelper.get(reelsResult)
    }

    private fun getLikedMusic(): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getLikedMusicQuery(AppClient.WEB))

        return RetrofitHelper.get(result)
    }

    private fun getNewMusicAlbums(): BrowseResult? {
        val result = mService.getBrowseResult(BrowseApiHelper.getNewMusicAlbumsQuery())

        return RetrofitHelper.get(result)
    }

    private fun getReelDetails(videoId: String?, params: String?): ReelResult? {
        val details = mService.getReelResult(BrowseApiHelper.getReelDetailsQuery(AppClient.WEB, videoId!!, params!!))

        return RetrofitHelper.get(details)
    }

    private fun getReelContinuation(sequenceParams: String?): ReelContinuationResult? {
        val continuation = mService.getReelContinuationResult(BrowseApiHelper.getReelContinuationQuery(AppClient.WEB, sequenceParams!!))

        return RetrofitHelper.get(continuation)
    }

    private fun getReelContinuation2(nextPageKey: String?): ReelContinuationResult? {
        val continuation = mService.getReelContinuationResult(BrowseApiHelper.getReelContinuation2Query(AppClient.WEB, nextPageKey!!))

        return RetrofitHelper.get(continuation)
    }

    private fun createOptions(groupType: Int = MediaGroup.TYPE_SUBSCRIPTIONS): MediaGroupOptions {
        return MediaGroupOptions.create(
            groupType = groupType
        )
    }
}