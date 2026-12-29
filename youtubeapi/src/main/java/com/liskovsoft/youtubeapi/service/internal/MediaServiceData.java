package com.liskovsoft.youtubeapi.service.internal;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.sharedutils.helpers.AppInfoHelpers;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.sharedutils.prefs.SharedPreferencesBase;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.app.PoTokenGate;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.app.models.cached.AppInfoCached;
import com.liskovsoft.youtubeapi.app.models.cached.ClientDataCached;
import com.liskovsoft.youtubeapi.app.playerdata.PlayerExtractorCache;
import com.liskovsoft.youtubeapi.app.potokencloud.PoTokenResponse;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.reactivex.disposables.Disposable;

public class MediaServiceData {
    private static final String TAG = MediaServiceData.class.getSimpleName();
    private static final int FORMATS_NONE = 0;
    public static final int FORMATS_ALL = Integer.MAX_VALUE;
    public static final int FORMATS_ADAPTIVE = 1;
    public static final int FORMATS_URL = 1 << 1;
    public static final int FORMATS_EXTENDED_HLS = 1 << 2;
    public static final int CONTENT_NONE = 0;
    public static final int CONTENT_MIXES = 1;
    public static final int CONTENT_WATCHED_HOME = 1 << 1;
    public static final int CONTENT_WATCHED_SUBSCRIPTIONS = 1 << 2;
    public static final int CONTENT_SHORTS_HOME = 1 << 3;
    public static final int CONTENT_SHORTS_SEARCH = 1 << 4;
    // 1 << 5 was Watched in Watch later, which the Remove watched videos of the Watch later section replaced. Not reused: settings saved before keep it.
    public static final int CONTENT_SHORTS_SUBSCRIPTIONS = 1 << 6;
    /**
     * Shorts hidden from History, which has them on a row of their own since. Not read anymore, and not part of
     * {@link #CONTENT_SHORTS_ALL}; the bit isn't reused: settings saved before keep it.
     */
    public static final int CONTENT_SHORTS_HISTORY = 1 << 7;
    public static final int CONTENT_UPCOMING_CHANNEL = 1 << 8;
    public static final int CONTENT_UPCOMING_HOME = 1 << 9;
    /**
     * Shorts hidden from Trending, which YouTube removed. Only part of {@link #CONTENT_SHORTS_ALL_OLD}; the bit isn't reused.
     */
    static final int CONTENT_SHORTS_TRENDING_OLD = 1 << 10;
    public static final int CONTENT_UPCOMING_SUBSCRIPTIONS = 1 << 11;
    public static final int CONTENT_STREAMS_SUBSCRIPTIONS = 1 << 12;
    public static final int CONTENT_SHORTS_CHANNEL = 1 << 13;
    public static final int CONTENT_SHORTS_NEWS = 1 << 14;
    public static final int CONTENT_MUSIC_HOME = 1 << 15;
    public static final int CONTENT_GAMING_HOME = 1 << 16;
    public static final int CONTENT_SPORTS_HOME = 1 << 17;
    public static final int CONTENT_NEWS_HOME = 1 << 18;
    public static final int CONTENT_TECH_HOME = 1 << 19;
    public static final int CONTENT_SHORTS_GAMING = 1 << 20;
    public static final int CONTENT_SHORTS_MUSIC = 1 << 21;
    public static final int CONTENT_SHORTS_SPORTS = 1 << 22;
    public static final int CONTENT_SHORTS_LIVE = 1 << 23;
    public static final int CONTENT_SHORTS_MY_VIDEOS = 1 << 24;
    public static final int CONTENT_NON_GAMING_GAMING = 1 << 25;
    /**
     * The row of Shorts History hidden: History is the grid of its videos (see ContentService.getHistoryVideos) rather than its rows.
     * Read by the app. Off by default, and not part of {@link #CONTENT_SHORTS_ALL}, like History's shorts before it.
     */
    public static final int CONTENT_SHORTS_HISTORY_ROW = 1 << 26;
    /**
     * The stations of every section: the live streams YouTube marks "STATION" (see TileItem.isStation). Off by default.
     */
    public static final int CONTENT_STATIONS = 1 << 27;
    /**
     * The shorts of the Shorts section the app has played, however little (see its VideoStateService): their tiles have no progress
     * (see TileItem.getPercentWatched), and a looped short is left wherever its loop was. Read by the app. Off by default.
     */
    public static final int CONTENT_WATCHED_SHORTS = 1 << 28;
    /**
     * Hide shorts everywhere, before Gaming, Music, Sports, Live and My videos had their own options
     */
    private static final int CONTENT_SHORTS_ALL_OLD = CONTENT_SHORTS_HOME | CONTENT_SHORTS_SEARCH
            | CONTENT_SHORTS_SUBSCRIPTIONS | CONTENT_SHORTS_HISTORY | CONTENT_SHORTS_TRENDING_OLD
            | CONTENT_SHORTS_CHANNEL | CONTENT_SHORTS_NEWS;
    public static final int CONTENT_SHORTS_ALL = (CONTENT_SHORTS_ALL_OLD & ~(CONTENT_SHORTS_TRENDING_OLD | CONTENT_SHORTS_HISTORY)) | CONTENT_SHORTS_GAMING
            | CONTENT_SHORTS_MUSIC | CONTENT_SHORTS_SPORTS | CONTENT_SHORTS_LIVE | CONTENT_SHORTS_MY_VIDEOS;
    /**
     * The watched videos of Home, Subscriptions and the Shorts section, which the watched quick toggle turns off and on
     */
    public static final int CONTENT_WATCHED_ALL = CONTENT_WATCHED_HOME | CONTENT_WATCHED_SUBSCRIPTIONS | CONTENT_WATCHED_SHORTS;
    public static final int CONTENT_HIDDEN_DEFAULT = CONTENT_SHORTS_SUBSCRIPTIONS | CONTENT_SHORTS_HISTORY | CONTENT_SHORTS_NEWS
            | CONTENT_UPCOMING_HOME;
    private static volatile MediaServiceData sInstance;
    private String mScreenId;
    /**
     * Of mScreenId, which the lounge refuses without it (see BindParams#SCREEN_ID_SECRET). Null for an id made before it was required.
     */
    @Nullable
    private String mScreenIdSecret;
    private String mDeviceId;
    private String mOldAppVersion;
    private int mVideoInfoType;
    /**
     * The clients at the attestation wall, asked last till then (see VideoInfoService#onAttestationWall): "WEB:1796264039279,…", the
     * device's clock. Null for none.
     */
    @Nullable
    private String mAttestationWalls;
    private String mVisitorCookie;
    private int mEnabledFormats;
    private int mHiddenContent;
    private Disposable mPersistAction;
    private final Object mPersistLock = new Object();
    private MediaServiceCache mCachedPrefs;
    private GlobalPreferences mGlobalPrefs;
    private PoTokenResponse mPoToken;
    private AppInfoCached mAppInfo;
    private AppInfoCached mFailedAppInfo;
    private PlayerExtractorCache mPlayerExtractorCache;
    private PlayerExtractorCache mTclPlayerExtractorCache;
    private ClientDataCached mClientData;
    private boolean mIsMoreSubtitlesUnlocked;
    private boolean mIsLegacyUIEnabled;
    /**
     * A live stream's formats are asked of the clients for DASH first (see VideoInfoService#isStreamTypeWanted). Off by default.
     */
    private boolean mIsLiveDashPreferred;
    private String mDataApiKey;
    private boolean mIsShortsQuickToggleEnabled;
    private boolean mIsShortsQuickToggleHiding;
    private boolean mIsWatchedQuickToggleEnabled;
    private boolean mIsWatchedQuickToggleHiding;
    private List<String> mClientOrder = new ArrayList<>();
    private String mKeptAuthHeader;
    private String mKeptVrAuthHeader;
    private String mKeptTvPoToken;

