package com.liskovsoft.youtubeapi.app;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.app.models.AppInfo;
import com.liskovsoft.youtubeapi.app.models.TvConfig;
import com.liskovsoft.youtubeapi.app.playerdata.PlayerDataExtractor;
import com.liskovsoft.youtubeapi.auth.V1.AuthApi;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import kotlin.Pair;

public class AppService {
    private static AppService sInstance;
    private final AppServiceCore mAppServiceCore;
    /**
     * Read without the lock: a call doesn't wait for another one's player load (see getClientPlaybackNonce)
     */
    private volatile String mClientPlaybackNonce;

    private AppService() {
        mAppServiceCore = new AppServiceCoreCached();
    }

    public static AppService instance() {
        if (sInstance == null) {
            sInstance = new AppService();
        }

        return sInstance;
    }

    /**
     * Extracts signature used in music videos
     */
    public String extractSig(String sParam) {
        if (sParam == null) {
            return null;
        }

        return extractSig(Collections.singletonList(sParam)).get(0);
    }

    /**
     * Extracts signature used in music videos
     */
    public List<String> extractSig(List<String> sParams) {
        PlayerDataExtractor playerDataExtractor = mAppServiceCore.getPlayerDataExtractor();

        if (playerDataExtractor == null) {
            return null;
        }

        return playerDataExtractor.extractSig(sParams);
    }

    public String extractNSig(String nParam) {
        if (nParam == null) {
            return null;
        }

        PlayerDataExtractor playerDataExtractor = mAppServiceCore.getPlayerDataExtractor();

        if (playerDataExtractor == null) {
            return null;
        }

        return playerDataExtractor.extractNSig(nParam);
    }

    /**
     * nParams - throttle params<br/>
     * sParams - signature used in music videos
     */
    public Pair<List<String>, List<String>> bulkSigExtract(List<String> nParams, List<String> sParams) {
        return bulkSigExtract(null, nParams, sParams);
    }

    /**
     * nParams - throttle params<br/>
     * sParams - signature used in music videos
     */
    public Pair<List<String>, List<String>> bulkSigExtract(@Nullable AppClient client, List<String> nParams, List<String> sParams) {
        if (Helpers.allNulls(nParams, sParams)) {
            return null;
        }

        PlayerDataExtractor playerDataExtractor = mAppServiceCore.getPlayerDataExtractor(client);

        if (playerDataExtractor == null) {
            return null;
        }

        return playerDataExtractor.bulkSigExtract(nParams, sParams);
    }

    public List<String> extractNSig(List<String> nParams) {
        if (Helpers.allNulls(nParams)) {
            return null;
        }

        List<String> result = new ArrayList<>();

        String previousNParam = null;
        String previousNSig = null;

        for (String nParam : nParams) {
            if (Helpers.equals(nParam, previousNParam)) {
                result.add(previousNSig);
                continue;
            }

            String nSig = extractNSig(nParam);

            result.add(nSig);

            previousNParam = nParam;
            previousNSig = nSig;
        }

        return result;
    }

    /**
     * NOTE: Unique per video info instance<br/>
     * A nonce is a unique value chosen by an entity in a protocol, and it is used to protect that entity against attacks which fall under the very large umbrella of "replay".
     */
    public String getClientPlaybackNonce() {
        return getClientPlaybackNonce(null);
    }

    /**
     * NOTE: Unique per video info instance<br/>
     * A nonce is a unique value chosen by an entity in a protocol, and it is used to protect that entity against attacks which fall under the very large umbrella of "replay".
     */
    public String getClientPlaybackNonce(@Nullable AppClient client) {
        String nonce = mClientPlaybackNonce;

        if (nonce != null) {
            return nonce;
        }

        if (isPlayerSkipped(client)) {
            synchronized (this) {
                if (mClientPlaybackNonce == null) {
                    // As a player whose own code for it isn't found (see WebPlayerDataExtractor#createClientPlaybackNonce)
                    mClientPlaybackNonce = YouTubeHelper.generateCPNParameter2();
                }

                return mClientPlaybackNonce;
            }
        }

        // Not under the lock: the TV request held it for the subtitles' web player load (3.5 s on a cold start with a new player). The
        // player's load waits on that player's lock only.
        PlayerDataExtractor playerDataExtractor = mAppServiceCore.getPlayerDataExtractor(client);

        if (playerDataExtractor == null) {
            return null;
        }

        synchronized (this) {
            // One per video: a call that got here first made it
            if (mClientPlaybackNonce == null) {
                mClientPlaybackNonce = playerDataExtractor.createClientPlaybackNonce();
            }

            return mClientPlaybackNonce;
        }
    }

    public void resetClientPlaybackNonce() {
        // Not by a fetch another one went on beside (see FormatInfoWrapper#takeLock): the nonce is the request's of that one, whose
        // video plays, and its history goes with it. Asked and written as one step (see FormatInfoWrapper#writeUnlessSuperseded).
        FormatInfoWrapper.writeUnlessSuperseded(() -> mClientPlaybackNonce = null);
    }

