package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.googlecommon.common.locale.LocaleManager
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.HeaderMap
import retrofit2.http.POST
import retrofit2.http.Url
import java.util.concurrent.Callable

internal interface WebApi {
    @POST
    fun post(@Url url: String, @HeaderMap headers: Map<String, String>, @Body body: RequestBody): Call<ResponseBody>
}

/**
 * Requests of YouTube's website, with an account's web sign-in in place of its TV one
 */
internal object WebRequests {
    private val JSON = "application/json".toMediaType()

    // YouTube's website has these. It refuses a request in another language (HTTP 400), and in one of these with a country it isn't listed with.
    private val LANGUAGES = setOf("af", "am", "ar", "as", "az", "be", "bg", "bn", "bs", "ca", "cs", "da", "de", "el", "en", "en-GB", "en-IN",
        "es", "es-419", "es-US", "et", "eu", "fa", "fi", "fil", "fr", "fr-CA", "gl", "gu", "he", "hi", "hr", "hu", "hy", "id", "in", "is", "it",
        "iw", "ja", "ka", "kk", "km", "kn", "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn", "mo", "mr", "ms", "my", "nb", "ne", "nl", "no", "or",
        "pa", "pl", "pt", "pt-BR", "pt-PT", "ro", "ru", "si", "sk", "sl", "sq", "sr", "sr-Latn", "sv", "sw", "ta", "te", "th", "tl", "tr", "uk",
        "ur", "uz", "vi", "zh", "zh-CN", "zh-HK", "zh-Hans", "zh-Hant", "zh-TW", "zu")
    private const val DEFAULT_LANGUAGE = "en"

    private val api: WebApi by lazy { createApi(true) }
    private val onceApi: WebApi by lazy { createApi(false) }

    /**
     * @param client WEB or MWEB
     * @param path of youtubei/v1, e.g. "next"
     * @param fields of the request, besides its context
     * @param isOnce never sent again by itself: an action that counts each time, whose answer may be lost
     * @throws IllegalStateException why there's no answer, with the host
     */
    fun post(session: WebSession, pageId: String?, client: AppClient, path: String, fields: JsonObject, isOnce: Boolean = false): JsonObject {
        val origin = getOrigin(client)
        val headers = session.createHeaders(origin, client.innerTubeName.orEmpty(), client.clientVersion, pageId,
            System.currentTimeMillis() / 1_000)
        val body = fields.deepCopy().apply { add("context", createContext(session, client)) }
        val call = (if (isOnce) onceApi else api).post("$origin/youtubei/v1/$path", headers, body.toString().toRequestBody(JSON))

        // Else the selected account's TV headers are added to them
        val answer = RetrofitOkHttpHelper.callWithAuthHeaders(headers, Callable { RetrofitHelper.getWithErrorsStrict(call) })

        return answer.use { parse(it.string(), getHost(client)) }
    }

    /**
     * @param tag the app's language with the country it's set to, e.g. de-AT or en-DE
     * @return the closest one the website has, e.g. de or en
     */
    fun getLanguage(tag: String): String {
        var language = tag

        while (language !in LANGUAGES) {
            if ('-' !in language) {
                return DEFAULT_LANGUAGE
            }

            language = language.substringBeforeLast('-')
        }

        return language
    }

    fun getHost(client: AppClient): String = getOrigin(client).toHttpUrl().host

    private fun getOrigin(client: AppClient): String = if (client == AppClient.MWEB) "https://m.youtube.com" else "https://www.youtube.com"

    /**
     * YouTube answers a session that ended as a guest's, with HTTP 200
     */
    fun isLoggedOut(answer: JsonObject): Boolean {
        val context = answer.getObject("responseContext") ?: return false

        if (context.getObject("mainAppWebResponseContext")?.get("loggedOut")?.asBoolean == true) {
            return true
        }

        val services = context.get("serviceTrackingParams")?.takeIf { it.isJsonArray }?.asJsonArray ?: return false

        return services.filter { it.isJsonObject }
            .mapNotNull { it.asJsonObject.get("params")?.takeIf { params -> params.isJsonArray }?.asJsonArray }
            .flatten()
            .filter { it.isJsonObject }
            .any { it.asJsonObject.get("key")?.asString == "logged_in" && it.asJsonObject.get("value")?.asString == "0" }
    }

    private fun JsonObject.getObject(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun parse(text: String, host: String): JsonObject {
        try {
            return JsonParser.parseString(text).asJsonObject
        } catch (e: JsonParseException) {
            throw IllegalStateException(RetrofitHelper.withHost("answer not understood", host), e)
        } catch (e: IllegalStateException) { // not an object
            throw IllegalStateException(RetrofitHelper.withHost("answer not understood", host), e)
        }
    }

    private fun createContext(session: WebSession, client: AppClient): JsonObject {
        val locale = LocaleManager.instance()

        return JsonObject().apply {
            add("client", JsonObject().apply {
                addProperty("clientName", client.clientName)
                addProperty("clientVersion", client.clientVersion)
                addProperty("hl", getLanguage(locale.language))
                addProperty("gl", locale.country)
                addProperty("utcOffsetMinutes", locale.utcOffsetMinutes)
                addProperty("userAgent", session.userAgent)
                session.visitorData?.let { addProperty("visitorData", it) }
            })
        }
    }

    private fun createApi(canRetry: Boolean): WebApi {
        val client = RetrofitOkHttpHelper.client.newBuilder()
            // A session that ended is sent to the sign-in page: its cookies don't go there
            .followRedirects(false)
            .retryOnConnectionFailure(canRetry)
            .build()

        return Retrofit.Builder()
            .baseUrl(WebSignInPage.COOKIES_URL)
            .client(client)
            .build()
            .create(WebApi::class.java)
    }
}
