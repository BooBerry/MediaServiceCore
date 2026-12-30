package com.liskovsoft.youtubeapi.service;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.ChannelGroupService;
import com.liskovsoft.mediaserviceinterfaces.CommentsService;
import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.LiveChatService;
import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.NotificationsService;
import com.liskovsoft.mediaserviceinterfaces.RemoteControlService;
import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.mediaserviceinterfaces.SignInService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.app.PoTokenGate;
import com.liskovsoft.youtubeapi.app.ReloadPlaybackGate;
import com.liskovsoft.youtubeapi.channelgroups.ChannelGroupServiceImpl;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.googlecommon.common.locale.LocaleManager;
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;

import io.reactivex.disposables.Disposable;

public class YouTubeServiceManager implements ServiceManager {
    private static final String TAG = YouTubeServiceManager.class.getSimpleName();
    private static YouTubeServiceManager sInstance;
    private Disposable mRefreshCoreDataAction;
    private Disposable mWarmUpPlaybackAction;

    private YouTubeServiceManager() {
        Log.d(TAG, "Starting...");
    }

    public static ServiceManager instance() {
        if (sInstance == null) {
            sInstance = new YouTubeServiceManager();
        }

        return sInstance;
    }

    /**
     * The YouTube client the formats are fetched with, e.g. TV or INNERTUBE (see FormatInfoWrapper#getClientName)
     */
    public static String getCurrentClientName() {
        return FormatInfoWrapper.getClientName();
    }

    @Override
    public SignInService getSignInService() {
        return getYouTubeSignInService();
    }

    @Override
    public RemoteControlService getRemoteControlService() {
        return getYouTubeRemoteControlService();
    }

    @Override
    public LiveChatService getLiveChatService() {
        return getYouTubeLiveChatService();
    }

    @Override
    public CommentsService getCommentsService() {
        return getYouTubeCommentsService();
    }

    @Override
    public ContentService getContentService() {
        return getYouTubeContentService();
    }

    @Override
    public MediaItemService getMediaItemService() {
        return getYouTubeMediaItemService();
    }

    @Override
    public NotificationsService getNotificationsService() {
        return getYouTubeNotificationsService();
    }

    @Override
    public ChannelGroupService getChannelGroupService() {
        return getChannelGroupServiceImpl();
    }

    @Override
    public void invalidateCache() {
        LocaleManager.unhold();
        getYouTubeSignInService().invalidateCache(); // sections infinite loading fix (request timed out fix)
        getAppService().invalidateCache();
        //AppService.instance().invalidateVisitorData();
        FormatInfoWrapper.invalidateCache();
        FormatInfoWrapper.resetFormat();
    }

    @Override
    public void invalidateFormatCache() {
        FormatInfoWrapper.invalidateCache();
    }

    /**
     * Why the next fetch of the video's formats is made (e.g. "load", "streams refresh"): told by that fetch to another that waits for
     * its lock (see FormatInfoWrapper#setFetchTrigger)
     */
    @Override
    public void setFormatFetchTrigger(String videoId, String trigger) {
        FormatInfoWrapper.setFetchTrigger(videoId, trigger);
    }

    @Override
    public void refreshCacheIfNeeded() {
        refreshCacheIfNeededInt();
    }

    @Override
    public void warmUpPlayback(@Nullable String videoId) {
        if (RxHelper.isAnyActionRunning(mWarmUpPlaybackAction)) {
            // E.g. the one started with no video when the first section began to load: it runs again after it, the video's languages
            // are checked now
            RxHelper.runAsync(() -> FormatInfoWrapper.warmUpAgain(videoId));
            return;
        }

        // On an io thread, not one of the bounded pool: it waits for requests and the poToken. Called on the main thread (the first
        // section's load), it ran there while that pool was full, and froze the app (an ANR).
        mWarmUpPlaybackAction = RxHelper.runAsync(() -> FormatInfoWrapper.warmUp(videoId));
    }

    @Override
    public boolean isPoTokenToMake() {
        return FormatInfoWrapper.isPoTokenToMake();
    }

    @Override
    public boolean isPoTokenReady() {
        return FormatInfoWrapper.isPoTokenReady();
    }

