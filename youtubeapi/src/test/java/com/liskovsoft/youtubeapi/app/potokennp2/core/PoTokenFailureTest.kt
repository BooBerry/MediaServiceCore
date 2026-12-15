package com.liskovsoft.youtubeapi.app.potokennp2.core

import org.chromium.net.NetworkException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ExecutionException
import javax.net.ssl.SSLHandshakeException

class PoTokenFailureTest {
    /**
     * A BotGuard request the server refused: its code, as the client attempts say theirs
     */
    @Test
    fun aRefusedRequestIsItsHttpCode() {
        assertEquals("http_429", describePoTokenFailure(PoTokenException("Invalid response code: 429")))
    }

    /**
     * BotGuard's GenerateIT answered with no integrity token (see parseIntegrityTokenData): said so, not by its exception's class
     */
    @Test
    fun anAnswerWithNoIntegrityTokenIsToldSo() {
        assertEquals("no integrity token", describePoTokenFailure(PoTokenException("GenerateIT: no integrity token (4 elements)")))
    }

    /**
     * The generator that didn't get ready in time, and the token that didn't come: what waited for it was never set
     */
    @Test
    fun nothingInTimeIsATimeout() {
        assertEquals("timeout", describePoTokenFailure(PoTokenException("TvPoTokenWebView4: failed to initialize within the specified time")))
        assertEquals("timeout", describePoTokenFailure(UninitializedPropertyAccessException("lateinit property pot has not been initialized")))
    }

    @Test
    fun aMissingRequestKeyIsSaid() {
        assertEquals("no request key", describePoTokenFailure(PoTokenException("tv_config doesn't contain the BotGuard request key")))
    }

    /**
     * A JavaScript error's message has the identifier the token is made for: only its class is told
     */
    @Test
    fun anyOtherIsItsClassOnly() {
        assertEquals("PoTokenException",
            describePoTokenFailure(PoTokenException("onObtainPoTokenError: identifier=CgtWaXNpdG9yRGF0YQ error=TypeError")))
        assertEquals("BadWebViewException", describePoTokenFailure(BadWebViewException("\"SyntaxError: Unexpected token\", source: x (1)")))
    }

    /**
     * Its failure alone ("TLS failed") didn't say which of BotGuard's requests it was (EV8S1ENN, N888ND4C): which one after it
     */
    @Test
    fun aBotGuardRequestsFailureSaysWhichRequest() {
        assertEquals("TLS failed, interpreter www.google.com",
            describePoTokenFailure(BotGuardRequestException("interpreter www.google.com", SSLHandshakeException(TRUST_ANCHOR))))
        assertEquals("http_403, challenge www.youtube.com",
            describePoTokenFailure(BotGuardRequestException("challenge www.youtube.com", PoTokenException("Invalid response code: 403"))))
        // Wrapped as the provider gets it from the generator's task
        assertEquals("TLS failed, interpreter www.google.com", describePoTokenFailure(ExecutionException(
            BotGuardRequestException("interpreter www.google.com", SSLHandshakeException(TRUST_ANCHOR)))))
    }

    /**
     * Couldn't reach its servers: a request that failed on its connection, or got no answer in the generator's time. Not an answer.
     */
    @Test
    fun botGuardIsUnreachableOnlyByItsConnection() {
        assertTrue(isBotGuardUnreachable(BotGuardRequestException("interpreter www.google.com", SSLHandshakeException(TRUST_ANCHOR))))
        assertTrue(isBotGuardUnreachable(BotGuardRequestException("challenge www.youtube.com", PoTokenException("pending"), true)))
        assertTrue(isBotGuardUnreachable(SocketTimeoutException("timeout")))

        assertFalse(isBotGuardUnreachable(BotGuardRequestException("challenge www.youtube.com", PoTokenException("Invalid response code: 429"))))
        assertFalse(isBotGuardUnreachable(PoTokenException("webPoSignalOutput is empty")))
    }

    /**
     * The device had no network: Cronet says so, OkHttp fails in its lookup. A name not resolved with a network up is BotGuard's host
     * blocked (e.g. a DNS filter), unreachable all the same: not the device's.
     */
    @Test
    fun noNetworkIsCronetsDisconnectedOrANameNotResolvedOffline() {
        assertTrue(isNoNetwork(IOException(cronet(NetworkException.ERROR_INTERNET_DISCONNECTED)), true))
        assertTrue(isNoNetwork(cronet(NetworkException.ERROR_INTERNET_DISCONNECTED), false))
        assertTrue(isNoNetwork(UnknownHostException("www.google.com"), false))
        assertTrue(isNoNetwork(BotGuardRequestException("interpreter www.google.com", UnknownHostException("www.google.com")), false))
        assertTrue(isNoNetwork(cronet(NetworkException.ERROR_HOSTNAME_NOT_RESOLVED), false))

        assertFalse(isNoNetwork(UnknownHostException("www.google.com"), true))
        assertFalse(isNoNetwork(cronet(NetworkException.ERROR_HOSTNAME_NOT_RESOLVED), true))
        assertFalse(isNoNetwork(SSLHandshakeException(TRUST_ANCHOR), false))
        assertFalse(isNoNetwork(SocketTimeoutException("timeout"), false))
        assertFalse(isNoNetwork(PoTokenException("Invalid response code: 429"), false))
    }

    private companion object {
        const val TRUST_ANCHOR = "Trust anchor for certification path not found."
    }

    /**
     * As Cronet's request reports it (see ConnectionErrorsTest)
     */
    private fun cronet(code: Int): NetworkException =
        object : NetworkException("Exception in CronetUrlRequest: ErrorCode=$code", null) {
            override fun getErrorCode(): Int = code

            override fun getCronetInternalErrorCode(): Int = 0

            override fun immediatelyRetryable(): Boolean = false
        }
}
