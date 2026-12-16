package com.liskovsoft.youtubeapi.lounge.models.bind;

import com.liskovsoft.googlecommon.common.converters.regexp.RegExp;

/**
 * Of generate_screen_id?enable_screen_id_secret_generation=true: {"screenId":"<64 hex>","screenIdSecret":"<base64>"}.<br/>
 * Without the flag the answer is a plain 26-char id that the lounge refuses (HTTP 403 "Invalid or missing screen id secret."), so it
 * isn't read: both fields stay null.
 */
public class ScreenId {
    @RegExp("\"screenId\"\\s*:\\s*\"([^\"]+)\"")
    private String mScreenId;

    @RegExp("\"screenIdSecret\"\\s*:\\s*\"([^\"]+)\"")
    private String mScreenIdSecret;

    public String getScreenId() {
        return mScreenId;
    }

    /**
     * Sent with every screen request of the lounge (see BindParams#SCREEN_ID_SECRET)
     */
    public String getScreenIdSecret() {
        return mScreenIdSecret;
    }
}
