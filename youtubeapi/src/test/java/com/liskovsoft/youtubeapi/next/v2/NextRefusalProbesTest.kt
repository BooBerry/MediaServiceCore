package com.liskovsoft.youtubeapi.next.v2

import android.os.SystemClock
import com.liskovsoft.googlecommon.common.converters.gson.GsonConverterFactory
import com.liskovsoft.googlecommon.common.helpers.NextExchanges
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import retrofit2.Retrofit

/**
 * A /next refused as automated queries (Google's "Sorry" page: YA5NJ51X, PEXG2QKG) is asked again unchanged, with the client's
 * headers and signed out, each recorded with its purpose
 */
@RunWith(RobolectricTestRunner::class)
class NextRefusalProbesTest {
    private val told = mutableListOf<NextExchanges.Exchange>()
    private val asked = mutableListOf<Request>()
    private val defaultRunner = NextRefusalProbes.runner
    private lateinit var api: WatchNextApi

    @Before
    fun setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        NextExchanges.setListener { told.add(it) }
        NextExchanges.begin()
        NextRefusalProbes.resetForTesting()
        NextRefusalProbes.runner = { it.run() }

        // In place of the network, after the app's interceptors: refused unless the client's headers are sent
        val client = RetrofitOkHttpHelper.client.newBuilder().addInterceptor(Interceptor { chain ->
            val request = chain.request()
            asked.add(request)

            if (request.header("X-Youtube-Client-Name") != null) {
                answer(request, 200, "application/json", "{}")
            } else {
                answer(request, 403, "text/html; charset=UTF-8", SORRY)
            }
        }).build()

        api = Retrofit.Builder().baseUrl("https://www.youtube.com").client(client).addConverterFactory(GsonConverterFactory.create())
            .build().create(WatchNextApi::class.java)
    }

    @After
    fun tearDown() {
        NextExchanges.setListener(null)
        NextExchanges.begin()
        NextRefusalProbes.runner = defaultRunner
        NextRefusalProbes.resetForTesting()
        RetrofitOkHttpHelper.authHeaders.clear()
    }

    @Test
    fun aRefusalIsAskedAgainUnchangedWithTheClientsHeadersAndSignedOut() {
        RetrofitOkHttpHelper.authHeaders["Authorization"] = "Bearer account"

        probe(refused())

        assertEquals(listOf(NextExchanges.PURPOSE_PROBE_SAME, NextExchanges.PURPOSE_PROBE_CLIENT_HEADERS,
            NextExchanges.PURPOSE_PROBE_SIGNED_OUT), told.map { it.purpose })
        assertTrue(told.all { it.videoId == VIDEO_ID })
        assertEquals(3, asked.size)
        assertTrue(asked.all { bodyOf(it) == QUERY && it.header("X-Goog-Visitor-Id") == VISITOR })

        // The control: as the refused one was asked
        assertEquals("Bearer account", asked[0].header("Authorization"))
        assertNull(asked[0].header("X-Youtube-Client-Name"))
        assertNull(asked[0].header("X-Youtube-Client-Version"))

        // The account's, with TV's name and version, as the TV /player is asked
        assertEquals("Bearer account", asked[1].header("Authorization"))
        assertEquals("7", asked[1].header("X-Youtube-Client-Name"))
        assertEquals(AppClient.TV.clientVersion, asked[1].header("X-Youtube-Client-Version"))

        // Without the account: the API key in its place
        assertNull(asked[2].header("Authorization"))
        assertNotNull(asked[2].url.queryParameter("key"))
        assertNull(asked[2].header("X-Youtube-Client-Name"))
    }

    /**
     * A refusal asked signed out isn't asked signed out again: it would be the control
     */
    @Test
    fun aRefusalSignedOutIsAskedAgainTwoWays() {
        probe(refused())

        assertEquals(listOf(NextExchanges.PURPOSE_PROBE_SAME, NextExchanges.PURPOSE_PROBE_CLIENT_HEADERS), told.map { it.purpose })
        assertTrue(asked.all { it.header("Authorization") == null })
    }

    /**
     * At most once in 5 minutes: a network refused for good would send three requests more for every one refused
     */
    @Test
    fun theRefusalsAreAskedAgainAtMostOnceIn5Minutes() {
        RetrofitOkHttpHelper.authHeaders["Authorization"] = "Bearer account"
        val refusal = refused()

        probe(refusal)
        SystemClock.sleep(5 * 60_000L - 1)
        probe(refusal)

        assertEquals(3, told.size)

        SystemClock.sleep(1)
        probe(refusal)

        assertEquals(6, told.size)
    }

    /**
     * The "Sorry" page is an HTML page, YouTube's own errors are JSON
     */
    @Test
    fun onlyA403WithAnHtmlPageIsARefusalAsAutomatedQueries() {
        assertTrue(NextRefusalProbes.isRefusedAsAutomated(refused()))
        assertFalse(NextRefusalProbes.isRefusedAsAutomated(
            retrofit2.Response.error<Any>(403, "{\"error\":{\"code\":403}}".toResponseBody("application/json".toMediaType()))))
        assertFalse(NextRefusalProbes.isRefusedAsAutomated(
            retrofit2.Response.error<Any>(429, SORRY.toResponseBody("text/html".toMediaType()))))
        assertFalse(NextRefusalProbes.isRefusedAsAutomated(retrofit2.Response.success(Any())))
        assertFalse(NextRefusalProbes.isRefusedAsAutomated(null))

        probe(retrofit2.Response.error<Any>(403, "{}".toResponseBody("application/json".toMediaType())))

        assertTrue(told.isEmpty())
    }

    /**
     * The refused answer, as RetrofitHelper.get has it: what it asked and told isn't counted
     */
    private fun refused(): retrofit2.Response<*>? {
        val response = RetrofitHelper.getAuthResponse(api.getWatchNextResult(QUERY, VISITOR), true)
        asked.clear()
        told.clear()

        return response
    }

    private fun probe(response: retrofit2.Response<*>?) {
        NextRefusalProbes.probeIfRefused(response, VIDEO_ID, { api.getWatchNextResult(QUERY, VISITOR) },
            { api.getWatchNextResult(QUERY, VISITOR, AppClient.TV.innerTubeName, AppClient.TV.clientVersion) })
    }

    private fun bodyOf(request: Request): String = Buffer().also { request.body?.writeTo(it) }.readUtf8()

    private fun answer(request: Request, code: Int, contentType: String, body: String): Response {
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .header("Content-Type", contentType).body(body.toResponseBody(contentType.toMediaType())).build()
    }

    private companion object {
        const val VIDEO_ID = "DY1kYCNcw7Q"
        const val QUERY = "{\"videoId\":\"DY1kYCNcw7Q\"}"
        const val VISITOR = "visitor"
        const val SORRY = "<html><head><title>Sorry...</title></head><body>We're sorry... but your computer or network may be sending " +
            "automated queries. To protect our users, we can't process your request right now.</body></html>"
    }
}
