package com.liskovsoft.youtubeapi.app.potokennp2.core

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors

internal class PoTokenException(message: String) : RuntimeException(message)

// to be thrown if the WebView provided by the system is broken
/**
 * @param cause what failed, e.g. what a method the page's script calls threw (see PoTokenWebView#keepInitError)
 */
internal class BadWebViewException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

internal class V8WrapperException(message: String, cause: Exception? = null) : RuntimeException(message, cause)

/**
 * The renderer of the generator's WebView died: crashed, or killed (e.g. for memory). Not a broken WebView: the next generator gets
 * a new renderer.
 */
internal class RendererGoneException(val didCrash: Boolean) :
    RuntimeException(if (didCrash) "The WebView's renderer crashed" else "The WebView's renderer was killed")

/**
 * A BotGuard request of the TV token's generator failed (see TvPoTokenWebView4#botGuardRequest). Its failure alone ("TLS failed") didn't
 * say which of the requests it was: EV8S1ENN's 52 of 52 attempts and N888ND4C's, on CN paths that reach youtube.com, likely the
 * interpreter's download from www.google.com, only inferred.
 *
 * @param request its step and host, e.g. "interpreter www.google.com"
 * @param cause what failed: its connection (see ConnectionErrors), or its answer (e.g. its response code)
 * @param isUnanswered it was still going when the generator's time ran out: no answer came in 20 s, as when its connection times out
 */
internal class BotGuardRequestException(val request: String, cause: Throwable, val isUnanswered: Boolean = false) :
    RuntimeException("BotGuard request $request failed: ${cause.message}", cause)

internal fun buildExceptionForJsError(error: String): Throwable {
    return if (error.contains("SyntaxError"))
        BadWebViewException(error)
    else
        PoTokenException(error)
}

private val RESPONSE_CODE = Regex("^Invalid response code: (\\d+)")

/**
 * A generator that didn't get ready, or a token that didn't come, in time (see describePoTokenFailure)
 */
internal const val FAILURE_TIMEOUT = "timeout"

/**
 * BotGuard's GenerateIT answered with no integrity token (see parseIntegrityTokenData): its run wasn't trusted
 */
internal const val FAILURE_NO_INTEGRITY_TOKEN = "no integrity token"

/**
 * No WebView was made, the app being in the background (see checkNotInBackground): FY4E2RGY's two warm-ups after a sign-in said
 * "PoTokenException"
 */
internal const val FAILURE_IN_BACKGROUND = "app in the background"

/**
 * What its message begins with
 */
internal const val IN_BACKGROUND = "The app is in the background"

/**
 * Why no poToken was made, in a few words for the timing of a fetch (see FetchStages): the HTTP code of a BotGuard request that
 * failed (e.g. http_429), timeout, no request key, or the exception's class. Not its message: a JavaScript error's has the identifier
 * the token is made for (the visitor data, the living room token id). Of a BotGuard request, which one after it, e.g. "TLS failed,
 * interpreter www.google.com" (see BotGuardRequestException).
 */
internal fun describePoTokenFailure(error: Throwable): String {
    val request = findBotGuardRequest(error) ?: return describeFailure(error)

    // The request names its host (e.g. "interpreter www.google.com"): the failure's isn't said again
    return "${describeFailure(request.cause ?: request, withHost = false)}, ${request.request}"
}

/**
 * BotGuard couldn't reach its servers: a request of it failed on its connection (see ConnectionErrors), or got no answer in the
 * generator's time (see BotGuardRequestException#isUnanswered). Not an answer of the server (e.g. a response code).
 */
internal fun isBotGuardUnreachable(error: Throwable): Boolean =
    ConnectionErrors.isConnectionError(error) || findBotGuardRequest(error)?.isUnanswered == true

/**
 * The device had no network: the attempt failed at once, and says nothing of BotGuard's servers (e.g. a TV that woke before its Wi-Fi
 * did). Cronet says so, OkHttp fails in its lookup: a name not resolved with a network up is BotGuard's host blocked (e.g. a DNS filter),
 * which is unreachable all the same.
 *
 * @param hasNetwork the device has an active network now
 */
internal fun isNoNetwork(error: Throwable, hasNetwork: Boolean): Boolean {
    val connectionError = ConnectionErrors.describe(error)

    return connectionError == ConnectionErrors.DISCONNECTED || connectionError == ConnectionErrors.NO_ADDRESS && !hasNetwork
}

private fun findBotGuardRequest(error: Throwable): BotGuardRequestException? {
    var cause: Throwable = error

    while (true) {
        if (cause is BotGuardRequestException) {
            return cause
        }

        val next = cause.cause

        if (next == null || next === cause) {
            return null
        }

        cause = next
    }
}

/**
 * @param withHost a connection's failure says its host when the exception names it, e.g. "TLS failed (www.google.com)"
 */
private fun describeFailure(error: Throwable, withHost: Boolean = true): String {
    val message = error.message ?: ""
    val code = RESPONSE_CODE.find(message)?.groupValues?.get(1)

    return when {
        code != null -> "http_$code"
        // A generator that didn't get ready, or a token that didn't come, in time: what it waited for never set (see TvPoTokenWebView4)
        isTimeout(error) -> FAILURE_TIMEOUT
        message.contains("BotGuard request key") -> "no request key"
        message.contains(FAILURE_NO_INTEGRITY_TOKEN) -> FAILURE_NO_INTEGRITY_TOKEN
        message.contains(IN_BACKGROUND) -> FAILURE_IN_BACKGROUND
        error is RendererGoneException -> if (error.didCrash) "renderer crashed" else "renderer killed"
        // A BotGuard request that couldn't connect, e.g. "refused" (see PoTokenWebView#keepInitError), and its host when the exception
        // names it: "TLS failed (www.google.com)"
        else -> (if (withHost) ConnectionErrors.describeWithHost(error) else ConnectionErrors.describe(error)) ?: error.javaClass.simpleName
    }
}

private fun isTimeout(error: Throwable): Boolean =
    error is UninitializedPropertyAccessException || (error.message ?: "").contains("within the specified time")

/**
 * The make failed on its network: a BotGuard request that couldn't connect (see ConnectionErrors), or a generator that never got
 * ready in time, its script never came (N888ND4C: 20 s each, between makes that failed TLS to www.google.com). Not a broken WebView,
 * a renderer that died, or a server's answer (e.g. http_429).
 */
internal fun isNetworkFailure(error: Throwable): Boolean = ConnectionErrors.isConnectionError(error) || isTimeout(error)
