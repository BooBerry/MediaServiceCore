package com.liskovsoft.googlecommon.common.helpers;

import androidx.annotation.Nullable;

import org.chromium.net.NetworkException;

import okhttp3.HttpUrl;

import java.io.InterruptedIOException;
import java.security.cert.CertificateNotYetValidException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLPeerUnverifiedException;

/**
 * Whether a request failed on its connection: it didn't connect, its name didn't resolve, or its answer didn't come. Not an answer
 * of the server (a response code, a body that doesn't parse): one that failed so says nothing of the client or what was asked.
 * The app's fixes go by it (e.g. ErrorFixerController: the network, not the client), so it's told from the exception itself, through
 * its causes (each layer wraps it: OkHttpManager and RetrofitHelper in an IllegalStateException, the player in an
 * HttpDataSourceException). Cronet's are told by their error code (see NetworkException).
 */
public final class ConnectionErrors {
    public static final String TIMED_OUT = "timed out";
    public static final String NO_ADDRESS = "name not resolved";
    public static final String REFUSED = "refused";
    public static final String UNREACHABLE = "unreachable";
    /**
     * The device has no network: Cronet says so (ERR_INTERNET_DISCONNECTED), where another engine's request fails in its lookup
     */
    public static final String DISCONNECTED = "no network";
    /**
     * E.g. "Trust anchor for certification path not found": something else answered for the server (a captive portal, a filter)
     */
    public static final String TLS_FAILED = "TLS failed";
    /**
     * E.g. "Connection reset", "Broken pipe"
     */
    public static final String BROKEN = "connection broken";
    /**
     * Of OkHttpManager's exception for a request that got no answer, before its URL (see OkHttpManager#doRequest)
     */
    private static final String REQUEST_TO = "request to ";

    private ConnectionErrors() {
    }

    public static boolean isConnectionError(@Nullable Throwable error) {
        return describe(error) != null;
    }

    /**
     * Of the first connection failure among it and its causes, e.g. "timed out". Null for one that isn't a connection's, and for an
     * interrupted request that didn't time out: it was cancelled. One that failed at once (refused, unreachable) with another route's
     * that took its time suppressed in it, the latter's (see #describeSlowRoute).
     */
    @Nullable
    public static String describe(@Nullable Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String description = describeOne(cause);

            if (description != null) {
                String slowRoute = REFUSED.equals(description) || UNREACHABLE.equals(description) ? describeSlowRoute(cause) : null;
                return slowRoute != null ? slowRoute : description;
            }

            if (cause.getCause() == cause) {
                break;
            }
        }