    /**
     * The nonce of the last player request, null when none is made yet: not made here
     */
    @Nullable
    public String peekClientPlaybackNonce() {
        return mClientPlaybackNonce;
    }

    /**
     * The nonce of the video playing again, after a player request for another one (see FormatInfoWrapper#prefetchFormatInfo): its
     * history goes with the nonce of its own request (see TrackingService#updateWatchTime)
     */
    public void setClientPlaybackNonce(@Nullable String nonce) {
        // As resetClientPlaybackNonce
        FormatInfoWrapper.writeUnlessSuperseded(() -> mClientPlaybackNonce = nonce);
    }

    /**
     * Constant used in {@link AuthApi}
     */
    public String getClientId() {
        return mAppServiceCore.getClientId();
    }

    /**
     * Constant used in {@link AuthApi}
     */
    public String getClientSecret() {
        return mAppServiceCore.getClientSecret();
    }

    /**
     * Used in get_video_info
     */
    public String getSignatureTimestamp() {
        return getSignatureTimestamp(null);
    }

    /**
     * Used in get_video_info
     */
    public String getSignatureTimestamp(@Nullable AppClient client) {
        if (isPlayerSkipped(client)) {
            return null;
        }

        PlayerDataExtractor playerDataExtractor = mAppServiceCore.getPlayerDataExtractor(client);

        if (playerDataExtractor == null) {
            return null;
        }

        return playerDataExtractor.getSignatureTimestamp();
    }

    /**
     * Used with get_video_info, anonymous search and suggestions
     */
    public String getVisitorData() {
        return mAppServiceCore.getVisitorData();
    }

    public void invalidateCache() {
        mAppServiceCore.invalidateCache();
    }

    public void refreshCacheIfNeeded() {
        mAppServiceCore.refreshCacheIfNeeded();
    }

    /**
     * Gets the player's data ready for the client's formats, ahead of the first video (e.g. while the user browses)
     */
    public void warmUpPlayerData(@Nullable AppClient client) {
        PlayerDataExtractor playerDataExtractor = mAppServiceCore.getPlayerDataExtractor(client);

        if (playerDataExtractor != null) {
            playerDataExtractor.warmUp();
        }
    }

    /**
     * Visitor data is bound to specific js files versions.<br/>
     * After reset user will get the latest js file versions.
     */
    public void invalidateVisitorData() {
        mAppServiceCore.invalidateVisitorData();
    }

    public boolean isPlayerCacheActual() {
        return mAppServiceCore.isPlayerCacheActual();
    }

    /**
     * The client's player data is ready for its first extraction (see warmUpPlayerData)
     */
    public boolean isPlayerDataWarm(@Nullable AppClient client) {
        return mAppServiceCore.isPlayerDataWarm(client);
    }

    /**
     * The client's formats would wait for its player being preprocessed (see VideoInfoService#askReadyClientFirst)
     */
    public boolean isPlayerToPreprocess(@Nullable AppClient client) {
        return mAppServiceCore.isPlayerToPreprocess(client);
    }

    /**
     * The client's request goes without the player's timestamp, and with a nonce of our own: its formats need no player script (see
     * AppClient#isPlayerJsRequired), and none is loaded. KWBGDHPX 12-15 09:23:40: a reload's VISIONOS attempt waited 33.4 s for a new web
     * player, for its timestamp only.
     */
    private boolean isPlayerSkipped(@Nullable AppClient client) {
        return client != null && !client.isPlayerJsRequired() && !mAppServiceCore.isPlayerLoaded(client);
    }

    /**
     * The app info is due its refresh within the hour, or past it, or a new TV player another one stood in for is preprocessed, due its
     * swap (see refreshPlayerData)
     */
    public boolean isPlayerDataToRefresh() {
        return mAppServiceCore.isPlayerDataToRefresh();
    }

    /**
     * Gets the app info again before it's due, and loads the player of its url if YouTube changed it, in the background: otherwise the
     * next fetch does, and a new player's load took 10 s of a start on a Shield. Not while a fetch runs: its request and its decipher
     * would go by different players.
     */
    public void refreshPlayerData(@Nullable AppClient client) {
        mAppServiceCore.refreshPlayerData(client);
    }

    /**
     * Before the refresh, while fetches run (see refreshPlayerData): the app info got again, and the player of a new url made ready, a
     * load of seconds. The refresh puts them in use.
     */
    public void preparePlayerDataRefresh(@Nullable AppClient client) {
        mAppServiceCore.preparePlayerDataRefresh(client);
    }

    @NonNull
    public Context getContext() {
        Context context = GlobalPreferences.isInitialized() ? GlobalPreferences.sInstance.getContext() : null;

        if (context == null) {
            throw new IllegalStateException("The Context isn't initialized yet");
        }

        return context;
    }

    public TvConfig getTvConfig() {
        return mAppServiceCore.getTvConfig();
    }

    public AppInfo getAppInfo(String userAgent) {
        return mAppServiceCore.getAppInfo(userAgent);
    }
}
