package com.liskovsoft.youtubeapi.websignin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSessionTest {
    @Test
    fun cookieIsFoundByItsWholeName() {
        val cookies = "__Secure-3PAPISID=third; SAPISID=first; PREF=a=b"

        assertEquals("first", WebSession.getCookie(cookies, "SAPISID"))
        assertEquals("third", WebSession.getCookie(cookies, "__Secure-3PAPISID"))
        assertEquals("a=b", WebSession.getCookie(cookies, "PREF"))
        assertNull(WebSession.getCookie(cookies, "APISID"))
    }

    @Test
    fun guestHasNoSignIn() {
        assertFalse(WebSession.hasSignIn(null))
        assertFalse(WebSession.hasSignIn("VISITOR_INFO1_LIVE=a; YSC=b"))
        assertFalse(WebSession.hasSignIn("SAPISID="))
        assertTrue(WebSession.hasSignIn("YSC=b; SAPISID=c"))
        assertTrue(WebSession.hasSignIn("__Secure-3PAPISID=c"))
    }

    /**
     * The SHA-1 of "1700000000 abc https://www.youtube.com"
     */
    @Test
    fun authorizationIsSigned() {
        assertEquals("SAPISIDHASH 1700000000_27b236f59d4ec583d7530f2c7055d2f9c6aecf92",
            WebSession.createAuthorization("SAPISID=abc", ORIGIN, 1_700_000_000))
    }

    @Test
    fun authorizationHasEachCookie() {
        val schemes = WebSession.createAuthorization("SAPISID=abc; __Secure-1PAPISID=abc; __Secure-3PAPISID=abc", ORIGIN, 1_700_000_000)
            .split(' ').filterIndexed { index, _ -> index % 2 == 0 }

        assertEquals(listOf("SAPISIDHASH", "SAPISID1PHASH", "SAPISID3PHASH"), schemes)
    }

    @Test
    fun thirdPartyCookieStandsInForTheMissingOne() {
        val authorization = WebSession.createAuthorization("__Secure-3PAPISID=abc", ORIGIN, 1_700_000_000)

        assertEquals("SAPISIDHASH 1700000000_27b236f59d4ec583d7530f2c7055d2f9c6aecf92 SAPISID3PHASH 1700000000_27b236f59d4ec583d7530f2c7055d2f9c6aecf92", authorization)
    }

    @Test
    fun headersAreTheBrowsers() {
        val headers = WebSession("SAPISID=abc", "Browser", "visitor").createHeaders(ORIGIN, "1", "2.0", "page", 1_700_000_000)

        assertEquals("SAPISID=abc", headers["Cookie"])
        assertEquals("Browser", headers["User-Agent"])
        assertEquals(ORIGIN, headers["Origin"])
        assertEquals("page", headers["X-Goog-PageId"])
        assertEquals("visitor", headers["X-Goog-Visitor-Id"])
        assertEquals("1", headers["X-Youtube-Client-Name"])
    }

    @Test
    fun ownChannelHasNoPage() {
        val headers = WebSession("SAPISID=abc", "Browser", null).createHeaders(ORIGIN, "1", "2.0", null, 1_700_000_000)

        assertFalse(headers.containsKey("X-Goog-PageId"))
        assertFalse(headers.containsKey("X-Goog-Visitor-Id"))
    }

    @Test
    fun cookiesAreNotPrinted() {
        assertFalse(WebSession("SAPISID=secret", "Browser", null).toString().contains("secret"))
    }

    private companion object {
        const val ORIGIN = "https://www.youtube.com"
    }
}