    @Override
    public boolean isPoTokenRefusedInBackground() {
        return FormatInfoWrapper.isPoTokenRefusedInBackground();
    }

    @Override
    public boolean isPoTokenMakeUnreachable() {
        return PoTokenGate.isTvMakeUnreachable();
    }

    @Override
    public long getPoTokenAgeMs(String poToken) {
        return PoTokenGate.getPoTokenAgeMs(poToken);
    }

    @Override
    public void refreshPoTokenIfDue() {
        FormatInfoWrapper.refreshPoTokenIfDue();
    }

    @Nullable
    @Override
    public String takePoTokenNetworkFailure() {
        return PoTokenGate.takeNetworkFailure();
    }

    @Override
    public boolean isPlayerDataToRefresh() {
        return AppService.instance().isPlayerDataToRefresh();
    }

    @Override
    public void setStartWithoutPoToken(@Nullable String videoId) {
        PoTokenGate.setStartWithoutPoToken(videoId);
    }

    /**
     * See FormatInfoWrapper#setStartInProgress
     */
    @Override
    public void setStartInProgress(boolean inProgress) {
        FormatInfoWrapper.setStartInProgress(inProgress);
    }

    @Override
    public void switchNextClient() {
        switchNextClientOrPoToken();
    }

    /**
     * As #switchNextClient, telling what it did: the client's poToken may be made again instead, the client staying (see
     * FormatInfoWrapper#switchNextFormat)
     *
     * @return the client tried next when that's another one, e.g. WEB; null when it stays the one before, its poToken reset
     */
    @Nullable
    @Override
    public String switchNextClientOrPoToken() {
        FormatInfoWrapper.invalidateCache();
        String next = FormatInfoWrapper.switchNextFormat(false);

        if (next != null) {
            onRunClientChanged(next, "switch_next_client");
        }

        return next;
    }

    @Override
    public void switchNextClientNow() {
        FormatInfoWrapper.invalidateCache();
        onRunClientChanged(FormatInfoWrapper.switchNextFormat(true), "switch_next_client_now");
    }

    /**
     * Told when the run's client changes (see #setRunClientListener)
     */
    public interface RunClientListener {
        /**
         * @param client the one the run's videos are fetched with now, e.g. VISIONOS, INNERTUBE; null when not known
         * @param how what changed it: switch_next_client, switch_next_client_now or reset_client
         */
        void onRunClientChanged(@Nullable String client, String how);
    }

    @Nullable
    private static volatile RunClientListener sRunClientListener;

    /**
     * The diagnostics' (see the app's RunClient): a start fetched with the run's client says since when and how it is that one.
     * 5YFMM1P1: two starts on VISIONOS as "the run's client", the settings saying TV, and nothing told what had switched it.
     */
    public static void setRunClientListener(@Nullable RunClientListener listener) {
        sRunClientListener = listener;
    }

    private static void onRunClientChanged(@Nullable String client, String how) {
        RunClientListener listener = sRunClientListener;

        if (listener != null) {
            listener.onRunClientChanged(client, how);
        }
    }

    @Override
    public void onAttestationWall(String clientName) {
        if (clientName == null) {
            return;
        }

        for (AppClient client : AppClient.values()) {
            if (client.name().equals(clientName)) {
                VideoInfoService.instance().onAttestationWall(client);
                return;
            }
        }
    }

    @Override
    public void onMediaRefused(String videoId, String clientName, boolean isPlainFile) {
        if (videoId == null || clientName == null) {
            return;
        }

        FormatInfoWrapper.onMediaRefused(videoId, clientName, isPlainFile);
    }

    @Override
    public void setPlainFilePlayed(boolean isPlayed) {
        VideoInfoService.instance().setPlainFilePlayed(isPlayed);
    }

    @Override
    @Nullable
    public MediaItemFormatInfo getPrefetchedFormatInfo(String videoId) {
        return FormatInfoWrapper.peekPrefetched(videoId);
    }

    @Override
    public void setLiveVideo(@Nullable String videoId) {
        VideoInfoService.instance().setLiveVideo(videoId);
    }

    @Override
    public void dropOldFormats(String clientName) {
        FormatInfoWrapper.dropOldFormats(clientName);
    }

    @Override
    public String describeClientsAtBotCheck() {
        return VideoInfoService.instance().describeBotChecks();
    }