        return null;
    }

    /**
     * Why a connection wasn't made, by the system's error, its own or its cause's (OkHttp's "Failed to connect to host" has none of its
     * own): an address the network has no way to reads as "unreachable", not as a server that refused. HMB96AME: IPv6 addresses on a
     * network without IPv6, failed in 1-6 ms, "refused (www.youtube.com)".
     */
    public static String describeConnect(ConnectException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();

            if (message != null) {
                if (message.contains("ENETUNREACH") || message.contains("EHOSTUNREACH") || message.contains("EADDRNOTAVAIL")) {
                    return UNREACHABLE;
                }

                if (message.contains("ETIMEDOUT")) {
                    return TIMED_OUT;
                }
            }

            if (cause.getCause() == cause) {
                break;
            }
        }

        return REFUSED;
    }

    /**
     * As #describe, for what a person reads: a TLS failure whose certificate named another party than the server says whose (see
     * #certificateOwnerOf), e.g. "TLS failed, answered with B31s's certificate". GFPDXMFC #6, #7: a Huawei LTE router (CN=B31s)
     * answered for www.youtube.com, and the user was told "TLS failed (www.youtube.com)". One whose certificate wasn't valid yet on the
     * device's date says the date (see #isDeviceDateWrong), e.g. "TLS failed, the device's date is 2017-01-01". Its start is
     * #describe's, which code goes by.
     */
    @Nullable
    public static String describeForPerson(@Nullable Throwable error) {
        String description = describe(error);

        if (!TLS_FAILED.equals(description)) {
            return description;
        }

        if (isDeviceDateWrong(error)) {
            return description + ", the device's date is " + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        }

        String owner = certificateOwnerOf(error);

        return owner != null ? description + ", answered with " + owner + "'s certificate" : description;
    }

    /**
     * A TLS failure for a certificate not valid yet on the device's date (CertificateNotYetValidException): a server's certificate is
     * valid from when it was issued, so the device's clock is behind, e.g. not set yet after a boot. 24HGQG0D #1: a Mi Box 3 with no
     * clock of its own asked for its Home section 54 s after a boot, its date 2017-01-01, and was told "TLS failed (www.youtube.com)":
     * the real cause, its date, wasn't said.
     */
    public static boolean isDeviceDateWrong(@Nullable Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof CertificateNotYetValidException) {
                return true;
            }

            if (cause.getCause() == cause) {
                break;
            }
        }

        return false;
    }

    /**
     * Of a TLS failure whose certificate didn't name the server (OkHttp's SSLPeerUnverifiedException: "Hostname www.youtube.com not
     * verified: … DN: CN=B31s, O=Huawei, …"), who it named instead: its common name, else its organization, e.g. B31s. Something else
     * answered for the server: a router's portal, a filter, a proxy. Null for another failure, or none named.
     */
    @Nullable
    public static String certificateOwnerOf(@Nullable Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SSLPeerUnverifiedException) {
                return ownerOfDn(cause.getMessage());
            }

            if (cause.getCause() == cause) {
                break;
            }
        }

        return null;
    }

    @Nullable
    private static String ownerOfDn(@Nullable String message) {
        int dn = message != null ? message.indexOf("DN: ") : -1;

        if (dn < 0) {
            return null;
        }

        int end = message.indexOf('\n', dn);
        String names = message.substring(dn + 4, end > 0 ? end : message.length());
        String commonName = null;
        String organization = null;

        for (String part : names.split(",")) {
            String name = part.trim();

            if (name.startsWith("CN=")) {
                commonName = name.substring(3).trim();
            } else if (name.startsWith("O=")) {
                organization = name.substring(2).trim();
            }
        }

        String owner = commonName != null && !commonName.isEmpty() ? commonName : organization;

        // A name, not whatever text the certificate carries: told on the screen and in reports
        return owner != null && owner.matches("[\\w .*-]{1,64}") ? owner : null;
    }

    /**
     * Of the first connection failure among it and its causes (see #describeForPerson), with the host of the request that failed when
     * its exception names it, e.g. "TLS failed (www.google.com)": BotGuard's requests go to two hosts, www.youtube.com and the
     * interpreter's www.google.com, and a network may block one only (N888ND4C: www.google.com failed TLS for days while YouTube
     * played). Null as #describe is.
     */
    @Nullable
    public static String describeWithHost(@Nullable Throwable error) {
        String description = describeForPerson(error);

        if (description == null) {
            return null;
        }

        String host = hostOf(error);

        return host != null ? description + " (" + host + ")" : description;
    }

    /**
     * Of the request that failed, its host, e.g. www.google.com: OkHttpManager names its URL in the exception it throws ("Interrupted
     * OkHttp request to https://…", see OkHttpManager#doRequest). Null for none named among it and its causes.
     */
    @Nullable
    public static String hostOf(@Nullable Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            int index = message != null ? message.indexOf(REQUEST_TO) : -1;

            if (index >= 0) {
                String url = message.substring(index + REQUEST_TO.length()).trim();
                int space = url.indexOf(' ');
                HttpUrl parsed = HttpUrl.parse(space > 0 ? url.substring(0, space) : url);

                if (parsed != null) {
                    return parsed.host();
                }
            }

            if (cause.getCause() == cause) {
                break;
            }
        }

        return null;
    }

    /**
     * Of the other routes' failures OkHttp's fast fallback suppressed in the one it throws (the first route's), one that took its time: a
     * timeout or a TLS failure. CXDK96NY, WJC1078J, KZT4NKF7, V621CS34: IPv6 refused in 5 ms, then IPv4's TLS handshake timed out after
     * 12 s, and every load error read "refused". Null for none.
     */
    @Nullable
    private static String describeSlowRoute(Throwable error) {
        for (Throwable suppressed : error.getSuppressed()) {
            String description = describe(suppressed);

            if (TIMED_OUT.equals(description) || TLS_FAILED.equals(description)) {
                return description;
            }
        }

        return null;
    }

    @Nullable
    private static String describeOne(Throwable error) {
        // Cronet's (the player's engine, see CronetDataSource): its error code, the message being the net:: error's name. A Wi-Fi drop
        // read as Cronet's own failure switched the player's engine for good (3TKGJY3Z #3: ERR_INTERNET_DISCONNECTED).
        if (error instanceof NetworkException) {
            return describeCronet(((NetworkException) error).getErrorCode());
        }

        if (error instanceof SocketTimeoutException) {
            return TIMED_OUT;
        }

        // Interrupted: cancelled (e.g. the thread stopped), not the connection's
        if (error instanceof InterruptedIOException) {
            return null;
        }

        if (error instanceof UnknownHostException) {
            return NO_ADDRESS;
        }

        if (error instanceof NoRouteToHostException) {
            return UNREACHABLE;
        }

        if (error instanceof ConnectException) {
            return describeConnect((ConnectException) error);
        }

        if (error instanceof SSLException) {
            return TLS_FAILED;
        }

        if (error instanceof SocketException) {
            String message = error.getMessage();
            // Closed by the app (a cancelled call), not by the network
            return "Socket closed".equals(message) || "Socket is closed".equals(message) ? null : BROKEN;
        }

        return null;
    }

    /**
     * Of a Cronet request that failed (see NetworkException#getErrorCode). Null for QUIC's protocol failing and any other error: the
     * protocol's or the engine's, which another engine may not have (e.g. a network that blocks QUIC).
     */
    @Nullable
    private static String describeCronet(int errorCode) {
        switch (errorCode) {
            case NetworkException.ERROR_HOSTNAME_NOT_RESOLVED:
                return NO_ADDRESS;
            case NetworkException.ERROR_INTERNET_DISCONNECTED:
                return DISCONNECTED;
            case NetworkException.ERROR_TIMED_OUT:
            case NetworkException.ERROR_CONNECTION_TIMED_OUT:
                return TIMED_OUT;
            case NetworkException.ERROR_CONNECTION_REFUSED:
                return REFUSED;
            case NetworkException.ERROR_ADDRESS_UNREACHABLE:
                return UNREACHABLE;
            case NetworkException.ERROR_NETWORK_CHANGED:
            case NetworkException.ERROR_CONNECTION_CLOSED:
            case NetworkException.ERROR_CONNECTION_RESET:
                return BROKEN;
            default:
                return null;
        }
    }
}
