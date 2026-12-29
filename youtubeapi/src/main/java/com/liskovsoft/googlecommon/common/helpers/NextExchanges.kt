package com.liskovsoft.googlecommon.common.helpers

import android.os.SystemClock
import com.liskovsoft.sharedutils.mylogger.Log
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.Callable

/**
 * YouTube's /next requests (a video's metadata, its suggestions' continuations, its comments, its info cards), each as it went: when
 * its answer came and how long the server took to begin it, how long its body took, the connection it went on, a 401 answered first
 * and the new token made for it, and the start of a failed answer's body. Told to the listener (the app's diagnostics, see
 * setListener) once RetrofitHelper has its response, on the thread that made it.
 *
 * NBFFQG45 2026-12-10 08:28-08:31: every /next got HTTP 403 after 8-9.7 s, or was still waiting after 5-8 s when the user left the
 * video, while /player answered at once on the same host, client and account token. Its report had only "HTTP 403
 * (www.youtube.com)": not whether the server held the request or a 401 and a new token came first, nor what the answer said.
 */
object NextExchanges {
    /**
     * What a /next was made for (see withPurpose): a video's metadata, which says what plays next (see WatchNextService#getMetadata)
     */
    const val PURPOSE_METADATA = "metadata"
    /**
     * A video's metadata asked again without the account, its /next refused as automated queries (see WatchNextService#getWatchNext)
     */
    const val PURPOSE_METADATA_SIGNED_OUT = "metadata_signed_out"
    /**
     * A video's owners' channels (see WatchNextService#getChannelHandles)
     */
    const val PURPOSE_CHANNEL_HANDLES = "channel_handles"
    /**
     * More of the suggestions under a video (see WatchNextService#continueGroup)
     */
    const val PURPOSE_SUGGESTIONS = "suggestions"
    const val PURPOSE_INFO_CARDS = "info_cards"
    /**
     * A page of a video's comments, or of a comment's replies (see CommentsServiceInt#getComments)
     */
    const val PURPOSE_COMMENTS = "comments"
    /**
     * The comment's page read for its like button's params (see CommentsServiceInt#toggleLike)
     */
    const val PURPOSE_COMMENT_LIKE = "comment_like"
    /**
     * A video's /next refused as automated queries, asked again unchanged: the control of the two below, asked at the same time
     * (see NextRefusalProbes)
     */
    const val PURPOSE_PROBE_SAME = "probe_same"
    /**
     * The refused one asked again with the client's name and version in headers, as the TV /player is
     */
    const val PURPOSE_PROBE_CLIENT_HEADERS = "probe_client_headers"
    /**
     * The refused one asked again without the account
     */
    const val PURPOSE_PROBE_SIGNED_OUT = "probe_signed_out"
    /**
     * Made with no purpose told
     */
    const val PURPOSE_OTHER = "other"
    /**
     * Why a /next refused as automated queries (Google's "Sorry" page, see NextRefusalProbes) gave nothing, before the host of the
     * server (see WatchNextService#getWatchNext): "HTTP 403" first, as code matches it. electriceel asks such a video's metadata again
     * less often than after other failures (see its SuggestionsController#onMetadataFailed).
     */
    const val REFUSED_AS_AUTOMATED = "HTTP 403 automated queries"
    private const val PATH = "/youtubei/v1/next"
    /**
     * Of a failed answer's body, at most: an HTML page's text may come after its head, and the app keeps a page's whole text
     */
    private const val MAX_BODY_CHARS = 16_384L
    private val TAG = NextExchanges::class.java.simpleName

    fun interface Listener {
        /**
         * On the thread that made the request
         */
        fun onExchange(exchange: Exchange)
    }

