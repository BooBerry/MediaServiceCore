package com.liskovsoft.youtubeapi.videoinfo.V2;

import androidx.annotation.Nullable;

import com.liskovsoft.youtubeapi.app.PoTokenGate;
import com.liskovsoft.youtubeapi.app.ReloadPlaybackGate;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.common.helpers.QueryBuilder;

public class VideoInfoApiHelper {
    public static String getVideoInfoQuery(AppClient client, String videoId, String clickTrackingParams) {
        return getVideoInfoQuery(client, videoId, clickTrackingParams, null);
    }

    /**
     * @param askedAs the visitor it's asked as, null for the client's own
     */
    static String getVideoInfoQuery(AppClient client, String videoId, String clickTrackingParams, @Nullable String askedAs) {
        return createCheckedQuery(client, videoId, clickTrackingParams, askedAs, client == AppClient.GEO);
    }

    /**
     * NOTE: enableGeoFix - Should use protobuf to bypass geo blocking.
     */
    private static String createCheckedQuery(AppClient client, String videoId, String clickTrackingParams, @Nullable String askedAs,
                                             boolean enableGeoFix) {
        // Important: use only for the clients that don't support auth.
        // Otherwise, google suggestions and history won't work (visitor data bug)
        return new QueryBuilder(client)
                .setVideoId(videoId)
                .setClickTrackingParams(clickTrackingParams)
                .setPoToken(PoTokenGate.getPoToken(client, videoId))
                .setVisitorData(askedAs != null ? askedAs : PoTokenGate.getVisitorData(client)) // after its poToken is made
                .setReloadPlaybackToken(ReloadPlaybackGate.getToken(videoId))
                .setLivingRoomPoTokenId(PoTokenGate.getLivingRoomPoTokenId(client))
                .enableGeoFix(enableGeoFix) // may break other functionality
                .build();
    }
}
