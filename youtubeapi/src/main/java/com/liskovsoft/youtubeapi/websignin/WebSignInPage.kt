package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonParser
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * What a browser signed in with, for WebSignInService only
 */
class WebSignIn internal constructor(internal val session: WebSession) {
    override fun toString(): String = "WebSignIn"
}

/**
 * Google's own sign-in page for YouTube's website, and what's read once it's done: the password and the other steps are between the page
 * and Google, the app reads only YouTube's cookies after them.
 */
object WebSignInPage {
    /**
     * The page whose cookies are read (CookieManager gives google.com's only for google.com)
     */
    const val COOKIES_URL = "https://www.youtube.com"

    /**
     * YouTube's own settings of the page (ytcfg): whether it's signed in, and as which visitor. Null on a page without them.
     */
    const val SCRIPT = "(function() {" +
            "var config = window.ytcfg;" +
            "if (!config || !config.get) return null;" +
            "var context = config.get('INNERTUBE_CONTEXT');" +
            "var client = context && context.client;" +
            "return JSON.stringify({" +
            "loggedIn: !!config.get('LOGGED_IN')," +
            "visitorData: config.get('VISITOR_DATA') || (client && client.visitorData) || null" +
            "});" +
            "})()"

    private val YOUTUBE_HOSTS = setOf("www.youtube.com", "m.youtube.com")

    /**
     * @param email filled in on the page, null for none
     */
    @JvmStatic
    fun getUrl(email: String?): String {
        val signedInUrl = "$COOKIES_URL/signin".toHttpUrl().newBuilder()
            .addQueryParameter("action_handle_signin", "true")
            .addQueryParameter("app", "desktop")
            .addQueryParameter("next", "/")
            .build()
        val builder = "https://accounts.google.com/ServiceLogin".toHttpUrl().newBuilder()
            .addQueryParameter("service", "youtube")
            .addQueryParameter("passive", "true")
            .addQueryParameter("continue", signedInUrl.toString())

        // A brand account has none of its own
        ServiceHelper.removeDirectionMarks(email)?.takeIf { WebAccountCheck.isEmail(it) }?.let { builder.addQueryParameter("Email", it) }

        return builder.build().toString()
    }

    /**
     * Encrypted pages only: nothing opens another app (e.g. intent:) or is read on the way. Any host: a work account signs in on its
     * company's page.
     */
    @JvmStatic
    fun isAllowed(url: String?): Boolean = parseUrl(url)?.isHttps == true

    /**
     * YouTube itself, where the sign-in ends: not its step that takes Google's answer (/signin)
     */
    @JvmStatic
    fun isSignedInPage(url: String?): Boolean {
        val pageUrl = parseUrl(url) ?: return false

        return pageUrl.isHttps && pageUrl.host in YOUTUBE_HOSTS && pageUrl.pathSegments.first() != "signin"
    }

    /**
     * @param scriptResult as evaluateJavascript gives it: a JSON value with the script's text in it
     * @param cookies of COOKIES_URL
     * @return null when it isn't signed in (yet)
     */
    @JvmStatic
    fun read(scriptResult: String?, cookies: String?, userAgent: String): WebSignIn? {
        if (cookies == null || !WebSession.hasSignIn(cookies)) {
            return null
        }

        val config = try {
            val text = scriptResult?.let { JsonParser.parseString(it) }?.takeIf { it.isJsonPrimitive }?.asString
            text?.let { JsonParser.parseString(it) }?.takeIf { it.isJsonObject }?.asJsonObject
        } catch (e: RuntimeException) {
            null // the cookies say it, and YouTube is asked next (see WebSignInService#signInObserve)
        }

        if (config?.get("loggedIn")?.asBoolean == false) {
            return null
        }

        // The browser's has the device's model, which may be in another script: a header can't
        val headerUserAgent = userAgent.filter { it in ' '..'~' }

        return WebSignIn(WebSession(cookies, headerUserAgent, config?.get("visitorData")?.takeIf { it.isJsonPrimitive }?.asString))
    }

    /**
     * Why a page didn't load, as the app's own requests say it (see ConnectionErrors), with its host
     *
     * @param description the browser's, e.g. "net::ERR_CONNECTION_REFUSED"
     */
    @JvmStatic
    fun describeError(description: String?, url: String?): String {
        val text = description.orEmpty()
        val reason = when {
            text.contains("TIMED_OUT") -> ConnectionErrors.TIMED_OUT
            text.contains("REFUSED") -> ConnectionErrors.REFUSED
            text.contains("NAME_NOT_RESOLVED") -> ConnectionErrors.NO_ADDRESS
            text.contains("INTERNET_DISCONNECTED") -> ConnectionErrors.DISCONNECTED
            text.contains("UNREACHABLE") -> ConnectionErrors.UNREACHABLE
            text.contains("ERR_SSL") || text.contains("ERR_CERT") -> ConnectionErrors.TLS_FAILED
            text.contains("CONNECTION_RESET") || text.contains("CONNECTION_CLOSED") || text.contains("CONNECTION_ABORTED") -> ConnectionErrors.BROKEN
            else -> text.ifEmpty { "no answer" }
        }

        return RetrofitHelper.withHost(reason, parseUrl(url)?.host)
    }

    private fun parseUrl(url: String?): HttpUrl? = url?.toHttpUrlOrNull()
}
