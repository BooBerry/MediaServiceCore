package com.liskovsoft.youtubeapi.lounge;

import com.liskovsoft.sharedutils.helpers.Helpers;

public class BindParams {
    //public static final String DEVICE_ID = "2a026ce9-4429-4c5e-8ef5-0101eddf5671"; // Should be random UUID
    public static final String ZX = "xxxxxxxxxxxx";
    public static final String RID = "1337";
    public static final String AID = "42";
    public static final String APP = "lb-v4";
    public static final String ACCESS_TYPE = "permanent";
    public static final String QR = "1";
    /**
     * The screen id's secret (see ScreenId#getScreenIdSecret), which every screen request of the lounge has carried since 2026-12-15:
     * without it get_pairing_code, register_pairing_code and bc/bind answer HTTP 403 "Invalid or missing screen id secret."
     */
    public static final String SCREEN_ID_SECRET = "screenIdSecret";
    /**
     * Sent with SCREEN_ID_SECRET, as youtube.com/tv does
     */
    public static final String ENFORCE_SCREEN_ID_SECRET = "enforce_screen_id_secret_validation";
    public static final String ENFORCE_SCREEN_ID_SECRET_VALUE = "true";
    private static final String BASE_BIND_URL = "https://www.youtube.com/api/lounge/bc/bind" +
            "?device=LOUNGE_SCREEN" +
            "&theme=cl" +
            "&capabilities=dsp%2Cmic%2Cdpa" +
            "&mdxVersion=2" +
            "&VER=8" +
            "&v=2" +
            "&t=1" +
            "&app=" + APP +
            "&AID=" + AID +
            "&zx=" + ZX;

    public static final String TEST_DATA_URL = BASE_BIND_URL + "&MODE=init";
    public static final String BIND_DATA_URL = BASE_BIND_URL + "&RID=" + BindParams.RID;
    private static final String BIND_RPC_URL = BASE_BIND_URL + "&RID=rpc&CI=0";

    public static String createBindRpcUrl(String screenName,
                                          String deviceId,
                                          String loungeToken,
                                          String sessionId,
                                          String gSessionId,
                                          String screenIdSecret) {
        String url = String.format("%s&name=%s&id=%s&loungeIdToken=%s&SID=%s&gsessionid=%s",
                BIND_RPC_URL,
                screenName,
                deviceId,
                loungeToken,
                sessionId,
                gSessionId);

        if (screenIdSecret == null) {
            return url;
        }

        // Base64: its '+', '/' and '=' are encoded, a bare '+' would reach the server as a space
        return String.format("%s&%s=%s&%s=%s",
                url,
                SCREEN_ID_SECRET,
                Helpers.encode(screenIdSecret),
                ENFORCE_SCREEN_ID_SECRET,
                ENFORCE_SCREEN_ID_SECRET_VALUE);
    }
}
