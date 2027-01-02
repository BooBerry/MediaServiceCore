package com.liskovsoft.googlecommon.common.helpers

import android.os.SystemClock
import com.google.net.cronet.okhttptransport.CronetInterceptor
import com.liskovsoft.sharedutils.cronet.CronetManager
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.liskovsoft.youtubeapi.common.helpers.AppConstants
import com.liskovsoft.youtubeapi.app.AppService
import okhttp3.ConnectionPool
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

internal object RetrofitOkHttpHelper {
    private val TAG = RetrofitOkHttpHelper::class.java.simpleName
    // Added and removed from many threads at once (e.g. the parallel category lookups). A plain list got corrupted,
    // and every request after that failed in the interceptor (ArrayIndexOutOfBoundsException in ArrayList.remove).
    private val authSkipList: MutableSet<Request> = Collections.newSetFromMap(ConcurrentHashMap<Request, Boolean>())

    @JvmStatic
    val authHeaders = mutableMapOf<String, String>()

    /**
     * The auth headers of the requests made on this thread, when it has its own: another account's than the selected one
     * (see callWithAuthHeaders)
     */
    private val threadAuthHeaders = ThreadLocal<Map<String, String>>()

    @JvmStatic
    val client: OkHttpClient by lazy { createClient() }

    /**
     * As [client], each call on a connection of its own, closed after it: for a request asked again beside one that isn't answered (see
     * HedgedResponse), whose connection may be one of the pool that nobody answers on any more. The next idle one may be another.
     */
    @JvmStatic
    val newConnectionClient: OkHttpClient by lazy { client.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build() }

    @JvmStatic
    var disableCompression: Boolean = false

    /**
     * Makes the authorization header again when a request with it got 401: the token was revoked or expired early (e.g. the password
     * was changed). Only the one that made the header does it.
     */
    fun interface UnauthorizedHandler {
        /**
         * @return the header to retry the request with, null when the header isn't its own or none can be made
         */
        fun onUnauthorized(header: String): String?
    }

    private val unauthorizedHandlers = CopyOnWriteArrayList<UnauthorizedHandler>()

    @JvmStatic
    fun addUnauthorizedHandler(handler: UnauthorizedHandler) {
        unauthorizedHandlers.addIfAbsent(handler)
    }

    @JvmStatic
    fun removeUnauthorizedHandler(handler: UnauthorizedHandler) {
        unauthorizedHandlers.remove(handler)
    }

    @JvmStatic
    fun addAuthSkip(request: Request) {
        authSkipList.add(request)
    }

    /**
     * The requests the callable makes on this thread have these auth headers, whatever the selected account's are.
     * Empty: none, signed out.
     */
    @JvmStatic
    @Throws(Exception::class)
    fun <T> callWithAuthHeaders(headers: Map<String, String>, callable: Callable<T>): T {
        val previous = threadAuthHeaders.get()
        threadAuthHeaders.set(headers)

        try {
            return callable.call()
        } finally {
            if (previous != null) threadAuthHeaders.set(previous) else threadAuthHeaders.remove()
        }
    }

    /**
     * The ones of the requests made on this thread: its own (see callWithAuthHeaders), else the selected account's
     */
    @JvmStatic
    fun getRequestAuthHeaders(): Map<String, String> = threadAuthHeaders.get() ?: authHeaders

    /**
     * This thread's own (see callWithAuthHeaders), for a request it makes on another thread: null for none, the selected account's
     */
    @JvmStatic
    fun getThreadAuthHeaders(): Map<String, String>? = threadAuthHeaders.get()

    private val commonHeaders = mapOf(
        // Enable compression in production
        "Accept-Encoding" to DefaultHeaders.ACCEPT_ENCODING,
    )

    private val apiHeaders = mapOf(
        "User-Agent" to DefaultHeaders.APP_USER_AGENT,
        "Referer" to DefaultHeaders.REFERER
    )

    private val apiPrefixes = arrayOf(
        "https://www.googleapis.com/upload/drive/v3",
        "https://www.googleapis.com/drive/v3",
        "https://m.youtube.com/youtubei/v1/",
        "https://www.youtube.com/youtubei/v1/",
        "https://youtubei.googleapis.com/youtubei/v1",
        "https://www.youtube.com/api/stats/",
        "https://clients1.google.com/complete/"
    )

    /**
     * NOTE: visitor header could broke many apis. E.g. VisitorService
     */
    private val visitorApiSuffixes = arrayOf(
        "/youtubei/v1/browse",
        "/youtubei/v1/search",
        "/youtubei/v1/player",
        "/youtubei/v1/reel/",
        "/youtubei/v1/next",
        "/api/stats/",
    )

    private val tParamSuffixes = listOf("/browse", "/next", "/reel", "/playlist")