    private static class MediaServiceCache extends SharedPreferencesBase {
        private static final String PREF_NAME = MediaServiceCache.class.getSimpleName();
        private static final String MEDIA_SERVICE_CACHE = "media_service_cache";

        public MediaServiceCache(Context context) {
            super(context, PREF_NAME, true);
        }

        public String getMediaServiceCache() {
            return getString(MEDIA_SERVICE_CACHE, null);
        }

        public void setMediaServiceCache(String cache) {
            putString(MEDIA_SERVICE_CACHE, cache);
        }
    }

    private MediaServiceData() {
        if (Helpers.isJUnitTest()) {
            Log.d(TAG, "JUnit test is running. Skipping data restore...");
            mEnabledFormats = FORMATS_ALL; // Debug
            mVideoInfoType = -1; // Required for testing
            return;
        }

        mGlobalPrefs = GlobalPreferences.sInstance;
        mCachedPrefs = new MediaServiceCache(mGlobalPrefs.getContext());

        restoreData();
        restoreCachedData();
    }

    /**
     * Made once: at the app's start the main thread and the sign-in thread (see KeptTokens) both ask first. Each made its own, and what
     * was set on the one replaced by the other was lost (e.g. the Data API key).
     */
    @NonNull
    public static MediaServiceData instance() {
        if (sInstance == null) {
            synchronized (MediaServiceData.class) {
                if (sInstance == null) {
                    if (GlobalPreferences.sInstance == null && !Helpers.isJUnitTest()) {
                        throw new IllegalStateException("Can't init MediaServiceData. GlobalPreferences isn't initialized yet.");
                    }
                    sInstance = new MediaServiceData();
                }
            }
        }

        return sInstance;
    }

