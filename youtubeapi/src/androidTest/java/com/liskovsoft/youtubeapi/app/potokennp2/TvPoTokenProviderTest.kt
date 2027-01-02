package com.liskovsoft.youtubeapi.app.potokennp2

import androidx.test.platform.app.InstrumentationRegistry
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.app.potokennp2.TvPoTokenProvider.Source
import com.liskovsoft.youtubeapi.service.internal.KeptTokens
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Of a whole one (a cold start one, which BotGuard didn't make, is shorter)
 */
private const val MIN_TOKEN_LENGTH = 100

/**
 * The TV client's poToken, made by YouTube's own BotGuard in the device's WebView, as the app makes it
 */
class TvPoTokenProviderTest {
    /**
     * Each test makes its own: none of a run before
     */
    @Before
    fun setUp() {
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
        clear()
    }

    @After
    fun tearDown() {
        clear()
    }

    private fun clear() {
        KeptTokens.clearTvPoToken()
        TvPoTokenProvider.reset()
    }

    @Test
    fun testTvPoTokenIsTrusted() {
        val taken = TvPoTokenProvider.getPoToken()
        val result = taken.result

        assertNotNull("PoToken made: ${taken.cause}", result)
        assertEquals(Source.MADE, taken.source)

        val token = result!!.playerRequestPoToken

        assertTrue("PoToken is whole, its length is ${token.length}", token.length >= MIN_TOKEN_LENGTH)
        assertTrue("BotGuard trusted the run, the length is ${token.length}",
            token.length <= TvPoTokenProvider.MAX_TRUSTED_POT_LENGTH)
        // Of the session, not of a video: the same one for the player request and the streams
        assertEquals(token, result.streamingDataPoToken)
        // What the player request names it by
        assertFalse("Has visitor data", result.visitorData.isEmpty())
        assertFalse("Has living room id", TvPoTokenProvider.livingRoomPoTokenId.isNullOrEmpty())
    }

    @Test
    fun testTvPoTokenIsMadeOnce() {
        val made = TvPoTokenProvider.getPoToken().result
        val again = TvPoTokenProvider.getPoToken()

        assertNotNull("PoToken made", made)
        assertSame(made, again.result)
        assertEquals(Source.VALID, again.source)
    }
}
