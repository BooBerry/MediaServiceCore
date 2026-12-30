package com.liskovsoft.youtubeapi.next.v2

import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.youtubeapi.common.FakeNetworkRule
import com.liskovsoft.youtubeapi.common.FakeNetworkRule.Companion.answer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.SocketTimeoutException

/**
 * Who uploaded a video, from YouTube's /oembed: the app tells a collaboration by it. When there's no answer, the reason tells the
 * video's refusal from the network's.
 */
@RunWith(RobolectricTestRunner::class)
class UploaderNameTest {
    @get:Rule
    val network = FakeNetworkRule { oEmbed(it) }
    private val service = WatchNextService()
    // Its answer for a card of "LEGO and Marvel HQ"
    private var oEmbed: (Request) -> Response = {
        answer(it, 200, """{"title": "Avengers", "author_name": "LEGO", "author_url": "https://www.youtube.com/@LEGO", "type": "video"}""")
    }

    @Before
    fun setUp() {
        service.setWatchNextApi(network.retrofit.create(WatchNextApi::class.java))
    }

    @Test
    fun theUploaderIsOneRequestWithoutTheAccount() {
        assertEquals("LEGO", service.getUploaderName(VIDEO_ID))
        network.assertAsked("/oembed")

        val request = network.asked.single()
        assertEquals("https://www.youtube.com/watch?v=$VIDEO_ID", request.url.queryParameter("url"))
        assertNull(request.header("Authorization"))
    }

    @Test
    fun anAnswerWithoutTheNameIsNone() {
        for (json in listOf("""{"title": "Avengers"}""", """{"author_name": " "}""")) {
            oEmbed = { answer(it, 200, json) }

            assertNull(service.getUploaderName(VIDEO_ID))
            assertNull(RetrofitHelper.takeFailureReason())
        }
    }

    /**
     * No player request, unlike the title's: the app searches for the channels instead
     */
    @Test
    fun aRefusedVideoTellsItsCode() {
        for (code in listOf(401, 403, 404, 429)) {
            network.asked.clear()
            oEmbed = { answer(it, code, "Refused") }

            assertNull(service.getUploaderName(VIDEO_ID))
            network.assertAsked("/oembed")
            assertEquals("HTTP $code (www.youtube.com)", RetrofitHelper.takeFailureReason())
        }
    }

    /**
     * Google's "Sorry" page is an HTML page: it's every video's answer on that network
     */
    @Test
    fun aRefusedNetworkIsToldFromARefusedVideo() {
        oEmbed = {
            answer(it, 403, "").newBuilder().body("<html><body>We're sorry...</body></html>".toResponseBody("text/html; charset=UTF-8".toMediaType())).build()
        }

        assertNull(service.getUploaderName(VIDEO_ID))
        assertEquals("HTTP 403 automated queries (www.youtube.com)", RetrofitHelper.takeFailureReason())
    }

    @Test
    fun aLostConnectionFails() {
        oEmbed = { throw SocketTimeoutException("timeout") }

        assertThrows(IllegalStateException::class.java) { service.getUploaderName(VIDEO_ID) }
    }

    @Test
    fun noVideoIsNoRequest() {
        assertNull(service.getUploaderName(null))
        network.assertAsked()
    }

    private companion object {
        const val VIDEO_ID = "0ojJMO0TkU0"
    }
}