    @Override
    public boolean isClientAtBotCheck(String clientName) {
        if (clientName == null) {
            return false;
        }

        for (AppClient client : AppClient.values()) {
            if (client.name().equals(clientName)) {
                return VideoInfoService.instance().isAtBotCheck(client);
            }
        }

        return false;
    }

    /**
     * The first client of the order is tried next, undoing a switch (see #switchNextClientNow)
     */
    @Override
    public void resetClient() {
        FormatInfoWrapper.resetClient();
        onRunClientChanged(FormatInfoWrapper.getClientName(), "reset_client");
    }

    @Override
    public void pickClient(String videoId, String clientName) {
        if (videoId == null || clientName == null) {
            return;
        }

        FormatInfoWrapper.pickClient(videoId, clientName);
    }

    @Override
    public void refreshWithClient(String videoId, String clientName) {
        if (videoId == null || clientName == null) {
            return;
        }

        FormatInfoWrapper.refreshWithClient(videoId, clientName);
    }

    @Override
    public void clearPickedClient() {
        FormatInfoWrapper.clearPickedClient();
    }

    @Override
    public void pickStreamType(String videoId, int streamType) {
        if (videoId == null) {
            return;
        }

        FormatInfoWrapper.pickStreamType(videoId, streamType);
    }

    @Override
    public void clearPickedStreamType() {
        FormatInfoWrapper.clearPickedStreamType();
    }

    @Override
    public void switchNextSubsFormat() {
        FormatInfoWrapper.invalidateCache();
        getVideoInfoService().switchNextSubtitle();
    }

    /**
     * SABR server sent ReloadPlayerResponse and won't send any media until the player response is re-fetched.<br/>
     * The next player request for this video will include the token (reloadPlaybackContext).
     */
    @Override
    public void reloadPlayerResponse(String videoId, String reloadPlaybackToken) {
        FormatInfoWrapper.invalidateCache();
        ReloadPlaybackGate.setToken(videoId, reloadPlaybackToken);
    }

    @Override
    public void allowRestrictedVideos(boolean allow) {
        FormatInfoWrapper.allowRestrictedVideos(allow);
    }

    @Override
    public boolean rejectPoToken(String clientName) {
        AppClient client = null;

        try {
            client = clientName != null ? AppClient.valueOf(clientName) : null;
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "Unknown client: %s", clientName);
        }

        FormatInfoWrapper.invalidateCache();

        return client != null && PoTokenGate.rejectPoToken(client);
    }

    private void refreshCacheIfNeededInt() {
        if (RxHelper.isAnyActionRunning(mRefreshCoreDataAction)) {
            return;
        }

        mRefreshCoreDataAction = RxHelper.execute(RxHelper.fromRunnable(getAppService()::refreshCacheIfNeeded));
    }

    @NonNull
    private static YouTubeSignInService getYouTubeSignInService() {
        return YouTubeSignInService.instance();
    }

    @NonNull
    private static YouTubeRemoteControlService getYouTubeRemoteControlService() {
        return YouTubeRemoteControlService.instance();
    }

    @NonNull
    private static ContentService getYouTubeContentService() {
        return YouTubeContentService.instance();
    }

    @NonNull
    private static YouTubeMediaItemService getYouTubeMediaItemService() {
        return YouTubeMediaItemService.instance();
    }

    @NonNull
    private static YouTubeLiveChatService getYouTubeLiveChatService() {
        return YouTubeLiveChatService.instance();
    }

    @NonNull
    private static CommentsService getYouTubeCommentsService() {
        return YouTubeCommentsService.INSTANCE;
    }

    @NonNull
    private static VideoInfoService getVideoInfoService() {
        return VideoInfoService.instance();
    }

    @NonNull
    private static AppService getAppService() {
        return AppService.instance();
    }

    @NonNull
    private static NotificationsService getYouTubeNotificationsService() {
        return YouTubeNotificationsService.INSTANCE;
    }

    @NonNull
    private static ChannelGroupService getChannelGroupServiceImpl() {
        return ChannelGroupServiceImpl.INSTANCE;
    }

    @Nullable
    private static MediaServiceData getMediaServiceData() {
        return MediaServiceData.instance();
    }
}