    public String getScreenId() {
        return mScreenId;
    }

    public void setScreenId(String screenId) {
        mScreenId = screenId;
        persistData();
    }

    @Nullable
    public String getScreenIdSecret() {
        return mScreenIdSecret;
    }

    public void setScreenIdSecret(@Nullable String screenIdSecret) {
        mScreenIdSecret = screenIdSecret;
        persistData();
    }

    /**
     * Unique per app instance
     */
    public String getDeviceId() {
        if (mDeviceId == null) {
            mDeviceId = UUID.randomUUID().toString();
            persistData();
        }

        return mDeviceId;
    }

    public void setDeviceId(String deviceId) {
        mDeviceId = deviceId;
        persistData();
    }
    
    public int getVideoInfoType() {
        return mVideoInfoType;
    }

    @Nullable
    public String getAttestationWalls() {
        return mAttestationWalls;
    }

    public void setAttestationWalls(@Nullable String attestationWalls) {
        mAttestationWalls = attestationWalls;
        persistData();
    }

    public void setVideoInfoType(int videoInfoType) {
        mVideoInfoType = videoInfoType;
        persistData();
    }

    @Nullable
    public PlayerExtractorCache getPlayerExtractorCache() {
        return mPlayerExtractorCache;
    }

    public void setPlayerExtractorCache(PlayerExtractorCache playerCache) {
        mPlayerExtractorCache = playerCache;
        persistData();
    }

    @Nullable
    public PlayerExtractorCache getTclPlayerExtractorCache() {
        return mTclPlayerExtractorCache;
    }

    public void setTclPlayerExtractorCache(PlayerExtractorCache playerCache) {
        mTclPlayerExtractorCache = playerCache;
        persistData();
    }

    public String getVisitorCookie() {
        return mVisitorCookie;
    }

    public void setVisitorCookie(String visitorCookie) {
        mVisitorCookie = visitorCookie;
        persistData();
    }

    public boolean isFormatEnabled(int formats) {
        if (mEnabledFormats == FORMATS_NONE) {
            setFormatEnabled(FORMATS_ADAPTIVE, true);
        }

        return (mEnabledFormats & formats) == formats;
    }

    public void setFormatEnabled(int formats, boolean enable) {
        if (enable) {
            mEnabledFormats |= formats;
        } else {
            mEnabledFormats &= ~formats;
        }

        persistData();

        FormatInfoWrapper.invalidateCache();
    }

    /**
     * Hidden now. While the Shorts quick toggle is enabled and off, none of the Shorts options apply. The same goes for the
     * watched quick toggle and the watched options.
     */
    public boolean isContentHidden(int content) {
        return (getHiddenContent() & content) == content;
    }

