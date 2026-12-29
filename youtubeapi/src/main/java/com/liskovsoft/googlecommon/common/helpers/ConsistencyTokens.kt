package com.liskovsoft.googlecommon.common.helpers

import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.liskovsoft.sharedutils.mylogger.Log
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer

/**
 * YouTube's consistency tokens, sent back as YouTube's own apps do. Some answers carry one (responseContext.consistencyTokenJar), e.g.
 * of a like, a feedback or a page of Home. The apps send each one back with every request of the account until it expires
 * (context.request.consistencyTokenJars). YouTube then answers from data at least as new as the change that gave the token, e.g. Home
 * with the video just watched and the feedback just given, instead of from a copy that doesn't have them yet.<br/>
 * Kept for each authorization header, so another account's tokens (see RetrofitOkHttpHelper.callWithAuthHeaders) aren't sent. A
 * token lives 10 min and a header an hour, so a header made again starts with none. Nothing is kept signed out.
 */
internal object ConsistencyTokens {
    private val TAG = ConsistencyTokens::class.java.simpleName
    private const val JAR_KEY = "\"consistencyTokenJar\""
    private const val CONTENTS_KEY = "encryptedTokenJarContents"
    private const val EXPIRATION_KEY = "expirationSeconds"
    /**
     * Of an answer, the part read for a token: responseContext is the first key of every answer, and 5 KB at most in the ones kept in
     * the tests' resources
     */
    private const val PEEK_BYTES = 32L * 1024
    /**
     * Of a request, the biggest body tokens are added to: the innertube ones are a few KB
     */
    private const val MAX_BODY_BYTES = 256L * 1024
    /**
     * When the answer doesn't say: as long as the ones seen live
     */
    private const val DEFAULT_EXPIRATION_SECONDS = 600L
    /**
     * Of an account: the newest ones, a token being given again with each like or feedback
     */
    private const val MAX_TOKENS = 10

    private class Token(val contents: String, val expirationSeconds: Long, val expiresAtMs: Long)

    private val lock = Any()
    // By authorization header, oldest first
    private val tokens = HashMap<String, List<Token>>()

    @VisibleForTesting
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /**
     * Keeps the token the answer carries, for the requests after it. Read from an answer already decompressed (see
     * UnzippingInterceptor), without consuming it.
     */
    @JvmStatic
    fun onResponse(response: Response) {
        val auth = response.request.header("Authorization") ?: return

        if (!response.isSuccessful || !isInnertube(response.request.url) || response.header("Content-Type")?.contains("json") != true) {
            return
        }

        val prefix = try {
            response.peekBody(PEEK_BYTES).string()
        } catch (e: Exception) {
            // The caller reading the body gets the same error
            return
        }

        val token = parseToken(prefix) ?: return
        val nowMs = clock()

        synchronized(lock) {
            pruneExpired(nowMs)
            // The same token again is kept once, with its new expiry
            val kept = tokens[auth].orEmpty().filter { it.contents != token.first }
            tokens[auth] = (kept + Token(token.first, token.second, nowMs + token.second * 1_000)).takeLast(MAX_TOKENS)
        }
    }

    /**
     * The request with the account's tokens that haven't expired, in its body's context.request.consistencyTokenJars: as it is
     * when it has no account or isn't an innertube one with a JSON body, or the account has none.
     */
    @JvmStatic
    fun attach(request: Request): Request {
        val auth = request.header("Authorization") ?: return request

        if (request.method != "POST" || !isInnertube(request.url)) {
            return request
        }

        val live = synchronized(lock) {
            pruneExpired(clock())
            tokens[auth]
        }

        if (live.isNullOrEmpty()) {
            return request
        }

        val body = request.body ?: return request
        val length = body.contentLength()

        if (body.isOneShot() || length <= 0 || length > MAX_BODY_BYTES) {
            return request
        }

        val json: JsonElement = try {
            val buffer = Buffer()
            body.writeTo(buffer)
            JsonParser.parseString(buffer.readUtf8())
        } catch (e: Exception) {
            return request
        }

        val context = (json as? JsonObject)?.get("context") as? JsonObject ?: return request
        val requestInfo = context.get("request") as? JsonObject ?: JsonObject().also { context.add("request", it) }

        val jars = JsonArray()
        for (token in live) {
            jars.add(JsonObject().apply {
                addProperty(CONTENTS_KEY, token.contents)
                addProperty(EXPIRATION_KEY, token.expirationSeconds.toString())
            })
        }
        requestInfo.add("consistencyTokenJars", jars)

        // As bytes: a string's body gets "; charset=utf-8" added to its type, and the request would say it's of another type than before
        return request.newBuilder().method(request.method, json.toString().toByteArray(Charsets.UTF_8).toRequestBody(body.contentType()))
            .build()
    }

    @VisibleForTesting
    internal fun clear() {
        synchronized(lock) {
            tokens.clear()
        }
    }

    /**
     * @return the token's contents and its life in seconds, from the start of an answer
     */
    @VisibleForTesting
    internal fun parseToken(prefix: String): Pair<String, Long>? {
        val keyIndex = prefix.indexOf(JAR_KEY)

        if (keyIndex == -1) {
            return null
        }

        val start = prefix.indexOf('{', keyIndex + JAR_KEY.length)
        // The token is an object of two strings: nothing nested in it
        val end = if (start != -1) prefix.indexOf('}', start) else -1

        if (end == -1 || prefix.substring(keyIndex + JAR_KEY.length, start).trim() != ":") {
            return null
        }

        return try {
            val jar = JsonParser.parseString(prefix.substring(start, end + 1)).asJsonObject
            val contents = jar.get(CONTENTS_KEY)?.asString?.takeIf { it.isNotEmpty() } ?: return null
            val expirationSeconds = jar.get(EXPIRATION_KEY)?.asString?.toLongOrNull()?.takeIf { it > 0 } ?: DEFAULT_EXPIRATION_SECONDS
            Pair(contents, expirationSeconds)
        } catch (e: Exception) {
            Log.e(TAG, "Can't read the consistency token: %s", e.message)
            null
        }
    }

    private fun pruneExpired(nowMs: Long) {
        val iterator = tokens.entries.iterator()

        while (iterator.hasNext()) {
            val entry = iterator.next()
            val live = entry.value.filter { it.expiresAtMs > nowMs }

            if (live.isEmpty()) {
                iterator.remove()
            } else if (live.size != entry.value.size) {
                entry.setValue(live)
            }
        }
    }

    private fun isInnertube(url: HttpUrl): Boolean {
        return url.encodedPath.startsWith("/youtubei/v1/")
    }
}
