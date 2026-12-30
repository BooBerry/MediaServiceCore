package com.liskovsoft.youtubeapi.websignin

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSignInPageTest {
    @Test
    fun signInIsGooglesAndEndsOnYouTube() {
        val url = WebSignInPage.getUrl("first+tv@example.com").toHttpUrl()

        assertEquals("accounts.google.com", url.host)
        assertEquals("first+tv@example.com", url.queryParameter("Email"))

        val signedInUrl = url.queryParameter("continue")!!.toHttpUrl()

        assertEquals("www.youtube.com", signedInUrl.host)
        assertEquals("/", signedInUrl.queryParameter("next"))
    }

    @Test
    fun handleIsNotFilledIn() {
        assertNull(WebSignInPage.getUrl("@brand").toHttpUrl().queryParameter("Email"))
        assertNull(WebSignInPage.getUrl(null).toHttpUrl().queryParameter("Email"))
    }

    @Test
    fun onlyEncryptedPagesOpen() {
        assertTrue(WebSignInPage.isAllowed("https://login.example.com/saml"))
        assertFalse(WebSignInPage.isAllowed("http://accounts.google.com/"))
        assertFalse(WebSignInPage.isAllowed("intent://youtube.com#Intent;end"))
        assertFalse(WebSignInPage.isAllowed(null))
    }

    @Test
    fun signInEndsOnYouTubeOnly() {
        assertTrue(WebSignInPage.isSignedInPage("https://www.youtube.com/"))
        assertTrue(WebSignInPage.isSignedInPage("https://m.youtube.com/?app=desktop"))
        assertFalse(WebSignInPage.isSignedInPage("https://www.youtube.com/signin?action_handle_signin=true"))
        assertFalse(WebSignInPage.isSignedInPage("https://accounts.youtube.com/accounts/SetSID"))
        assertFalse(WebSignInPage.isSignedInPage("https://accounts.google.com/?continue=https://www.youtube.com/"))
        assertFalse(WebSignInPage.isSignedInPage("https://www.youtube.com.example.com/"))
        assertFalse(WebSignInPage.isSignedInPage("http://www.youtube.com/"))
    }

    @Test
    fun signedInPageIsRead() {
        val signIn = WebSignInPage.read(CONFIG_SIGNED_IN, "SAPISID=abc", "Browser")

        assertEquals(WebSession("SAPISID=abc", "Browser", "visitor"), signIn?.session)
    }

    @Test
    fun guestPageIsNotASignIn() {
        assertNull(WebSignInPage.read(CONFIG_SIGNED_IN, "YSC=abc", "Browser"))
        assertNull(WebSignInPage.read(CONFIG_SIGNED_IN, null, "Browser"))
        assertNull(WebSignInPage.read("\"{\\\"loggedIn\\\":false,\\\"visitorData\\\":\\\"visitor\\\"}\"", "SAPISID=abc", "Browser"))
    }

    /**
     * A page without YouTube's settings: the cookies say it
     */
    @Test
    fun pageWithoutSettingsIsReadByItsCookies() {
        for (result in listOf("null", null, "\"not json\"")) {
            val signIn = WebSignInPage.read(result, "SAPISID=abc", "Browser")

            assertNotNull(result, signIn)
            assertNull(signIn?.session?.visitorData)
        }
    }

    @Test
    fun pageErrorNamesItsHostOnly() {
        val url = "https://accounts.google.com/ServiceLogin?Email=first@example.com"

        assertEquals("refused (accounts.google.com)", WebSignInPage.describeError("net::ERR_CONNECTION_REFUSED", url))
        assertEquals("timed out (accounts.google.com)", WebSignInPage.describeError("net::ERR_CONNECTION_TIMED_OUT", url))
        assertEquals("TLS failed (accounts.google.com)", WebSignInPage.describeError("net::ERR_CERT_AUTHORITY_INVALID", url))
        assertEquals("net::ERR_TUNNEL_CONNECTION_FAILED (accounts.google.com)",
            WebSignInPage.describeError("net::ERR_TUNNEL_CONNECTION_FAILED", url))
        assertEquals("no answer", WebSignInPage.describeError(null, null))
    }

    private companion object {
        // As evaluateJavascript gives the script's text
        const val CONFIG_SIGNED_IN = "\"{\\\"loggedIn\\\":true,\\\"visitorData\\\":\\\"visitor\\\"}\""
    }
}
