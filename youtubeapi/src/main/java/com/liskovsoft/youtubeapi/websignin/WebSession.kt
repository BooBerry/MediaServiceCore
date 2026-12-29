package com.liskovsoft.youtubeapi.websignin

import java.security.MessageDigest

/**
 * An account's sign-in on YouTube's website (see WebSignInService): what its browser had. The website's own requests go with these
 * cookies, where a TV or VR sign-in's token gets HTTP 400 from every client but its own.
 */
internal data class WebSession(
    /**
     * As a Cookie header, of youtube.com only: not google.com's, which open the whole Google account
     */
    val cookies: String,
    /**
     * Of the browser that signed in: Google may end a session that goes on from another one
     */
    val userAgent: String,
    val visitorData: String?
) {
    /**
     * @param origin the website's, e.g. "https://www.youtube.com": a part of the signature
     * @param pageId of a brand account (see YouTubeAccount#getPageIdToken), null for the Google account's own channel
     */
    fun createHeaders(origin: String, clientId: String, clientVersion: String, pageId: String?, nowSec: Long): Map<String, String> {
        val headers = mutableMapOf(
            "Cookie" to cookies,
            "Authorization" to createAuthorization(cookies, origin, nowSec),
            "User-Agent" to userAgent,
            "Origin" to origin,
            "X-Origin" to origin,
            "Referer" to "$origin/",
            // The only Google account of the sign-in: the browser starts with none (see WebSignInFragment)
            "X-Goog-AuthUser" to "0",
            "X-Youtube-Client-Name" to clientId,
            "X-Youtube-Client-Version" to clientVersion,
            "X-Youtube-Bootstrap-Logged-In" to "true"
        )

        pageId?.let { headers["X-Goog-PageId"] = it }
        visitorData?.let { headers["X-Goog-Visitor-Id"] = it }

        return headers
    }

    /**
     * Never the cookies: it's what a log would print
     */
    override fun toString(): String = "WebSession"

    companion object {
        private const val SAPISID = "SAPISID"
        private const val SAPISID_1P = "__Secure-1PAPISID"
        private const val SAPISID_3P = "__Secure-3PAPISID"

        /**
         * The website signs its requests with this cookie: without it they're a guest's
         */
        fun hasSignIn(cookies: String?): Boolean = cookies != null && getSapisid(cookies) != null

        fun getCookie(cookies: String, name: String): String? =
            cookies.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("$name=") }
                ?.substring(name.length + 1)
                ?.takeIf { it.isNotEmpty() }

        /**
         * As the website's script makes it, one for each of the cookies there is
         */
        fun createAuthorization(cookies: String, origin: String, nowSec: Long): String =
            listOf(
                "SAPISIDHASH" to getSapisid(cookies),
                "SAPISID1PHASH" to getCookie(cookies, SAPISID_1P),
                "SAPISID3PHASH" to getCookie(cookies, SAPISID_3P)
            ).mapNotNull { (scheme, id) -> id?.let { "$scheme ${nowSec}_${sha1("$nowSec $it $origin")}" } }
                .joinToString(" ")

        private fun getSapisid(cookies: String): String? = getCookie(cookies, SAPISID) ?: getCookie(cookies, SAPISID_3P)

        private fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
