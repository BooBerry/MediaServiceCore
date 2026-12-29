package com.liskovsoft.youtubeapi.next.v2

import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.youtubeapi.common.FakeNetworkRule
import com.liskovsoft.youtubeapi.common.FakeNetworkRule.Companion.answer
import com.liskovsoft.youtubeapi.common.FakeNetworkRule.Companion.readBody
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryApi
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryService
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ConnectException
import java.net.SocketTimeoutException

/**
 * The title as the channel wrote it: YouTube's /oembed tells it, the player response for the videos it refuses (e.g. WKartru6lyA).
 * When neither does, the reason tells the app when to ask again.
 */
@RunWith(RobolectricTestRunner::class)
class UnlocalizedTitleTest {
    @get:Rule
    val network = FakeNetworkRule { if (isPlayer(it)) player(it) else oEmbed(it) }
    private val service = WatchNextService()
    private var oEmbed: (Request) -> Response = { answer(it, 401, "Unauthorized") }
    private var player: (Request) -> Response = { answer(it, 200, PLAYER) }

    @Before
    fun setUp() {
        service.setWatchNextApi(network.retrofit.create(WatchNextApi::class.java))
        VideoCategoryService.setVideoCategoryApi(network.retrofit.create(VideoCategoryApi::class.java))
    }

    @After
    fun tearDown() {
        VideoCategoryService.setVideoCategoryApi(RetrofitHelper.create(VideoCategoryApi::class.java))
    }

    @Test
    fun theTitleOfAVideoYouTubeAnswersForIsOneRequest() {
        oEmbed = { answer(it, 200, """{"title": "Me at the zoo", "author_name": "jawed"}""") }

        assertEquals("Me at the zoo", service.getUnlocalizedTitle(VIDEO_ID))
        network.assertAsked("/oembed")
    }

    @Test
    fun aRefusedVideoHasThePlayersTitle() {
        for (code in listOf(400, 401, 403, 404)) {
            network.asked.clear()
            oEmbed = { answer(it, code, "Refused") }

            assertEquals("HTTP $code", TITLE, service.getUnlocalizedTitle(VIDEO_ID))
            network.assertAsked("/oembed", "/youtubei/v1/player")
            // The refusal isn't told of a title that was found
            assertNull(RetrofitHelper.takeFailureReason())
        }
    }

    /**
     * An upcoming one: /oembed answers for it, without a title
     */
    @Test
    fun aVideoAnsweredWithoutATitleHasThePlayersTitle() {
        oEmbed = { answer(it, 200, """{"type": "video", "version": "1.0", "provider_name": "YouTube"}""") }

        assertEquals(TITLE, service.getUnlocalizedTitle(VIDEO_ID))
        network.assertAsked("/oembed", "/youtubei/v1/player")

        player = { answer(it, 200, """{"playabilityStatus": {"status": "ERROR"}}""") }

        assertNull(service.getUnlocalizedTitle(VIDEO_ID))
        assertNull(RetrofitHelper.takeFailureReason())
    }

    /**
     * Not the WEB client: the bot check stops it now and then, and its answer has no title then. Without the account: the lookup
     * shouldn't touch it.
     */
    @Test
    fun thePlayerIsAskedAsTheSimplyClientWithoutTheAccount() {
        service.getUnlocalizedTitle(VIDEO_ID)

        val request = network.asked.last()
        val body = readBody(request)

        assertTrue(body, body.contains(VIDEO_ID) && body.contains("\"TVHTML5_SIMPLY\""))
        assertEquals("74", request.header("X-Youtube-Client-Name"))
        assertEquals("1.0", request.header("X-Youtube-Client-Version"))
        assertEquals(FakeNetworkRule.VISITOR, request.header("X-Goog-Visitor-Id"))
        assertNull(request.header("Authorization"))
        // They'd load YouTube's player JS first: seconds, on a box that just started
        assertFalse(body, body.contains("signatureTimestamp") || body.contains("\"cpn\""))
    }

    /**
     * E.g. a private video: the player answers, without a title. The app is told of the refusal, and leaves the video alone for a while.
     */
    @Test
    fun aVideoWithoutATitleIsToldAsRefused() {
        oEmbed = { answer(it, 403, "Forbidden") }

        for (json in listOf("""{"playabilityStatus": {"status": "LOGIN_REQUIRED"}}""", """{"videoDetails": {"title": " "}}""")) {
            player = { answer(it, 200, json) }

            assertNull(service.getUnlocalizedTitle(VIDEO_ID))
            assertEquals("HTTP 403 (www.youtube.com)", RetrofitHelper.takeFailureReason())
        }
    }

    /**
     * The video may have a title yet: it's asked again as soon as after such a failure of the first request
     */
    @Test
    fun aFailedPlayerRequestTellsItsOwnFailure() {
        player = { answer(it, 429, "Too many requests") }

        assertNull(service.getUnlocalizedTitle(VIDEO_ID))
        assertEquals("HTTP 429 (www.youtube.com)", RetrofitHelper.takeFailureReason())

        player = { throw ConnectException("Connection refused") }

        assertNull(service.getUnlocalizedTitle(VIDEO_ID))
        assertEquals("refused (www.youtube.com)", RetrofitHelper.takeFailureReason())

        player = { throw SocketTimeoutException("timeout") }

        assertThrows(IllegalStateException::class.java) { service.getUnlocalizedTitle(VIDEO_ID) }
    }

    /**
     * They tell nothing about the video: the player isn't asked on top
     */
    @Test
    fun aBusyServerOrALostConnectionIsNoRefusal() {
        for (code in listOf(429, 500, 503)) {
            oEmbed = { answer(it, code, "Busy") }

            assertNull(service.getUnlocalizedTitle(VIDEO_ID))
            assertEquals("HTTP $code (www.youtube.com)", RetrofitHelper.takeFailureReason())
        }

        oEmbed = { throw ConnectException("Connection refused") }

        assertNull(service.getUnlocalizedTitle(VIDEO_ID))
        assertEquals("refused (www.youtube.com)", RetrofitHelper.takeFailureReason())

        oEmbed = { throw SocketTimeoutException("timeout") }

        assertThrows(IllegalStateException::class.java) { service.getUnlocalizedTitle(VIDEO_ID) }
        assertTrue(network.asked.none { isPlayer(it) })
    }

    @Test
    fun noVideoIsNoRequest() {
        assertNull(service.getUnlocalizedTitle(null))
        network.assertAsked()
    }

    private fun isPlayer(request: Request): Boolean = request.url.encodedPath.endsWith("/player")

    private companion object {
        const val VIDEO_ID = "WKartru6lyA"
        const val TITLE = "Inside the IRA's War Against Britain | Full Documentary"

        // The parts read of its answer in German, whose cards have "Im Inneren des Krieges der IRA gegen Großbritannien | Komplette
        // Dokumentation"
        const val PLAYER = """{"playabilityStatus": {"status": "UNPLAYABLE"}, "videoDetails": {"videoId": "$VIDEO_ID", "title": "$TITLE"}}"""
    }
}
