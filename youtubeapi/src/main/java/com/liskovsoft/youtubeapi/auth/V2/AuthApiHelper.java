package com.liskovsoft.youtubeapi.auth.V2;

import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;

public class AuthApiHelper {
    private static final String USER_CODE = "{\"client_id\":\"%s\",\"device_id\":\"%s\",\"model_name\":\"%s\",\"scope\":\"%s\"}";
    private static final String REFRESH_TOKEN = "{\"code\":\"%s\",\"client_id\":\"%s\",\"client_secret\":\"%s\",\"grant_type\":\"%s\"}";
    private static final String ACCESS_TOKEN = "{\"refresh_token\":\"%s\",\"client_id\":\"%s\",\"client_secret\":\"%s\",\"grant_type\":\"%s\"}";
    private static final String APP_SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content";
    private static final String GRANT_TYPE_DEFAULT = "http://oauth.net/grant_type/device/1.0";
    private static final String GRANT_TYPE_REFRESH = "refresh_token";
    private static final String MODEL_NAME = "ytlr::";
    /**
     * The YouTube VR app's OAuth client, fixed in it (morphe's OAuth2Requester has the same). The ANDROID_VR clients refuse the TV one's
     * tokens (HTTP 400 INVALID_ARGUMENT), which is read from youtube.com/tv (see AppService#getClientId).
     */
    static final String VR_CLIENT_ID = "652469312169-4lvs9bnhr9lpns9v451j5oivd81vjvu1.apps.googleusercontent.com";
    static final String VR_CLIENT_SECRET = "3fTWrBJI5Uojm1TK7_iJCW5Z";
    private static final String VR_USER_CODE = "{\"client_id\":\"%s\",\"device_id\":\"%s\",\"device_model\":\"%s\",\"scope\":\"%s\"}";
    private static final String VR_SCOPE = "https://www.googleapis.com/auth/youtube";
    /**
     * The VR app's name for the device it runs on, which the VR sign-in names on the account's devices: a Pico 4. The token isn't tied
     * to it: ANDROID_VR asks as a Quest 3 with it, and ANDROID_XR as a Galaxy XR.
     */
    private static final String VR_DEVICE_MODEL = "PICO4";

    public static String getAccountsListQuery() {
        return PostDataHelper.createQueryTV("\"accountReadMask\":{\"returnOwner\":true,\"returnBrandAccounts\":true,\"returnPersonaAccounts\":false}");
    }

    public static String getUserCodeQuery(String clientId) {
        return String.format(USER_CODE, clientId, MediaServiceData.instance().getDeviceId(), MODEL_NAME, APP_SCOPE);
    }

    public static String getVrUserCodeQuery() {
        return String.format(VR_USER_CODE, VR_CLIENT_ID, MediaServiceData.instance().getDeviceId(), VR_DEVICE_MODEL, VR_SCOPE);
    }

    public static String getRefreshTokenQuery(String deviceCode, String clientId, String clientSecret) {
        return String.format(REFRESH_TOKEN, deviceCode, clientId, clientSecret, GRANT_TYPE_DEFAULT);
    }

    public static String getAccessTokenQuery(String refreshToken, String clientId, String clientSecret) {
        return String.format(ACCESS_TOKEN, refreshToken, clientId, clientSecret, GRANT_TYPE_REFRESH);
    }
}