    /**
     * Chosen in the settings, whether the Shorts and watched quick toggles are on or off
     */
    public boolean isContentHiddenInSettings(int content) {
        return (mHiddenContent & content) == content;
    }

    /**
     * All the CONTENT_* chosen in the settings, whether the Shorts and watched quick toggles are on or off
     */
    public int getHiddenContentInSettings() {
        return mHiddenContent;
    }

    public void setHiddenContentInSettings(int content) {
        mHiddenContent = content;

        persistData();
    }

    private int getHiddenContent() {
        return getHiddenContent(mHiddenContent, mIsShortsQuickToggleEnabled && !mIsShortsQuickToggleHiding, isWatchedQuickToggleShowing());
    }

    /**
     * @param isShortsShown the Shorts quick toggle is enabled and off
     * @param isWatchedShown the watched quick toggle is enabled and off
     */
    static int getHiddenContent(int hiddenContent, boolean isShortsShown, boolean isWatchedShown) {
        if (isShortsShown) {
            hiddenContent &= ~CONTENT_SHORTS_ALL;
        }

        if (isWatchedShown) {
            hiddenContent &= ~CONTENT_WATCHED_ALL;
        }

        return hiddenContent;
    }

    /**
     * A button on the main screen turns the Shorts options off and on, as they're set
     */
    public boolean isShortsQuickToggleEnabled() {
        return mIsShortsQuickToggleEnabled;
    }

    public void setShortsQuickToggleEnabled(boolean enable) {
        mIsShortsQuickToggleEnabled = enable;

        persistData();
    }

    /**
     * The quick toggle is on: the Shorts options apply (while it's enabled)
     */
    public boolean isShortsQuickToggleHiding() {
        return mIsShortsQuickToggleHiding;
    }

    public void setShortsQuickToggleHiding(boolean hide) {
        mIsShortsQuickToggleHiding = hide;

        persistData();
    }

    /**
     * A button on the main screen turns the watched options off and on, as they're set. The app's own watched options
     * (e.g. the subscription groups) go by it too (see isWatchedQuickToggleShowing).
     */
    public boolean isWatchedQuickToggleEnabled() {
        return mIsWatchedQuickToggleEnabled;
    }

    public void setWatchedQuickToggleEnabled(boolean enable) {
        mIsWatchedQuickToggleEnabled = enable;

        persistData();
    }

    /**
     * The watched quick toggle is on: the watched options apply (while it's enabled)
     */
    public boolean isWatchedQuickToggleHiding() {
        return mIsWatchedQuickToggleHiding;
    }

    public void setWatchedQuickToggleHiding(boolean hide) {
        mIsWatchedQuickToggleHiding = hide;

        persistData();
    }

    /**
     * The watched quick toggle is enabled and off: none of the watched options apply
     */
    public boolean isWatchedQuickToggleShowing() {
        return mIsWatchedQuickToggleEnabled && !mIsWatchedQuickToggleHiding;
    }

    public void setContentHidden(int content, boolean hide) {
        if (hide) {
            mHiddenContent |= content;
        } else {
            mHiddenContent &= ~content;
        }

        persistData();
    }

    public PoTokenResponse getPoToken() {
        return mPoToken;
    }

    public void setPoToken(PoTokenResponse poToken) {
        mPoToken = poToken;

        persistData();
    }

    public AppInfoCached getAppInfo() {
        return mAppInfo;
    }

    public void setAppInfo(AppInfoCached appInfo) {
        if (Helpers.equals(mAppInfo, appInfo)) {
            return;
        }

        mAppInfo = appInfo;

        persistData();
    }

    public AppInfoCached getFailedAppInfo() {
        return mFailedAppInfo;
    }

    public void setFailedAppInfo(AppInfoCached appInfo) {
        if (Helpers.equals(mFailedAppInfo, appInfo)) {
            return;
        }

        mFailedAppInfo = appInfo;

        persistData();
    }

    public ClientDataCached getClientData() {
        return mClientData;
    }

    public void setClientData(ClientDataCached clientData) {
        mClientData = clientData;

        persistData();
    }

