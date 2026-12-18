package com.liskovsoft.youtubeapi.auth.V2;

import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.common.models.auth.UserCode;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountsList;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import retrofit2.Call;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AuthService {
    private static final String TAG = AuthService.class.getSimpleName();
    private static AuthService sInstance;
    private final AuthApi mAuthApi;
    private static final int REFRESH_TOKEN_ATTEMPTS = 200;
    private static final long REFRESH_TOKEN_ATTEMPT_INTERVAL_MS = 3_000;
    private final AppService mAppService;

    private AuthService() {
        mAuthApi = RetrofitHelper.create(AuthApi.class);
        mAppService = AppService.instance();
    }

    public static AuthService instance() {
        if (sInstance == null) {
            sInstance = new AuthService();
        }

        return sInstance;
    }

    /**
     * Returns user code that user should apply on the page<br/>
     * <a href=https://youtube.com/activate>https://youtube.com/activate</a>
     * @return response with user code and device code
     */
    public UserCode getUserCode() {
        Call<UserCode> wrapper = mAuthApi.getUserCode(
                AuthApiHelper.getUserCodeQuery(mAppService.getClientId())
        );
        return RetrofitHelper.get(wrapper);
    }

    /**
     * Note, before calling this method user should apply the 'user code' on the page<br/>
     * <a href=https://youtube.com/activate>https://youtube.com/activate</a>
     * @param deviceCode the code contained inside the response of the method {@link #getUserCode()}
     * @return refresh token that should be stored inside the app registry for future use
     */
    public AccessToken getAccessToken(String deviceCode) {
        Call<AccessToken> wrapper = mAuthApi.getAccessToken(
                AuthApiHelper.getRefreshTokenQuery(
                        deviceCode,
                        mAppService.getClientId(),
                        mAppService.getClientSecret())
        );
        return RetrofitHelper.get(wrapper);
    }

    /**
     * Returns temporal access token that should be refreshed after some period of time
     * @param refreshToken token obtained from previous method
     * @return temporal access token
     */
    public AccessToken updateAccessToken(String refreshToken) {
        Call<AccessToken> wrapper = mAuthApi.updateAccessToken(
                AuthApiHelper.getAccessTokenQuery(refreshToken,
                        mAppService.getClientId(),
                        mAppService.getClientSecret())
        );
        return RetrofitHelper.getWithErrors(wrapper);
    }

    public AccessToken updateAccessTokenRaw(String rawJsonAuthData) {
        Call<AccessToken> wrapper = mAuthApi.updateAccessToken(rawJsonAuthData);
        return RetrofitHelper.get(wrapper);
    }

    /**
     * The user code of a sign-in to the YouTube VR app (see AuthApiHelper#VR_CLIENT_ID), to enter on its verification URL, Google's
     * device page (www.google.com/device)
     * @throws IllegalStateException without one, why with the host, e.g. "HTTP 429 (www.youtube.com)"
     */
    public UserCode getVrUserCode() {
        UserCode userCode = RetrofitHelper.getWithErrors(mAuthApi.getUserCode(AuthApiHelper.getVrUserCodeQuery()));

        if (userCode == null || userCode.getDeviceCode() == null) {
            throw new IllegalStateException(RetrofitHelper.takeNoAnswerReason());
        }

        return userCode;
    }

    /**
     * The VR app's sign-in's tokens (see getVrUserCode), once the code was entered. Polled as often as its answer says, till it expires.
     * @throws IllegalStateException when the code expired unentered
     */
    public AccessToken getVrAccessTokenWait(UserCode userCode) throws InterruptedException {
        long intervalMs = Math.max(REFRESH_TOKEN_ATTEMPT_INTERVAL_MS, userCode.getInterval() * 1_000L);
        // Its codes last 30 min (2026-12-18), the TV one's attempts 10
        long expiresInMs = userCode.getExpiresIn() > 0 ? userCode.getExpiresIn() * 1_000L : REFRESH_TOKEN_ATTEMPTS * REFRESH_TOKEN_ATTEMPT_INTERVAL_MS;

        for (long waitedMs = 0; waitedMs < expiresInMs; waitedMs += intervalMs) {
            Thread.sleep(intervalMs);

            AccessToken token = RetrofitHelper.get(mAuthApi.getAccessToken(AuthApiHelper.getRefreshTokenQuery(userCode.getDeviceCode(),
                    AuthApiHelper.VR_CLIENT_ID, AuthApiHelper.VR_CLIENT_SECRET)));

            if (token != null && token.getRefreshToken() != null) {
                return token;
            }
        }

        throw new IllegalStateException("VR sign-in code expired unentered");
    }

    /**
     * Of the VR app's sign-in (see getVrUserCode)
     * @throws IllegalStateException when refused, e.g. "AuthError: invalid_grant (www.youtube.com)" for a sign-in taken back
     */
    public AccessToken updateVrAccessToken(String refreshToken) {
        return RetrofitHelper.getWithErrors(mAuthApi.updateAccessToken(AuthApiHelper.getAccessTokenQuery(refreshToken,
                AuthApiHelper.VR_CLIENT_ID, AuthApiHelper.VR_CLIENT_SECRET)));
    }

    /**
     * The accounts of the sign-in whose authorization header this is, e.g. a VR one's (see getVrUserCode): the selected account's
     * header isn't used
     * @throws IllegalStateException without them, why with the host
     */
    public List<AccountInt> getAccounts(String authorization) throws Exception {
        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", authorization);

        List<AccountInt> accounts = RetrofitOkHttpHelper.callWithAuthHeaders(headers, () -> getAccounts());

        if (accounts == null) {
            throw new IllegalStateException(RetrofitHelper.takeNoAnswerReason());
        }

        return accounts;
    }

    public AccessToken getAccessTokenWait(String deviceCode) throws InterruptedException {
        AccessToken tokenResult = null;

        for (int i = 0; i < REFRESH_TOKEN_ATTEMPTS; i++) {
            Thread.sleep(REFRESH_TOKEN_ATTEMPT_INTERVAL_MS);

            tokenResult = getAccessToken(deviceCode);

            if (tokenResult != null && tokenResult.getRefreshToken() != null) {
                break;
            }
        }

        if (tokenResult != null && tokenResult.getRefreshToken() != null) {
            return tokenResult;
        } else {
            String msg = String.format("Error. Refresh token is empty!\nDebug data: device code: %s, client id: %s, client secret: %s\nError msg: %s",
                    deviceCode,
                    mAppService.getClientId(),
                    mAppService.getClientSecret(),
                    tokenResult != null ? tokenResult.getError() : "");

            Log.e(TAG, msg);
            throw new IllegalStateException(msg);
        }
    }

    /**
     * NOTE: Requires the auth header to be set before the call
     */
    @Nullable
    public List<AccountInt> getAccounts() {
        Call<AccountsList> wrapper = mAuthApi.getAccountsList(AuthApiHelper.getAccountsListQuery());

        AccountsList accountsList = RetrofitHelper.get(wrapper);

        return accountsList != null ? accountsList.getAccounts() : null;
    }
}
