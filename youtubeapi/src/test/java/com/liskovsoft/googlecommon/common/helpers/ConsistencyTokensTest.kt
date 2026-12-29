package com.liskovsoft.googlecommon.common.helpers

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A consistency token an answer carries is sent back with the account's next innertube requests until it expires, as YouTube's own
 * apps do
 */
@RunWith(RobolectricTestRunner::class)
class ConsistencyTokensTest {
    private var nowMs = 1_000_000L

    @Before
    fun setUp() {
        ConsistencyTokens.clear()
        ConsistencyTokens.clock = { nowMs }
    }

    @After
    fun tearDown() {
        ConsistencyTokens.clear()
    }

    @Test
    fun theTokenIsReadFromTheStartOfAnAnswer() {
        assertEquals("AAA" to 600L, ConsistencyTokens.parseToken(answer("AAA", "600")))
    }

    @Test
    fun aTokenWithoutItsLifeLives10Min() {
        assertEquals("AAA" to 600L, ConsistencyTokens.parseToken(
            """{"responseContext":{"consistencyTokenJar":{"encryptedTokenJarContents":"AAA"}}}"""))
    }

    @Test
    fun anAnswerWithoutATokenHasNone() {
        assertNull(ConsistencyTokens.parseToken("""{"responseContext":{"maxAgeSeconds":1200},"contents":{}}"""))
        assertNull(ConsistencyTokens.parseToken("""{"responseContext":{"consistencyTokenJar":null,"x":{"encryptedTokenJarContents":"AAA"}}}"""))
        assertNull(ConsistencyTokens.parseToken("""{"responseContext":{"consistencyTokenJar":{"encryptedTokenJarContents":""}}}"""))
    }

    @Test
    fun theTokenIsSentWithTheAccountsNextRequest() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))

        assertEquals(listOf("AAA" to "600"), sentJars(ConsistencyTokens.attach(request("Bearer a"))))
    }

    @Test
    fun theRestOfTheRequestIsKept() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))

        val body = JsonParser.parseString(bodyOf(ConsistencyTokens.attach(request("Bearer a")))).asJsonObject

        assertEquals("TVHTML5", body.getAsJsonObject("context").getAsJsonObject("client").get("clientName").asString)
        assertEquals("default", body.get("browseId").asString)
    }

    @Test
    fun anotherAccountsRequestIsSentAsItIs() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))
        val request = request("Bearer b")

        assertSame(request, ConsistencyTokens.attach(request))
    }

    @Test
    fun aRequestWithoutAnAccountIsSentAsItIs() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))
        val request = request(null)

        assertSame(request, ConsistencyTokens.attach(request))
    }

    @Test
    fun aRequestOutsideInnertubeIsSentAsItIs() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))
        val request = request("Bearer a", "https://www.youtube.com/api/stats/watchtime")

        assertSame(request, ConsistencyTokens.attach(request))
    }

    @Test
    fun anExpiredTokenIsntSent() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))
        nowMs += 600_000
        val request = request("Bearer a")

        assertSame(request, ConsistencyTokens.attach(request))
    }

    @Test
    fun theSameTokenIsSentOnceAndNewerTokensAfterIt() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("BBB", "300")))
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600")))

        assertEquals(listOf("BBB" to "300", "AAA" to "600"), sentJars(ConsistencyTokens.attach(request("Bearer a"))))
    }

    @Test
    fun aFailedAnswersTokenIsntKept() {
        ConsistencyTokens.onResponse(response(request("Bearer a"), answer("AAA", "600"), 500))
        val request = request("Bearer a")

        assertSame(request, ConsistencyTokens.attach(request))
    }

    @Test
    fun theAnswerIsStillReadWhole() {
        val text = answer("AAA", "600")
        val response = response(request("Bearer a"), text)

        ConsistencyTokens.onResponse(response)

        assertEquals(text, response.body.string())
    }

    private fun answer(contents: String, expirationSeconds: String) =
        """{"responseContext":{"visitorData":"V","consistencyTokenJar":{"encryptedTokenJarContents":"$contents",""" +
            """"expirationSeconds":"$expirationSeconds"},"maxAgeSeconds":1200},"contents":{"tvBrowseRenderer":{}}}"""

    private fun request(auth: String?, url: String = "https://www.youtube.com/youtubei/v1/browse"): Request {
        val body = """{"context":{"client":{"clientName":"TVHTML5"}},"browseId":"default"}"""
        return Request.Builder().url(url).post(body.toRequestBody("text/plain".toMediaType()))
            .apply { if (auth != null) header("Authorization", auth) }
            .build()
    }

    private fun response(request: Request, body: String, code: Int = 200): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .header("Content-Type", "application/json; charset=UTF-8")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun bodyOf(request: Request) = Buffer().also { request.body!!.writeTo(it) }.readUtf8()

    private fun sentJars(request: Request): List<Pair<String, String>> {
        val context = JsonParser.parseString(bodyOf(request)).asJsonObject.getAsJsonObject("context")
        return context.getAsJsonObject("request").getAsJsonArray("consistencyTokenJars").map {
            val jar = it as JsonObject
            jar.get("encryptedTokenJarContents").asString to jar.get("expirationSeconds").asString
        }
    }
}
