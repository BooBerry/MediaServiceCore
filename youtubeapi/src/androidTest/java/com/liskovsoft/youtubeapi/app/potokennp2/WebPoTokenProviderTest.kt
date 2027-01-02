package com.liskovsoft.youtubeapi.app.potokennp2

import androidx.test.platform.app.InstrumentationRegistry
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.googlecommon.common.helpers.tests.TestHelpers
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.app.potokennp2.generators.PoTokenWebView3
import com.liskovsoft.youtubeapi.app.potokennp2.generators.PoTokenWebView4
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import org.junit.Assert
import org.junit.Before
import org.junit.Test

private const val VIDEO_ID = "K04WmBtVsOs"
/**
 * Of a whole one: 116-216 characters, another length each time (a cold start one, which BotGuard didn't make, is shorter)
 */
private const val MIN_TOKEN_LENGTH = 100

class WebPoTokenProviderTest {
    @Before
    fun setUp() {
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
        WebPoTokenProvider.reset()
    }

    @Test
    fun testWebPoTokenIsNotEmpty() {
        assertWebPoTokenIsNotEmpty()
    }

    @Test
    fun testWebPoTokenOnEmptyVideoId() {
        assertWebPoTokenOnEmptyVideoId()
    }

    @Test
    fun testPoTokenResponse() {
        assertPoTokenResponse()
    }

    @Test
    fun testWebPoTokenIsNotEmpty3() {
        WebPoTokenProvider.poTokenFactory = PoTokenWebView3

        assertWebPoTokenIsWhole()
    }

    @Test
    fun testWebPoTokenOnEmptyVideoId3() {
        WebPoTokenProvider.poTokenFactory = PoTokenWebView3

        assertWebPoTokenOnEmptyVideoId()
    }

    @Test
    fun testPoTokenResponse3() {
        WebPoTokenProvider.poTokenFactory = PoTokenWebView3

        assertPoTokenResponse()
    }

    @Test
    fun testWebPoTokenIsNotEmpty4() {
        WebPoTokenProvider.poTokenFactory = PoTokenWebView4

        assertWebPoTokenIsWhole()
    }

    @Test
    fun testWebPoTokenOnEmptyVideoId4() {
        WebPoTokenProvider.poTokenFactory = PoTokenWebView4

        assertWebPoTokenOnEmptyVideoId()
    }

    @Test
    fun testPoTokenResponse4() {
        WebPoTokenProvider.poTokenFactory = PoTokenWebView4

        assertPoTokenResponse()
    }

    private fun assertWebPoTokenIsWhole() {
        val webClientPoToken = WebPoTokenProvider.getPoToken(VIDEO_ID)

        Assert.assertNotNull("PoToken not empty", webClientPoToken)

        for (token in listOf(webClientPoToken?.playerRequestPoToken, webClientPoToken?.streamingDataPoToken)) {
            val length = token?.length ?: 0
            Assert.assertTrue("PoToken is whole, its length is $length", length >= MIN_TOKEN_LENGTH)
        }
    }

    private fun assertWebPoTokenIsNotEmpty() {
        val webClientPoToken = WebPoTokenProvider.getPoToken(VIDEO_ID)

        Assert.assertNotNull("PoToken not empty", webClientPoToken)
    }

    private fun assertWebPoTokenOnEmptyVideoId() {
        val webClientPoToken = WebPoTokenProvider.getPoToken("")

        Assert.assertNotNull("PoToken not empty", webClientPoToken)
    }

    private fun assertPoTokenResponse() {
        val videoIdMusic = TestHelpers.VIDEO_ID_MUSIC_2

        val mediaItemDetails: MediaItemFormatInfo =
            YouTubeServiceManager.instance().getMediaItemService().getFormatInfo(videoIdMusic)

        val url = mediaItemDetails.adaptiveFormats[0].url ?: mediaItemDetails.serverAbrStreamingUrl

        val webClientPoToken = WebPoTokenProvider.getPoToken(videoIdMusic)

        Assert.assertNull("Video url is working", TestHelpers.getUrlError("$url&pot=${webClientPoToken?.streamingDataPoToken}"))
    }
}