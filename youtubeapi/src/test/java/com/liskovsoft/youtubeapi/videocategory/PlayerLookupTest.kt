package com.liskovsoft.youtubeapi.videocategory

import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.youtubeapi.common.FakeNetworkRule
import com.liskovsoft.youtubeapi.common.FakeNetworkRule.Companion.answer
import com.liskovsoft.youtubeapi.common.FakeNetworkRule.Companion.readBody
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * The category, the date and the live stream told by the player (no Data API key), whose requests YouTube's bot check may refuse.
 * The answers are the parts read of the ones it gave on 2026-12-28.
 */
@RunWith(RobolectricTestRunner::class)
class PlayerLookupTest {
    /**
     * Client name (see X-Youtube-Client-Name) -> its answer
     */
    private val answers = mutableMapOf(MUSIC to VIDEO_ON_MUSIC, WEB to VIDEO_ON_WEB, SIMPLY to VIDEO_ON_SIMPLY)
    @get:Rule
    val network = FakeNetworkRule { answer(it, 200, answers.getValue(clientOf(it))) }

    @Before
    fun setUp() {
        VideoCategoryService.setVideoCategoryApi(network.retrofit.create(VideoCategoryApi::class.java))
    }

    @After
    fun tearDown() {
        VideoCategoryService.setVideoCategoryApi(RetrofitHelper.create(VideoCategoryApi::class.java))
    }

    @Test
    fun eachLookupIsOneRequestAsTheClientThatIsRefusedLeast() {
        assertEquals("Sports", category())
        assertAsked(MUSIC)
        assertEquals(PUBLISHED_MS, date())
        assertAsked(MUSIC)
        assertEquals(VideoCardDetails("World Climbing", 229_845, PUBLISHED_MS), cardDetails())
        assertAsked(MUSIC)
        assertEquals(true, streamed())
        assertAsked(SIMPLY)
    }

    /**
     * Nor with the playback's own data: YouTube's player JS would be loaded first
     */
    @Test
    fun theAccountIsNotSent() {
        category()
        streamed()

        for (request in network.asked) {
            val body = readBody(request)

            assertNull(request.header("Authorization"))
            assertEquals(FakeNetworkRule.VISITOR, request.header("X-Goog-Visitor-Id"))
            assertTrue(body, body.contains(VIDEO_ID))
            assertFalse(body, body.contains("signatureTimestamp") || body.contains("\"cpn\""))
        }
    }

    @Test
    fun theNextClientIsAskedWhenOneIsRefused() {
        answers[MUSIC] = BOT_CHECK

        assertEquals("Sports", category())
        assertAsked(MUSIC, WEB)
        assertEquals(PUBLISHED_MS, date())
        assertAsked(MUSIC, WEB)
        assertEquals(VideoCardDetails("World Climbing", 229_845, PUBLISHED_MS), cardDetails())
        assertAsked(MUSIC, WEB)
    }

    /**
     * Left out, as after a failed request: it isn't told as a video without a category or a date, which isn't looked up again. The cards
     * wait for the lookups, so it isn't asked again at once either.
     */
    @Test
    fun aVideoEveryClientIsRefusedForIsUnknownAndLeftAloneForAWhile() {
        answers[MUSIC] = BOT_CHECK
        answers[WEB] = BOT_CHECK

        assertNull(category())
        assertAsked(MUSIC, WEB)
        assertNull(date())
        assertAsked(MUSIC, WEB)

        assertNull(category())
        assertNull(date())
        assertNull(cardDetails())
        assertAsked()

        // The other videos are asked, this one a while later
        VideoCategoryService.getCategories(listOf("jNQXAC9IVRw"))
        assertAsked(MUSIC, WEB)

        ShadowSystemClock.advanceBy(Duration.ofMinutes(10))
        answers[MUSIC] = VIDEO_ON_MUSIC

        assertEquals("Sports", category())
        assertAsked(MUSIC)
    }

    /**
     * It's the video's own answer: known, so it isn't looked up again. The private one's has the status of the bot check.
     */
    @Test
    fun aPrivateOrDeletedVideoHasNone() {
        for (json in listOf(PRIVATE, DELETED)) {
            answers[MUSIC] = json
            answers[WEB] = json
            answers[SIMPLY] = json

            assertEquals("", category())
            assertEquals(0L, date())
            assertEquals(VideoCardDetails(null, null, null), cardDetails())
            assertAsked(MUSIC, MUSIC, MUSIC)
            assertNull(streamed())
            assertAsked(SIMPLY)
        }
    }