    public boolean isMoreSubtitlesUnlocked() {
        return mIsMoreSubtitlesUnlocked;
    }

    public void setMoreSubtitlesUnlocked(boolean unlock) {
        mIsMoreSubtitlesUnlocked = unlock;
        persistData();

        FormatInfoWrapper.invalidateCache();
    }

    public boolean isPotSupported() {
        return PoTokenGate.isPotSupported();
    }

    /**
     * The device has a WebView: without one no poToken is made on it
     */
    public boolean isWebViewSupported() {
        return PoTokenGate.isWebViewSupported();
    }

    public boolean isLegacyUIEnabled() {
        return mIsLegacyUIEnabled;
    }

    /**
     * "Prefer DASH for live streams": a live stream whose client's answer has no formats with URLs (SABR's only, or an HLS manifest
     * only) is asked of the next clients for ones that have them, and played from the first answer that plays only when none has them
     * (see VideoInfoService#isStreamTypeWanted). Its SABR can't be rewound when its DVR is off (electriceel #244). Off by default: the
     * clients that have them fail more often than TV.
     */
    public boolean isLiveDashPreferred() {
        return mIsLiveDashPreferred;
    }

    public void setLiveDashPreferred(boolean prefer) {
        mIsLiveDashPreferred = prefer;
        // The formats kept (e.g. the next video's, fetched ahead) were asked for the stream type before
        FormatInfoWrapper.invalidateCache();

        persistData();
    }

    public void setLegacyUIEnabled(boolean enable) {
        mIsLegacyUIEnabled = enable;

        persistData();
    }

    /**
     * The user's own YouTube Data API key, null when not set
     */
    public String getDataApiKey() {
        return mDataApiKey;
    }

    public void setDataApiKey(String key) {
        mDataApiKey = key != null && !key.trim().isEmpty() ? key.trim() : null;

        persistData();
    }

    /**
     * The authorization header a run made, for the next one (see KeptTokens)
     */
    public String getKeptAuthHeader() {
        return mKeptAuthHeader;
    }

    public void setKeptAuthHeader(String keptAuthHeader) {
        mKeptAuthHeader = keptAuthHeader;

        persistData();
    }

    /**
     * The VR clients' authorization header a run made, for the next one (see KeptTokens)
     */
    public String getKeptVrAuthHeader() {
        return mKeptVrAuthHeader;
    }

    public void setKeptVrAuthHeader(String keptVrAuthHeader) {
        mKeptVrAuthHeader = keptVrAuthHeader;

        persistData();
    }

    /**
     * The TV client's poToken a run made, for the next one (see KeptTokens)
     */
    public String getKeptTvPoToken() {
        return mKeptTvPoToken;
    }

    public void setKeptTvPoToken(String keptTvPoToken) {
        mKeptTvPoToken = keptTvPoToken;

        persistData();
    }

    /**
     * The names of the clients in the order they're tried to get the formats of a video: the order chosen in the settings, then the
     * ones not in it (e.g. new ones), in their default order
     */
    public List<String> getClientOrder() {
        // Without the VR app's sign-in, not the VR clients (see VideoInfoService#withoutVrClients)
        return VideoInfoService.withoutVrClients(getChosenClientOrder());
    }

    /**
     * The order chosen in the settings, the VR clients where they were put (see getClientOrder): the one the settings show and change,
     * so that a change without the VR sign-in doesn't leave them out after it
     */
    public List<String> getChosenClientOrder() {
        return orderClients(mClientOrder, VideoInfoService.getDefaultClientOrder());
    }

