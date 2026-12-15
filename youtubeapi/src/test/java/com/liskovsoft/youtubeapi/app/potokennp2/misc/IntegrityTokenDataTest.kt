package com.liskovsoft.youtubeapi.app.potokennp2.misc

import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenException
import com.liskovsoft.youtubeapi.app.potokennp2.core.describePoTokenFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class IntegrityTokenDataTest {
    /**
     * GenerateIT's answer: the token, how long it lives (s), and when to make the next (see parseIntegrityTokenData)
     */
    @Test
    fun theTokenAndItsLifetimeAreRead() {
        assertEquals("new Uint8Array([0,1,2])" to 43_200L, parseIntegrityTokenData("[\"AAEC\", 43200, 100]"))
    }

    /**
     * What comes after the lifetime isn't read: an answer with more of it has its token all the same
     */
    @Test
    fun anAnswerWithMoreAfterItsLifetimeHasItsToken() {
        assertEquals("new Uint8Array([0,1,2])" to 43_200L, parseIntegrityTokenData("[\"AAEC\", 43200, 100, null]"))
    }

    /**
     * BotGuard's run not trusted, the answer has no token: [null, ttl, threshold, pot]. It threw a NullPointerException, which the
     * generator told as a broken WebView (see PoTokenWebView#keepInitError), and the web poToken was off for the rest of the run.
     */
    @Test
    fun anAnswerWithNoTokenIsNotABrokenWebView() {
        for (answer in listOf("[null, 43200, 100, \"pot\"]", "[\"AAEC\"]", "[\"AAEC\", null]", "[]")) {
            try {
                parseIntegrityTokenData(answer)
                fail("Parsed $answer")
            } catch (e: PoTokenException) {
                assertEquals(answer, "no integrity token", describePoTokenFailure(e))
            }
        }
    }
}