    /**
     * It has the status of the bot check too
     */
    @Test
    fun anAgeRestrictedVideoIsKnown() {
        answers[MUSIC] = VIDEO_ON_MUSIC.replace("UNPLAYABLE", "LOGIN_REQUIRED")

        assertEquals("Sports", category())
        assertAsked(MUSIC)
    }

    /**
     * WEB_MUSIC says 1970 of a live or upcoming one
     */
    @Test
    fun theDateOfALiveStreamIsTheOtherClients() {
        answers[MUSIC] = VIDEO_ON_MUSIC.replace(PUBLISHED, "1969-12-31T16:00:00-08:00")

        assertEquals("Sports", category())
        assertAsked(MUSIC)
        assertEquals(PUBLISHED_MS, date())
        assertAsked(MUSIC, WEB)

        answers[WEB] = BOT_CHECK

        assertNull(date())
        assertAsked(MUSIC, WEB)
    }

    @Test
    fun aVideoNoClientHasTheDateOfHasNone() {
        answers[MUSIC] = """{"microformat": {"microformatDataRenderer": {"category": "Sports"}}}"""
        answers[WEB] = """{"microformat": {"playerMicroformatRenderer": {"category": "Sports"}}}"""

        assertEquals(0L, date())
        assertAsked(MUSIC, WEB)
    }

    private fun category(): String? = VideoCategoryService.getCategories(listOf(VIDEO_ID))[VIDEO_ID]?.category

    private fun date(): Long? = VideoCategoryService.getPublishedDates(listOf(VIDEO_ID))[VIDEO_ID]

    private fun cardDetails(): VideoCardDetails? = VideoCategoryService.getVideoCardDetails(listOf(VIDEO_ID), listOf(VIDEO_ID))[VIDEO_ID]

    private fun streamed(): Boolean? = VideoCategoryService.getStreamed(listOf(VIDEO_ID))[VIDEO_ID]

    /**
     * The clients asked since the last time
     */
    private fun assertAsked(vararg clients: String) {
        assertEquals(clients.toList(), network.asked.map { clientOf(it) })
        network.asked.clear()
    }

    private fun clientOf(request: Request): String = request.header("X-Youtube-Client-Name")!!

    private companion object {
        const val MUSIC = "67"
        const val WEB = "1"
        const val SIMPLY = "74"
        const val VIDEO_ID = "E7LO-FbOOFE" // World Climbing's "Women's Boulder final | Salt Lake City 2026", streamed
        const val PUBLISHED = "2026-10-18T20:24:55-07:00"
        const val PUBLISHED_MS = 1792380295000L

        // The author made up: it's the artist's name for a music channel (e.g. "Big Sean" of BigSeanVEVO)
        const val VIDEO_ON_MUSIC = """{"playabilityStatus": {"status": "UNPLAYABLE"},
            "videoDetails": {"author": "Climbing", "viewCount": "229845", "isLiveContent": true},
            "microformat": {"microformatDataRenderer": {"pageOwnerDetails": {"name": "World Climbing"}, "category": "Sports",
            "publishDate": "$PUBLISHED", "uploadDate": "$PUBLISHED"}}}"""
        const val VIDEO_ON_WEB = """{"playabilityStatus": {"status": "UNPLAYABLE"},
            "videoDetails": {"author": "World Climbing", "viewCount": "229845", "isLiveContent": true},
            "microformat": {"playerMicroformatRenderer": {"category": "Sports", "publishDate": "$PUBLISHED", "uploadDate": "$PUBLISHED"}}}"""
        const val VIDEO_ON_SIMPLY = """{"playabilityStatus": {"status": "UNPLAYABLE"},
            "videoDetails": {"author": "World Climbing", "viewCount": "229845", "isLiveContent": true}}"""
        const val BOT_CHECK = """{"playabilityStatus": {"status": "LOGIN_REQUIRED",
            "reason": "Melde dich an, damit wir sehen, dass du kein Bot bist"}}"""
        const val PRIVATE = """{"playabilityStatus": {"status": "LOGIN_REQUIRED", "reason": "Private video",
            "messages": ["This is a private video. Please sign in to verify that you may see it."]}}"""
        const val DELETED = """{"playabilityStatus": {"status": "ERROR", "reason": "Video unavailable"}}"""
    }
}