    /**
     * The client's requests go with the account: a TV client's with the TV sign-in's (see AppClient#isAuthSupported), a VR client's with
     * its own when it has one (see VideoInfoService#isVrSignedIn). False for a name of no client.
     */
    public boolean isSignedInClient(@Nullable String client) {
        if (client == null) {
            return false;
        }

        try {
            AppClient appClient = AppClient.valueOf(client);

            return appClient.isAuthSupported() || (appClient.isVrClient() && VideoInfoService.isVrSignedIn());
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Not kept when it's the default order: a change of the default one applies then. The first one is tried next.
     */
    public void setClientOrder(List<String> clients) {
        List<String> defaultOrder = VideoInfoService.getDefaultClientOrder();
        List<String> order = orderClients(clients, defaultOrder);

        mClientOrder = order.equals(defaultOrder) ? new ArrayList<>() : order;

        persistData();

        VideoInfoService.instance().resetClient();
        FormatInfoWrapper.invalidateCache();
    }

    /**
     * The ordered ones that are clients, once, a renamed one by its new name (see currentClientName), then the other clients in their
     * default order
     */
    static List<String> orderClients(List<String> ordered, List<String> defaultOrder) {
        List<String> result = new ArrayList<>();

        if (ordered != null) {
            for (String orderedClient : ordered) {
                String client = currentClientName(orderedClient);

                if (defaultOrder.contains(client) && !result.contains(client)) {
                    result.add(client);
                }
            }
        }

        for (String client : defaultOrder) {
            if (!result.contains(client)) {
                result.add(client);
            }
        }

        return result;
    }

    /**
     * The name the client has now, of a name an order saved before it was renamed: ANDROID_VR_PICO is ANDROID_XR, the VR app asked as
     * on a Galaxy XR, which gets its formats and AV1. Unrenamed, a saved order would lose it, and ANDROID_XR would go after the others.
     */
    private static String currentClientName(String client) {
        return "ANDROID_VR_PICO".equals(client) ? AppClient.ANDROID_XR.name() : client;
    }

    private void restoreData() {
        String data = mGlobalPrefs.getMediaServiceData();

        String[] split = Helpers.splitData(data);

        String appVersion = AppInfoHelpers.getAppVersionName(mGlobalPrefs.getContext());

        // null for ScreenItem
        mScreenId = Helpers.parseStr(split, 1);
        mDeviceId = Helpers.parseStr(split, 2);
        //String lastPlayerUrl = AppConstants.playerUrls.get(0); // fallback url for nfunc extractor
        mOldAppVersion = Helpers.parseStr(split, 3);
        mVideoInfoType = Helpers.parseInt(split, 4, -1);
        //mSkipAuth = Helpers.parseBoolean(split, 5);
        // entries here moved to the cache
        mEnabledFormats = Helpers.parseInt(split, 11, FORMATS_ADAPTIVE);
        // null
        mPoToken = Helpers.parseItem(split, 14, PoTokenResponse::fromString);
        mAppInfo = Helpers.parseItem(split, 15, AppInfoCached::fromString);
        //mPlayerData = Helpers.parseItem(split, 16, PlayerDataCached::fromString);
        mClientData = Helpers.parseItem(split, 17, ClientDataCached::fromString);
        mHiddenContent = Helpers.parseInt(split, 18, CONTENT_HIDDEN_DEFAULT);
        mIsMoreSubtitlesUnlocked = Helpers.parseBoolean(split, 19);
        //mIsPremiumFixEnabled = Helpers.parseBoolean(split, 20);
        mVisitorCookie = Helpers.parseStr(split, 21);
        //mIsLegacyUIEnabled = Helpers.parseBoolean(split, 23);
        mFailedAppInfo = Helpers.parseItem(split, 24, AppInfoCached::fromString);
        mIsLegacyUIEnabled = Helpers.parseBoolean(split, 25);
        // SmartTube's fields from 26 on aren't these (see isSmartTubeData): they're left out
        boolean isSmartTube = isSmartTubeData(split);
        mDataApiKey = isSmartTube ? null : Helpers.parseStr(split, 26);
        mIsShortsQuickToggleEnabled = !isSmartTube && Helpers.parseBoolean(split, 27);
        mIsShortsQuickToggleHiding = !isSmartTube && Helpers.parseBoolean(split, 28);
        boolean isShortsSectionsMigrated = Helpers.parseBoolean(split, 29);
        mClientOrder = Helpers.parseStrList(split, 30);
        mKeptAuthHeader = Helpers.parseStr(split, 31);
        mKeptTvPoToken = Helpers.parseStr(split, 32);
        mIsWatchedQuickToggleEnabled = Helpers.parseBoolean(split, 33);
        mIsWatchedQuickToggleHiding = Helpers.parseBoolean(split, 34);
        mAttestationWalls = Helpers.parseStr(split, 35);
        mScreenIdSecret = Helpers.parseStr(split, 36);
        mKeptVrAuthHeader = Helpers.parseStr(split, 37);
        mIsLiveDashPreferred = Helpers.parseBoolean(split, 38);

        if (!isShortsSectionsMigrated) {
            mHiddenContent = migrateShortsSections(mHiddenContent);
        }

        boolean isAppUpdated = mOldAppVersion != null && !Helpers.equals(mOldAppVersion, appVersion);

        if (isAppUpdated) {
            resetSensitiveData();
        }

        mOldAppVersion = appVersion;
    }

    /**
     * The data SmartTube wrote, from a backup of it restored here (its media_service_data is copied as it is): its fields from 26 on are
     * its own, 26 its live SABR switch ("true" or "false"), 27 and 28 the tokens it keeps. Read as this app's, the switch was a Data
     * API key that seemed set, which the Data API refused on every request, and the tokens were the Shorts quick toggle's. A key is
     * never a boolean.
     */
    static boolean isSmartTubeData(String[] split) {
        String field = Helpers.parseStr(split, 26);

        return "true".equals(field) || "false".equals(field);
    }

    /**
     * Shorts hidden everywhere stay hidden everywhere, in the sections that got their own option too
     */
    static int migrateShortsSections(int hiddenContent) {
        return (hiddenContent & CONTENT_SHORTS_ALL_OLD) == CONTENT_SHORTS_ALL_OLD ? hiddenContent | CONTENT_SHORTS_ALL : hiddenContent;
    }

    private void restoreCachedData() {
        String cache = mCachedPrefs.getMediaServiceCache();

        String[] split = Helpers.splitData(cache);
        
        mPlayerExtractorCache = Helpers.parseItem(split, 11, PlayerExtractorCache::fromString);
        mTclPlayerExtractorCache = Helpers.parseItem(split, 12, PlayerExtractorCache::fromString);
    }

    private void persistDataInt() {
        if (mGlobalPrefs == null) {
            return;
        }

        mGlobalPrefs.setMediaServiceData(
                Helpers.mergeData(null, mScreenId, mDeviceId, mOldAppVersion,
                        mVideoInfoType, null, null, null, null, null,
                        null, mEnabledFormats, null, null, mPoToken, mAppInfo,
                        null, mClientData, mHiddenContent, mIsMoreSubtitlesUnlocked,
                        null, mVisitorCookie, null, null, mFailedAppInfo, mIsLegacyUIEnabled, mDataApiKey,
                        mIsShortsQuickToggleEnabled, mIsShortsQuickToggleHiding, true,
                        mClientOrder.isEmpty() ? null : mClientOrder, mKeptAuthHeader, mKeptTvPoToken,
                        mIsWatchedQuickToggleEnabled, mIsWatchedQuickToggleHiding, mAttestationWalls, mScreenIdSecret,
                        mKeptVrAuthHeader, mIsLiveDashPreferred));
    }

    private void persistCachedDataInt() {
        if (mCachedPrefs == null) {
            return;
        }

        mCachedPrefs.setMediaServiceCache(
                Helpers.mergeData(null, null, null, null, null, null,
                        null, null, null, null, null, mPlayerExtractorCache, mTclPlayerExtractorCache));
    }

    public void persistNow() {
        persistData();
    }

    /**
     * The data is on the disk after this: before the app exits, which ends a write of it going on (see persistData)
     */
    public void awaitWrites() {
        persistAllInt();
    }

    private void persistData() {
        RxHelper.disposeActions(mPersistAction);

        mPersistAction = RxHelper.runAsync(this::persistAllInt);
    }

    /**
     * One write at a time, each taking the data as it is when it starts: the one that runs last writes the newest
     */
    private void persistAllInt() {
        synchronized (mPersistLock) {
            persistDataInt();
            persistCachedDataInt();
        }
    }

    private void resetSensitiveData() {
        mVideoInfoType = -1;
        mFailedAppInfo = null;
    }
}
