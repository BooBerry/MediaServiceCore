package com.liskovsoft.googlecommon.common.helpers

import android.os.SystemClock
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Each /next as it went: NBFFQG45's got HTTP 403 after 8-9.7 s, and its report couldn't say whether the server held them, whether a 401
 * and a new token came first, nor what the answers said
 */
@RunWith(RobolectricTestRunner::class)
class NextExchangesTest {
    private val told = mutableListOf<NextExchanges.Exchange>()

    @Before
    fun setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        NextExchanges.setListener { told.add(it) }
        NextExchanges.begin()
    }

    @After
    fun tearDown() {
        NextExchanges.setListener(null)
        NextExchanges.begin()
        RetrofitOkHttpHelper.authHeaders.clear()
    }

    /**
     * Where its time went: the connection made for it, the server's wait before it answered, its body; and the start of the failed
     * answer's body
     */
    @Test
    fun aNextIsToldWithWhereItsTimeWentAndItsFailedAnswersBody() {
        val call = OkHttpClient().newCall(request(NEXT))
        val listener = NextExchanges.eventListenerFactory(EventListener.Factory { EventListener.NONE }).create(call)

        NextExchanges.withPurpose(NextExchanges.PURPOSE_METADATA, "DY1kYCNcw7Q") { listener.callStart(call) }
        listener.dnsStart(call, "www.youtube.com")
        SystemClock.sleep(7)
        listener.dnsEnd(call, "www.youtube.com", listOf(InetAddress.getLoopbackAddress()))
        listener.connectStart(call, ADDRESS, Proxy.NO_PROXY)
        SystemClock.sleep(30)
        listener.secureConnectStart(call)
        SystemClock.sleep(60)
        listener.secureConnectEnd(call, null)
        listener.connectEnd(call, ADDRESS, Proxy.NO_PROXY, Protocol.HTTP_2)
        listener.connectionAcquired(call, FakeConnection)
        listener.requestHeadersEnd(call, call.request())
        listener.requestBodyEnd(call, 900)
        SystemClock.sleep(8_400)
        listener.responseHeadersStart(call)
        listener.responseHeadersEnd(call, response(call.request(), 403, "text/html; charset=UTF-8"))
        listener.responseBodyStart(call)
        SystemClock.sleep(4)
        listener.responseBodyEnd(call, 1_234)
        listener.callEnd(call)
        NextExchanges.end(null, retrofit2.Response.error<Any>(403, "<html><body>We're sorry</body></html>".toResponseBody(HTML)), null)

        assertEquals(1, told.size)
        val exchange = told[0]
        assertEquals(NextExchanges.PURPOSE_METADATA, exchange.purpose)
        assertEquals("DY1kYCNcw7Q", exchange.videoId)
        assertEquals(403, exchange.code)
        assertEquals("text/html", exchange.contentType)
        assertEquals("h2", exchange.protocol)
        assertEquals(false, exchange.isReused)
        assertEquals(7, exchange.dnsMs)
        assertEquals(90, exchange.connectMs)
        assertEquals(60, exchange.tlsMs)
        assertEquals(8_400, exchange.waitMs)
        assertEquals(8_497, exchange.headersMs)
        assertEquals(4, exchange.bodyMs)
        assertEquals(1_234, exchange.bytes)
        assertEquals(8_501, exchange.ms)
        assertEquals("<html><body>We're sorry</body></html>", exchange.errorBody)
        assertFalse(exchange.isCancelled)
        assertEquals(-1, exchange.unauthorizedMs)
    }

    /**
     * A 401 first: its token made again, and the request tried once more
     */
    @Test
    fun aNextThatGot401FirstSaysSoWithItsNewTokensTime() {
        val handler = RetrofitOkHttpHelper.UnauthorizedHandler { header ->
            // Its own request, as the account's token is made again: the /next's exchange goes on after it
            val outer = NextExchanges.begin()
            SystemClock.sleep(150)
            NextExchanges.end(outer, null, null)
            if (header == "Bearer old") "Bearer new" else null
        }
        RetrofitOkHttpHelper.authHeaders["Authorization"] = "Bearer old"
        RetrofitOkHttpHelper.addUnauthorizedHandler(handler)

        try {
            val client = network { chain ->
                SystemClock.sleep(1_100)
                response(chain.request(), if (chain.request().header("Authorization") == "Bearer new") 403 else 401, "application/json")
            }

            client.newCall(request(NEXT)).execute().use { assertEquals(403, it.code) }
            NextExchanges.end(null, null, null)
        } finally {
            RetrofitOkHttpHelper.removeUnauthorizedHandler(handler)
        }

        assertEquals(1, told.size)
        val exchange = told[0]
        assertEquals(NextExchanges.PURPOSE_OTHER, exchange.purpose)
        assertNull(exchange.videoId)
        assertEquals(1_100, exchange.unauthorizedMs)
        assertEquals(150, exchange.tokenMs)
        assertTrue(exchange.isTokenMade)
        assertEquals(2_350, exchange.ms)
    }

    @Test
    fun anotherRequestIsntTold() {
        val client = network { chain -> response(chain.request(), 200, "application/json") }

        client.newCall(request("https://www.youtube.com/youtubei/v1/player")).execute().use { }
        NextExchanges.end(null, null, null)

        assertTrue(told.isEmpty())
    }

    /**
     * Its load disposed (its thread interrupted) is a cancellation; a timeout isn't
     */
    @Test
    fun aDroppedNextIsACancellationATimeoutIsnt() {
        val client = network { chain -> response(chain.request(), 200, "application/json") }

        client.newCall(request(NEXT)).execute().use { }
        NextExchanges.end(null, null, IllegalStateException("interrupted, request to $NEXT", InterruptedIOException("interrupted")))
        client.newCall(request(NEXT)).execute().use { }
        NextExchanges.end(null, null, IllegalStateException("timeout, request to $NEXT", SocketTimeoutException("Read timed out")))

        assertEquals(2, told.size)
        assertTrue(told[0].isCancelled)
        assertFalse(told[1].isCancelled)
        assertTrue(told[1].error is IllegalStateException)
    }

    /**
     * In place of the network, after the app's interceptors (see RetrofitOkHttpHelperUnauthorizedTest)
     */
    private fun network(answer: (Interceptor.Chain) -> Response): OkHttpClient {
        return RetrofitOkHttpHelper.client.newBuilder().addInterceptor(Interceptor { chain -> answer(chain) }).build()
    }

    private fun request(url: String): Request {
        return Request.Builder().url(url).post("{}".toRequestBody("application/json".toMediaType())).build()
    }

    private fun response(request: Request, code: Int, contentType: String): Response {
        return Response.Builder().request(request).protocol(Protocol.HTTP_2).code(code).message("")
            .header("Content-Type", contentType).body("{}".toResponseBody(contentType.toMediaType())).build()
    }

    private object FakeConnection : Connection {
        override fun route(): Route = throw UnsupportedOperationException()
        override fun socket(): Socket = Socket()
        override fun handshake(): Handshake? = null
        override fun protocol(): Protocol = Protocol.HTTP_2
    }

    private companion object {
        const val NEXT = "https://www.youtube.com/youtubei/v1/next"
        val ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 443)
        val HTML = "text/html".toMediaType()
    }
}