    /**
     * One /next request: each time in ms, -1 for none or not known
     *
     * @property purpose one of the PURPOSE_ constants
     * @property videoId the video it's of, null for a continuation's (comments, suggestions)
     * @property ts when it began, ms since the epoch
     */
    class Exchange internal constructor(val purpose: String, val videoId: String?, val ts: Long, internal val startMs: Long) {
        /**
         * Till its call ended: its body read and closed, or its failure
         */
        var ms = -1L
            internal set
        /**
         * The server's answer, of the last try (see unauthorizedMs): -1 for none
         */
        var code = -1
            internal set
        /**
         * Till the answer's headers came, from its beginning
         */
        var headersMs = -1L
            internal set
        /**
         * From the request sent to the answer beginning: the server's time and the network's round trip. A server that holds a
         * request before it answers takes it here.
         */
        var waitMs = -1L
            internal set
        /**
         * Its body, from its first byte to its last
         */
        var bodyMs = -1L
            internal set
        /**
         * The body as it came over the network (compressed), -1 when not read to its end
         */
        var bytes = -1L
            internal set
        /**
         * E.g. "h2", "http/1.1"
         */
        var protocol: String? = null
            internal set
        /**
         * Its media type, e.g. "application/json", "text/html"
         */
        var contentType: String? = null
            internal set
        /**
         * Its connection was one made before: null when it got none (failed before)
         */
        var isReused: Boolean? = null
            internal set
        /**
         * Of a connection made for it: the address lookup, the connection with its TLS, and its TLS
         */
        var dnsMs = -1L
            internal set
        var connectMs = -1L
            internal set
        var tlsMs = -1L
            internal set
        /**
         * When a 401 came first, from its beginning: its token was made again and it was tried once more (see
         * RetrofitOkHttpHelper#UnauthorizedHandler)
         */
        var unauthorizedMs = -1L
            internal set
        /**
         * How long making the new token took after a 401, and whether one was made: none, the 401 is the answer
         */
        var tokenMs = -1L
            internal set
        var isTokenMade = false
            internal set
        /**
         * The start of a failed answer's body (up to 16 KB), as it came: e.g. the server's error, or a page in place of the answer.
         * Null for none.
         */
        var errorBody: String? = null
            internal set
        /**
         * Why no answer came, the request's URL in its message (see RetrofitHelper#getResponse). Null for none.
         */
        var error: Throwable? = null
            internal set
        /**
         * Dropped before its answer: its call was cancelled, or its thread interrupted (the load disposed)
         */
        var isCancelled = false
            internal set
    }

    @Volatile
    private var listener: Listener? = null
    /**
     * The purpose and video told for the requests on this thread (see withPurpose)
     */
    private val told = ThreadLocal<Array<String?>>()
    /**
     * The one the request on this thread makes (see begin, end)
     */
    private val current = ThreadLocal<Exchange>()

    /**
     * Null for none
     */
    @JvmStatic
    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    /**
     * The /next requests the callable makes on this thread are of this purpose
     *
     * @param videoId the video they're of, null for a continuation's
     */
    @JvmStatic
    @Throws(Exception::class)
    fun <T> withPurpose(purpose: String, videoId: String?, callable: Callable<T>): T {
        val previous = told.get()
        told.set(arrayOf(purpose, videoId))

        try {
            return callable.call()
        } finally {
            if (previous != null) told.set(previous) else told.remove()
        }
    }

    /**
     * As withPurpose, for Kotlin
     */
    inline fun <T> purpose(purpose: String, videoId: String? = null, crossinline block: () -> T): T {
        return withPurpose(purpose, videoId) { block() }
    }

    internal fun isNext(request: Request): Boolean = request.url.encodedPath == PATH

    /**
     * The /next calls are recorded, the others get the base's listener
     */
    internal fun eventListenerFactory(base: EventListener.Factory): EventListener.Factory {
        return EventListener.Factory { call -> if (isNext(call.request())) Recorder() else base.create(call) }
    }

    /**
     * RetrofitHelper#getResponse begins a request. Made inside a /next's (the account's token made again after a 401, see
     * RetrofitOkHttpHelper), that /next's exchange goes on after it: it's handed back to end.
     *
     * @return the exchange of the request it's made inside, null for none
     */
    @JvmStatic
    fun begin(): Any? {
        val outer = current.get()
        current.remove()

        return outer
    }

    /**
     * RetrofitHelper#getResponse has the request's response, or why none came: the /next it made, if it made one, is told to the
     * listener, with the start of a failed answer's body. The exchange of the request it was made inside goes on.
     *
     * @param outer as begin gave it
     * @param error why no answer came, null for none
     */
    @JvmStatic
    fun end(outer: Any?, response: retrofit2.Response<*>?, error: Throwable?) {
        val exchange = current.get()

        if (outer is Exchange) current.set(outer) else current.remove()

        if (exchange == null) {
            return
        }

        if (response != null && !response.isSuccessful) {
            exchange.errorBody = peek(response.errorBody())
        }

        if (error != null) {
            exchange.error = error
            exchange.isCancelled = exchange.isCancelled || isCancellation(error)
        }

        if (exchange.ms < 0) {
            exchange.ms = elapsed(exchange)
        }

        try {
            listener?.onExchange(exchange)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Can't tell the /next exchange: %s", e.message)
        }
    }

    /**
     * A 401 came: its token is made again (see RetrofitOkHttpHelper). On the thread that made the request.
     */
    internal fun onUnauthorized() {
        current.get()?.let { it.unauthorizedMs = elapsed(it) }
    }