    private fun createClient(): OkHttpClient {
        val base = OkHttpManager.instance().client
        val builder = base.newBuilder()
        // Each /next as it went (see NextExchanges)
        builder.eventListenerFactory(NextExchanges.eventListenerFactory(base.eventListenerFactory))
        addAnswerReader(builder)
        addCommonHeaders(builder)
        //addCronetInterceptor(builder)
        return builder.build()
    }

    /**
     * The first interceptor, before the base client's: the answers it reads are decompressed (see UnzippingInterceptor), and the
     * request it reads of them is the one sent, with the account's header (see addCommonHeaders)
     */
    private fun addAnswerReader(builder: OkHttpClient.Builder) {
        builder.interceptors().add(0, Interceptor { chain ->
            val response = chain.proceed(chain.request())

            ConsistencyTokens.onResponse(response)

            response
        })
    }

    private fun addCommonHeaders(builder: OkHttpClient.Builder) {
        builder.addInterceptor { chain ->
            val request = chain.request()
            val headers = request.headers
            val requestBuilder = request.newBuilder()

            applyHeaders(this.commonHeaders, headers, requestBuilder)

            val url = request.url.toString()

            if (apiPrefixes.any { url.startsWith(it) }) {
                val doSkipAuth = authSkipList.remove(request)

                // Empty Home fix (anonymous user) and improve Recommendations for everyone
                if (visitorApiSuffixes.any { url.contains(it) })
                    headers["X-Goog-Visitor-Id"] ?: AppService.instance().visitorData?.let { requestBuilder.header("X-Goog-Visitor-Id", it) }

                applyHeaders(this.apiHeaders, headers, requestBuilder)

                val tParam = if (tParamSuffixes.any { url.contains(it) }) YouTubeHelper.generateTParameter() else null
                val requestAuthHeaders = getRequestAuthHeaders()

                if (requestAuthHeaders.isEmpty() || doSkipAuth) {
                    applyQueryKeys(mapOf("key" to AppConstants.API_KEY, "prettyPrint" to "false", "t" to tParam),
                        request, requestBuilder)
                } else {
                    applyQueryKeys(mapOf("prettyPrint" to "false", "t" to tParam), request, requestBuilder)
                    applyHeaders(requestAuthHeaders, headers, requestBuilder)
                }
            }

            // With the account's consistency tokens, which need its header
            val authRequest = ConsistencyTokens.attach(requestBuilder.build())
            val response = chain.proceed(authRequest)
            val header = authRequest.header("Authorization")

            if (response.code != 401 || header == null || authRequest.body?.isOneShot() == true) {
                return@addInterceptor response
            }

            // Retried once, with the header made again
            NextExchanges.onUnauthorized()
            val tokenStartMs = SystemClock.elapsedRealtime()
            val newHeader = getNewHeader(header)
            NextExchanges.onToken(newHeader != null, SystemClock.elapsedRealtime() - tokenStartMs)
            // Told with the answer (see ErrorAnswers): a 401 recorded said nothing of whether the token was made again
            ErrorAnswers.onUnauthorized(newHeader != null)

            if (newHeader == null) {
                return@addInterceptor response
            }

            response.close()
            chain.proceed(authRequest.newBuilder().header("Authorization", newHeader).build())
        }
    }

    private fun getNewHeader(header: String): String? {
        for (handler in unauthorizedHandlers) {
            try {
                handler.onUnauthorized(header)?.takeIf { it != header }?.let { return it }
            } catch (e: Exception) {
                Log.e(TAG, "Can't make the authorization header again: %s", e.message)
            }
        }

        return null
    }

    private fun applyHeaders(newHeaders: Map<String, String?>, oldHeaders: Headers, builder: Request.Builder) {
        for (header in newHeaders) {
            if (disableCompression && header.key == "Accept-Encoding") {
                continue
            }

            // Don't override existing headers
            oldHeaders[header.key] ?: header.value?.let { builder.header(header.key, it) } // NOTE: don't remove null check
        }
    }

    private fun applyQueryKeys(keys: Map<String, String?>, request: Request, builder: Request.Builder) {
        val originUrl = request.url

        var newUrlBuilder: HttpUrl.Builder? = null

        for (entry in keys) {
            // Don't override existing keys
            originUrl.queryParameter(entry.key) ?: run {
                if (entry.value == null)
                    return@run

                if (newUrlBuilder == null) {
                    newUrlBuilder = originUrl.newBuilder()
                }

                newUrlBuilder?.addQueryParameter(entry.key, entry.value)
            }
        }

        newUrlBuilder?.run {
            builder.url(build())
        }
    }

    private fun addCronetInterceptor(builder: OkHttpClient.Builder) {
        val engine = CronetManager.getEngine(AppService.instance().context)
        if (engine != null) {
            builder.addInterceptor(CronetInterceptor.newBuilder(engine).build())
        }
    }
}