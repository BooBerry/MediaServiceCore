package com.liskovsoft.googlecommon.common.helpers;

import org.chromium.net.NetworkException;
import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ConnectionErrorsTest {
    @Test
    public void eachConnectionFailureIsToldShort() {
        assertEquals(ConnectionErrors.TIMED_OUT, ConnectionErrors.describe(new SocketTimeoutException("timeout")));
        assertEquals(ConnectionErrors.NO_ADDRESS, ConnectionErrors.describe(new UnknownHostException("www.youtube.com")));
        assertEquals(ConnectionErrors.REFUSED, ConnectionErrors.describe(new ConnectException("ECONNREFUSED")));
        assertEquals(ConnectionErrors.UNREACHABLE, ConnectionErrors.describe(new ConnectException("ENETUNREACH (Network is unreachable)")));
        assertEquals(ConnectionErrors.UNREACHABLE, ConnectionErrors.describe(new NoRouteToHostException()));
        assertEquals(ConnectionErrors.TLS_FAILED,
                ConnectionErrors.describe(new SSLHandshakeException("Trust anchor for certification path not found.")));
        assertEquals(ConnectionErrors.BROKEN, ConnectionErrors.describe(new SocketException("Connection reset")));
    }

    /**
     * CXDK96NY: OkHttp's fast fallback threw IPv6's refusal (5 ms) with IPv4's TLS timeout (12 s) suppressed in it, and every load error
     * read "refused". The route that took the time is told; a refusal alone stays one.
     */
    @Test
    public void aFastRoutesFailureWithASlowOnesSuppressedIsToldByTheSlowOne() {
        ConnectException refused = new ConnectException("Failed to connect to /2a00:1450:4001:80b::200e:443");
        refused.addSuppressed(new SocketTimeoutException("Read timed out"));
        assertEquals(ConnectionErrors.TIMED_OUT, ConnectionErrors.describe(new IOException(refused)));

        ConnectException unreachable = new ConnectException("ENETUNREACH (Network is unreachable)");
        unreachable.addSuppressed(new SSLHandshakeException("Connection closed by peer"));
        assertEquals(ConnectionErrors.TLS_FAILED, ConnectionErrors.describe(unreachable));

        ConnectException bothRefused = new ConnectException("ECONNREFUSED");
        bothRefused.addSuppressed(new ConnectException("ECONNREFUSED"));
        assertEquals(ConnectionErrors.REFUSED, ConnectionErrors.describe(bothRefused));
    }

    /**
     * Wrapped as each layer throws it: OkHttpManager's IllegalStateException, the player's IOException
     */
    @Test
    public void aWrappedOneIsToldByItsCause() {
        assertTrue(ConnectionErrors.isConnectionError(new IllegalStateException("Interrupted OkHttp request",
                new IOException(new ConnectException("ECONNREFUSED")))));
    }

    /**
     * The host of the request OkHttpManager names in its exception: BotGuard's interpreter, from www.google.com, failed TLS for days
     * while YouTube played (N888ND4C)
     */
    @Test
    public void theHostOfTheFailedRequestIsTold() {
        IllegalStateException interpreter = new IllegalStateException(
                "Interrupted OkHttp request to https://www.google.com/js/th/Q7CpzE9Q6U_GxQJJIXImOSZigJcC3wnpAZVIVfECCbU.js",
                new SSLHandshakeException("Connection closed by peer"));

        assertEquals("www.google.com", ConnectionErrors.hostOf(interpreter));
        assertEquals("www.google.com", ConnectionErrors.hostOf(new RuntimeException(interpreter)));
        assertEquals(ConnectionErrors.TLS_FAILED + " (www.google.com)", ConnectionErrors.describeWithHost(interpreter));
        // No URL named: the failure alone
        assertNull(ConnectionErrors.hostOf(new SSLHandshakeException("Connection closed by peer")));
        assertEquals(ConnectionErrors.TLS_FAILED, ConnectionErrors.describeWithHost(new SSLHandshakeException("Connection closed by peer")));
        // Not a connection's: nothing
        assertNull(ConnectionErrors.describeWithHost(new IllegalStateException("Interrupted OkHttp request to https://www.google.com/")));
    }

    /**
     * GFPDXMFC #6, #7: a Huawei LTE router answered for www.youtube.com with its own certificate (CN=B31s), told only "TLS failed
     * (www.youtube.com)". Whose certificate answered is told, after the words code goes by.
     */
    @Test
    public void aCertificateOfAnotherPartyIsNamed() {
        IllegalStateException player = new IllegalStateException("OkHttp request to https://www.youtube.com/youtubei/v1/player",
                new SSLPeerUnverifiedException("Hostname www.youtube.com not verified:\n    certificate: sha256/AbCd=\n"
                        + "    DN: CN=B31s, O=Huawei, L=Shenzhen, C=CN\n    subjectAltNames: []"));

        assertEquals("B31s", ConnectionErrors.certificateOwnerOf(player));
        assertEquals(ConnectionErrors.TLS_FAILED, ConnectionErrors.describe(player));
        assertEquals("TLS failed, answered with B31s's certificate (www.youtube.com)", ConnectionErrors.describeWithHost(player));
        // Its organization with no common name
        assertEquals("Huawei", ConnectionErrors.certificateOwnerOf(
                new SSLPeerUnverifiedException("Hostname a not verified:\n    DN: O=Huawei, C=CN\n")));
        // Not a name: not told
        assertNull(ConnectionErrors.certificateOwnerOf(new SSLPeerUnverifiedException("Hostname a not verified:\n    DN: CN=<b>\n")));
        // Another TLS failure: as before
        assertEquals(ConnectionErrors.TLS_FAILED, ConnectionErrors.describeForPerson(new SSLHandshakeException("Connection closed")));
    }

    /**
     * 24HGQG0D #1: a Mi Box 3 at boot, its clock at 2017-01-01, every certificate not valid yet. Told as the device's date, its start
     * still "TLS failed".
     */
    @Test
    public void aCertificateNotValidYetSaysTheDevicesDate() {
        javax.net.ssl.SSLHandshakeException handshake = new javax.net.ssl.SSLHandshakeException("Unacceptable certificate: CN=WR2");
        handshake.initCause(new java.security.cert.CertificateException(
                new java.security.cert.CertificateNotYetValidException("Certificate not valid until Wed Dec 13 2023")));
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());

        assertTrue(ConnectionErrors.isDeviceDateWrong(handshake));
        assertEquals(ConnectionErrors.TLS_FAILED + ", the device's date is " + today, ConnectionErrors.describeForPerson(handshake));
        assertEquals(ConnectionErrors.TLS_FAILED, ConnectionErrors.describe(handshake));
        assertFalse(ConnectionErrors.isDeviceDateWrong(new javax.net.ssl.SSLHandshakeException("Connection closed")));
    }

    /**
     * Cronet's, by its error code: the player's request on a Wi-Fi that dropped (3TKGJY3Z #3: ERR_INTERNET_DISCONNECTED, wrapped by the
     * player's data source)
     */
    @Test
    public void aCronetFailureIsToldByItsErrorCode() {
        assertEquals(ConnectionErrors.DISCONNECTED,
                ConnectionErrors.describe(new IOException(cronet(NetworkException.ERROR_INTERNET_DISCONNECTED))));
        assertEquals(ConnectionErrors.NO_ADDRESS, ConnectionErrors.describe(cronet(NetworkException.ERROR_HOSTNAME_NOT_RESOLVED)));
        assertEquals(ConnectionErrors.TIMED_OUT, ConnectionErrors.describe(cronet(NetworkException.ERROR_TIMED_OUT)));
        assertEquals(ConnectionErrors.TIMED_OUT, ConnectionErrors.describe(cronet(NetworkException.ERROR_CONNECTION_TIMED_OUT)));
        assertEquals(ConnectionErrors.REFUSED, ConnectionErrors.describe(cronet(NetworkException.ERROR_CONNECTION_REFUSED)));
        assertEquals(ConnectionErrors.UNREACHABLE, ConnectionErrors.describe(cronet(NetworkException.ERROR_ADDRESS_UNREACHABLE)));
        assertEquals(ConnectionErrors.BROKEN, ConnectionErrors.describe(cronet(NetworkException.ERROR_CONNECTION_RESET)));
        assertEquals(ConnectionErrors.BROKEN, ConnectionErrors.describe(cronet(NetworkException.ERROR_CONNECTION_CLOSED)));
        assertEquals(ConnectionErrors.BROKEN, ConnectionErrors.describe(cronet(NetworkException.ERROR_NETWORK_CHANGED)));
    }

    /**
     * QUIC's protocol, or another error of Cronet's: the engine's, another engine may not have it (e.g. a network that blocks QUIC)
     */
    @Test
    public void aCronetProtocolFailureIsntTheConnections() {
        assertNull(ConnectionErrors.describe(cronet(NetworkException.ERROR_QUIC_PROTOCOL_FAILED)));
        assertNull(ConnectionErrors.describe(cronet(NetworkException.ERROR_OTHER)));
    }

    /**
     * Cancelled, by the app (an interrupted thread, a closed socket): not the network's
     */
    @Test
    public void aCancelledOneIsntTheConnections() {
        assertNull(ConnectionErrors.describe(new InterruptedIOException("interrupted")));
        assertNull(ConnectionErrors.describe(new SocketException("Socket closed")));
    }

    /**
     * An answer of the server, or what was in it
     */
    @Test
    public void anAnswerIsntTheConnections() {
        assertFalse(ConnectionErrors.isConnectionError(new IllegalStateException("Unexpected token")));
        assertFalse(ConnectionErrors.isConnectionError(new IOException("Response code: 403")));
        assertFalse(ConnectionErrors.isConnectionError(null));
    }

    /**
     * As Cronet's request reports it (see CronetUrlRequest#onError)
     */
    private static NetworkException cronet(int errorCode) {
        return new NetworkException("Exception in CronetUrlRequest: ErrorCode=" + errorCode, null) {
            @Override
            public int getErrorCode() {
                return errorCode;
            }

            @Override
            public int getCronetInternalErrorCode() {
                return 0;
            }

            @Override
            public boolean immediatelyRetryable() {
                return false;
            }
        };
    }
}