    /**
     * The token made again after a 401, or none
     */
    internal fun onToken(isMade: Boolean, tokenMs: Long) {
        current.get()?.let {
            it.isTokenMade = isMade
            it.tokenMs = tokenMs
        }
    }

    /**
     * Of the request made on this thread, for tests
     */
    internal fun currentForTesting(): Exchange? = current.get()

    private fun peek(body: ResponseBody?): String? {
        if (body == null) {
            return null
        }

        return try {
            // Retrofit's buffered copy (see retrofit2.OkHttpCall#parseResponse): peeked, a caller reading it gets all of it
            val source = body.source()
            source.request(MAX_BODY_CHARS)
            val size = minOf(source.buffer.size, MAX_BODY_CHARS)
            source.peek().readUtf8(size).takeIf { it.isNotEmpty() }
        } catch (e: IOException) {
            null
        } catch (e: IllegalStateException) {
            null
        }
    }

    /**
     * The request was dropped, not failed: its call was cancelled, or its thread interrupted (the load disposed)
     */
    @JvmStatic
    fun isCancellation(error: Throwable): Boolean {
        var cause: Throwable? = error

        while (cause != null) {
            // Not a timeout's: SocketTimeoutException is one too, as is the call timeout's "timeout"
            if (cause is InterruptedIOException && cause !is SocketTimeoutException && cause.message != "timeout") {
                return true
            }

            if (cause is IOException && cause.message == "Canceled") {
                return true
            }

            cause = cause.cause
        }

        return Thread.currentThread().isInterrupted
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    private fun elapsed(exchange: Exchange): Long = maxOf(0, now() - exchange.startMs)

    /**
     * The events of a /next call (see eventListenerFactory). A synchronous call's come on its thread, but its answer's on HTTP/2's
     * reader may not: the fields are the exchange's, which the thread that made it reads once the call ended.
     */
    private class Recorder : EventListener() {
        @Volatile
        private var exchange: Exchange? = null
        private var dnsStartMs = -1L
        private var connectStartMs = -1L
        private var tlsStartMs = -1L
        private var isConnecting = false
        private var sentMs = -1L
        private var bodyStartMs = -1L

        override fun callStart(call: Call) {
            val purpose = told.get()
            val made = Exchange(purpose?.get(0) ?: PURPOSE_OTHER, purpose?.get(1), System.currentTimeMillis(), now())
            exchange = made
            current.set(made)
        }

        override fun dnsStart(call: Call, domainName: String) {
            dnsStartMs = now()
        }

        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
            exchange?.let { if (dnsStartMs >= 0) it.dnsMs = now() - dnsStartMs }
        }

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            isConnecting = true

            if (connectStartMs < 0) {
                connectStartMs = now()
            }
        }

        override fun secureConnectStart(call: Call) {
            tlsStartMs = now()
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            exchange?.let { if (tlsStartMs >= 0) it.tlsMs = now() - tlsStartMs }
        }

        override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
            exchange?.let { if (connectStartMs >= 0) it.connectMs = now() - connectStartMs }
        }

        override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) {
            exchange?.let { if (connectStartMs >= 0) it.connectMs = now() - connectStartMs }
        }

        override fun connectionAcquired(call: Call, connection: Connection) {
            exchange?.let {
                it.isReused = !isConnecting
                it.protocol = connection.protocol().toString()
            }
        }

        override fun requestHeadersEnd(call: Call, request: Request) {
            sentMs = now()
        }

        override fun requestBodyEnd(call: Call, byteCount: Long) {
            sentMs = now()
        }

        override fun responseHeadersStart(call: Call) {
            exchange?.let { if (sentMs >= 0) it.waitMs = now() - sentMs }
        }

        override fun responseHeadersEnd(call: Call, response: Response) {
            exchange?.let {
                it.code = response.code
                it.headersMs = elapsed(it)
                it.protocol = response.protocol.toString()
                it.contentType = response.header("Content-Type")?.substringBefore(';')?.trim()?.takeIf { type -> type.isNotEmpty() }
            }
        }

        override fun responseBodyStart(call: Call) {
            bodyStartMs = now()
        }

        override fun responseBodyEnd(call: Call, byteCount: Long) {
            exchange?.let {
                it.bytes = byteCount

                if (bodyStartMs >= 0) {
                    it.bodyMs = now() - bodyStartMs
                }
            }
        }

        override fun callEnd(call: Call) {
            exchange?.let { it.ms = elapsed(it) }
        }

        override fun callFailed(call: Call, ioe: IOException) {
            exchange?.let {
                it.ms = elapsed(it)

                if (call.isCanceled()) {
                    it.isCancelled = true
                }
            }
        }

        override fun canceled(call: Call) {
            exchange?.isCancelled = true
        }
    }
}
