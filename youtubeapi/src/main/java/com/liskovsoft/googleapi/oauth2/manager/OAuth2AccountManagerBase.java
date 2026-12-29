package com.liskovsoft.googleapi.oauth2.manager;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.common.models.auth.AuthHeader;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The authorization of Drive's requests: of the Drive sign-in of the account in use (see getRefreshToken), sent with those requests
 * only (see getAuthHeaders), not shared with YouTube's
 */
public abstract class OAuth2AccountManagerBase {
    private static final String TAG = OAuth2AccountManagerBase.class.getSimpleName();
    /**
     * Without a Drive sign-in for the account in use
     */
    public static final String NOT_SIGNED_IN = "Not signed in to Google Drive";
    /**
     * Of each Drive sign-in's refresh token, the header made with it: one account's never goes with another's requests. Made again
     * before it expires (see AuthHeader#isFresh).
     */
    private final Map<String, AuthHeader> mAuthHeaders = new ConcurrentHashMap<>();
    /**
     * Set by a test (see setAuthorizationHeader): every request goes with it
     */
    @Nullable
    private volatile AuthHeader mTestAuthHeader;
    /**
     * The last one a request got 401 with: a request made with it later is retried with the one made instead (see onUnauthorized)
     */
    private volatile String mRejectedHeader;
    /**
     * The refresh token of the header a request got 401 with last (see mRejectedHeader)
     */
    private String mRejectedRefreshToken;
    /**
     * When a 401 last made a header be made again (see AuthHeader#MIN_UNAUTHORIZED_INTERVAL_MS)
     */
    private long mUnauthorizedTimeMs;

    protected OAuth2AccountManagerBase() {
        RetrofitOkHttpHelper.addUnauthorizedHandler(this::onUnauthorized);
    }

    /**
     * Of the Drive sign-in of the account in use, null for none
     */
    @Nullable
    protected abstract String getRefreshToken();

    protected abstract AccessToken obtainAccessToken(String refreshToken);

    /**
     * The Drive sign-in was taken back ("AuthError: invalid_grant"): forgotten, the account signs in again
     */
    protected abstract void onRevoked(String refreshToken);

    /**
     * The header of the account in use made ahead, when it has a Drive sign-in
     */
    public void checkAuth() {
        String refreshToken = getRefreshToken();

        if (refreshToken == null) {
            return;
        }

        try {
            getAuthHeader(refreshToken);
        } catch (RuntimeException e) {
            // Made again by the next request, which fails with why (see getAuthHeaders)
            Log.e(TAG, "Can't make the Drive header: %s", e.getMessage());
        }
    }

    /**
     * The headers of Drive's requests (see RetrofitOkHttpHelper#callWithAuthHeaders): the authorization of the Drive sign-in of the account
     * in use, never the TV sign-in's or another account's
     * @return null in a unit test without a Drive sign-in: its requests go with the headers the test set
     * @throws IllegalStateException without a Drive sign-in (NOT_SIGNED_IN), or when the header can't be made, why with the host (e.g.
     * "timed out (oauth2.googleapis.com)", "AuthError: invalid_grant")
     */
    @Nullable
    public Map<String, String> getAuthHeaders() {
        AuthHeader testAuthHeader = mTestAuthHeader;
        String header;

        if (testAuthHeader != null) {
            header = testAuthHeader.header;
        } else {
            String refreshToken = getRefreshToken();

            if (refreshToken == null) {
                if (Helpers.isJUnitTest()) {
                    return null;
                }

                throw new IllegalStateException(NOT_SIGNED_IN);
            }

            header = getAuthHeader(refreshToken).header;
        }

        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", header);

        return headers;
    }

    /**
     * For testing purposes
     */
    public void setAuthorizationHeader(String authorizationHeader) {
        mTestAuthHeader = AuthHeader.of(authorizationHeader, System.currentTimeMillis(), 0);
    }

    public void invalidateCache() {
        mAuthHeaders.clear();
    }

    /**
     * A Drive sign-in just made: its first header, without a request
     * @param createdMs when its token was asked for
     */
    protected void onSignedIn(String refreshToken, AccessToken token, long createdMs) {
        AuthHeader authHeader = AuthHeader.from(token, createdMs);

        if (authHeader != null) {
            mAuthHeaders.put(refreshToken, authHeader);
        }
    }

    /**
     * A Drive sign-in forgotten: its header isn't used
     * @param refreshToken null for none
     */
    protected void onSignedOut(@Nullable String refreshToken) {
        if (refreshToken != null) {
            mAuthHeaders.remove(refreshToken);
        }
    }

    /**
     * A request with the header got 401: its token was revoked or expired early. It's made again, once for the requests that had it.
     * @return the header to retry with, null when it isn't this manager's
     */
    @Nullable
    private String onUnauthorized(String header) {
        // Not Drive's (e.g. a YouTube request's): not held behind a Drive header being made
        if (!header.equals(mRejectedHeader) && findRefreshToken(header) == null) {
            return null;
        }

        return onDriveUnauthorized(header);
    }

    @Nullable
    private synchronized String onDriveUnauthorized(String header) {
        if (!header.equals(mRejectedHeader)) {
            String refreshToken = findRefreshToken(header);
            long nowMs = System.currentTimeMillis();

            if (refreshToken == null || (nowMs >= mUnauthorizedTimeMs && nowMs - mUnauthorizedTimeMs < AuthHeader.MIN_UNAUTHORIZED_INTERVAL_MS)) {
                return null;
            }

            mUnauthorizedTimeMs = nowMs;
            mRejectedHeader = header;
            mRejectedRefreshToken = refreshToken;
            mAuthHeaders.remove(refreshToken);
        }

        return getAuthHeader(mRejectedRefreshToken).header;
    }

    @Nullable
    private String findRefreshToken(String header) {
        for (Map.Entry<String, AuthHeader> entry : mAuthHeaders.entrySet()) {
            if (header.equals(entry.getValue().header)) {
                return entry.getKey();
            }
        }

        return null;
    }

    /**
     * The one made with the token before while it's fresh, else made now. Authorization should be updated periodically (see expire_in
     * field in response).
     * @throws IllegalStateException when it can't be made, why with the host. A sign-in taken back ("AuthError: invalid_grant") is
     * forgotten (see onRevoked).
     */
    private synchronized AuthHeader getAuthHeader(String refreshToken) {
        AuthHeader authHeader = mAuthHeaders.get(refreshToken);

        if (authHeader != null && authHeader.isFresh()) {
            return authHeader;
        }

        Log.d(TAG, "Updating authorization header...");

        long createdMs = System.currentTimeMillis();
        AccessToken token;

        try {
            token = obtainAccessToken(refreshToken);
        } catch (RuntimeException e) {
            if (Helpers.startsWith(e.getMessage(), "AuthError: invalid_grant")) {
                Log.e(TAG, "The Drive sign-in was taken back (%s): forgotten", e.getMessage());
                mAuthHeaders.remove(refreshToken);
                onRevoked(refreshToken);
            }

            throw e;
        }

        authHeader = AuthHeader.from(token, createdMs);

        if (authHeader == null) {
            // E.g. "timed out (oauth2.googleapis.com)"
            throw new IllegalStateException(RetrofitHelper.takeNoAnswerReason());
        }

        mAuthHeaders.put(refreshToken, authHeader);

        return authHeader;
    }
}
