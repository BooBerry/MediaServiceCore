package com.liskovsoft.youtubeapi.service;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.liskovsoft.mediaserviceinterfaces.MediaItemService;
import com.liskovsoft.mediaserviceinterfaces.data.AiSListData;
import com.liskovsoft.mediaserviceinterfaces.data.AiSListReport;
import com.liskovsoft.mediaserviceinterfaces.data.DeArrowData;
import com.liskovsoft.mediaserviceinterfaces.data.DislikeData;
import com.liskovsoft.mediaserviceinterfaces.data.EndScreenItem;
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackEndpoint;
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackReasons;
import com.liskovsoft.mediaserviceinterfaces.data.InfoCardItem;
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment;
import com.liskovsoft.mediaserviceinterfaces.data.VideoCategory;
import com.liskovsoft.mediaserviceinterfaces.data.VideoChannel;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.googlecommon.common.helpers.NoAnswerException;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.youtubeapi.actions.ActionsService;
import com.liskovsoft.youtubeapi.actions.ActionsServiceWrapper;
import com.liskovsoft.youtubeapi.block.SponsorBlockService;
import com.liskovsoft.youtubeapi.block.data.SegmentList;
import com.liskovsoft.youtubeapi.browse.v2.BrowseApiHelper;
import com.liskovsoft.youtubeapi.browse.v2.HistoryShortsCache;
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.BaseMediaItem;
import com.liskovsoft.youtubeapi.ailabel.AiLabelService;
import com.liskovsoft.youtubeapi.aislist.AiSListService;
import com.liskovsoft.youtubeapi.formatbuilders.storyboard.YouTubeStoryParser;
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryService;
import com.liskovsoft.youtubeapi.dearrow.DeArrowService;
import com.liskovsoft.youtubeapi.feedback.FeedbackService;
import com.liskovsoft.youtubeapi.next.infocards.InfoCardsService;
import com.liskovsoft.youtubeapi.next.v2.WatchNextService;
import com.liskovsoft.youtubeapi.next.v2.WatchNextServiceWrapper;
import com.liskovsoft.youtubeapi.panel.PanelService;
import com.liskovsoft.youtubeapi.playlist.PlaylistMergeResult;
import com.liskovsoft.youtubeapi.playlist.PlaylistService;
import com.liskovsoft.youtubeapi.playlist.PlaylistServiceWrapper;
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistFile;
import com.liskovsoft.youtubeapi.playlistgroups.PlaylistGroupServiceImpl;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItemFormatInfo;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItemStoryboard;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaSubtitle;
import com.liskovsoft.youtubeapi.service.data.YouTubeSponsorSegment;
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper;
import com.liskovsoft.youtubeapi.track.TrackingService;
import com.liskovsoft.youtubeapi.utils.UtilsService;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;
import com.liskovsoft.youtubeapi.videoinfo.models.CaptionTrack;

import io.reactivex.Observable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class YouTubeMediaItemService implements MediaItemService {
    private static final String TAG = YouTubeMediaItemService.class.getSimpleName();
    private static YouTubeMediaItemService sInstance;

    private YouTubeMediaItemService() {
    }

    public static YouTubeMediaItemService instance() {
        if (sInstance == null) {
            sInstance = new YouTubeMediaItemService();
        }

        return sInstance;
    }

    /**
     * Format info is cached because it's supposed to run in multiple methods
     */
    @Override
    public MediaItemFormatInfo getFormatInfo(MediaItem item) {
        return getFormatInfo(item.getVideoId(), item.getClickTrackingParams());
    }

    @Override
    public MediaItemFormatInfo getFormatInfo(String videoId) {
        return getFormatInfo(videoId, null);
    }

    @Override
    public MediaItemFormatInfo getFormatInfo(String videoId, String clickTrackingParams) {
        return FormatInfoWrapper.getFormatInfo(videoId, clickTrackingParams);
    }

    @Override
    public MediaItemFormatInfo peekFormatInfo(String videoId) {
        return FormatInfoWrapper.peekFormatInfo(videoId);
    }

    @Override
    public Observable<MediaItemFormatInfo> getFormatInfoObserve(MediaItem item) {
        return RxHelper.fromCallable(() -> getFormatInfo(item));
    }

    @Override
    public Observable<MediaItemFormatInfo> getFormatInfoObserve(String videoId) {
        return RxHelper.fromCallable(() -> getFormatInfo(videoId));
    }

    @Override
    public Observable<MediaItemFormatInfo> getFormatInfoObserve(String videoId, String clickTrackingParams) {
        return RxHelper.fromCallable(() -> getFormatInfo(videoId, clickTrackingParams));
    }

    @Override
    public Observable<Void> prefetchFormatInfoObserve(String videoId) {
        return prefetchFormatInfoObserve(videoId, false);
    }

    @Override
    public Observable<Void> prefetchFocusedFormatInfoObserve(String videoId) {
        return prefetchFormatInfoObserve(videoId, true);
    }

    private Observable<Void> prefetchFormatInfoObserve(String videoId, boolean isFocused) {
        return RxHelper.fromRunnable(() -> {
            FormatInfoWrapper.prefetchFormatInfo(videoId, isFocused);
            // Out of the fetches' lock: the next video's start finds its server's name looked up
            FormatInfoWrapper.resolvePrefetchedHost(videoId);
        });
    }

    @Override
    public MediaItemStoryboard getStoryboard(MediaItem item) {
        return getStoryboard(item.getVideoId());
    }

    @Override
    public MediaItemStoryboard getStoryboard(String videoId) {
        // The video playing has them cached. Taken by a fetch, they had the next video's prefetch cancelled (see
        // FormatInfoWrapper#yieldLock): the metadata of a video opened less than 20 s before its end came just after that prefetch began.
        MediaItemFormatInfo cached = FormatInfoWrapper.getCachedFormatInfo(videoId);
        MediaItemFormatInfo format = cached != null ? cached : getFormatInfo(videoId);
        return format != null ? format.createStoryboard() : null;
    }

    @Override
    public Observable<MediaItemStoryboard> getStoryboardObserve(MediaItem item) {
        return RxHelper.fromCallable(() -> getStoryboard(item));
    }

    @Override
    public Observable<MediaItemStoryboard> getStoryboardObserve(String videoId) {
        return RxHelper.fromCallable(() -> getStoryboard(videoId));
    }

    @Override
    public Observable<MediaItemStoryboard> getLargeStoryboardObserve(String videoId) {
        return RxHelper.fromCallable(() -> {
            String spec = getVideoInfoService().getWebStoryboardSpec(videoId);

            return spec != null ? YouTubeMediaItemStoryboard.from(YouTubeStoryParser.from(spec).extractStory()) : null;
        });
    }

    @Override
    public MediaItemMetadata getMetadata(MediaItem item) {
        return getMetadata(item.getVideoId(), item.getPlaylistId(), item.getPlaylistIndex(), item.getParams());
    }

    @Override
    public MediaItemMetadata getMetadata(String videoId, String playlistId, int playlistIndex, String playlistParams) {
        return getMetadata(videoId, playlistId, playlistIndex, playlistParams, null);
    }

    private MediaItemMetadata getMetadata(String videoId, String playlistId, int playlistIndex, String playlistParams,
                                          String clickTrackingParams) {
        return getWatchNextService().getMetadata(videoId, playlistId, playlistIndex, playlistParams, clickTrackingParams);
    }

    @Override
    public MediaItemMetadata getMetadata(String videoId) {
        return getWatchNextService().getMetadata(videoId);
    }

    @Override
    public Observable<MediaItemMetadata> getMetadataObserve(MediaItem item) {
        return RxHelper.create(emitter -> {
            MediaItemMetadata metadata = getMetadata(item);

            if (metadata != null) {
                syncItem(item, metadata);
                readCards(metadata);
                emitter.onNext(metadata);
                emitter.onComplete();
            } else {
                RxHelper.onError(emitter, "getMetadataObserve result is null");
            }
        });
    }

    @Override
    public Observable<MediaItemMetadata> getMetadataObserve(String videoId) {
        return RxHelper.fromCallable(() -> getMetadata(videoId));
    }

    /**
     * Fails with why there's none and from where (a NoAnswerException, see RetrofitHelper#takeNoAnswerReason), e.g. "HTTP 429
     * (www.youtube.com)": a proxy refusing YouTube's /next read as "fromNullable result is null", which the player's suggestions kept
     * quiet, and the end of the video waited for it for good (electriceel#157)
     */
    @Override
    public Observable<MediaItemMetadata> getMetadataObserve(String videoId, String playlistId, int playlistIndex, String playlistParams) {
        return getMetadataObserve(videoId, playlistId, playlistIndex, playlistParams, null);
    }

    @Override
    public Observable<MediaItemMetadata> getMetadataObserve(String videoId, String playlistId, int playlistIndex, String playlistParams,
                                                            String clickTrackingParams) {
        return RxHelper.create(emitter -> {
            // Of a request before on this thread
            RetrofitHelper.takeNoAnswerReason();
            MediaItemMetadata metadata = getMetadata(videoId, playlistId, playlistIndex, playlistParams, clickTrackingParams);

            if (metadata != null) {
                readCards(metadata);
                emitter.onNext(metadata);
                emitter.onComplete();
            } else {
                emitter.tryOnError(new NoAnswerException(RetrofitHelper.takeNoAnswerReason()));
            }
        });
    }

    /**
     * FIX: reads what the suggestions' cards show, on this thread: each of an item's fields is looked for in YouTube's answer the first
     * time it's asked for (see WrapperMediaItem), and kept. The cards of every row did on the main thread as the video began to play:
     * 467 to 1,515 ms at once on five devices, frames dropped with it (MKZ1Q409 #1, NP6NAV29 #2, FBX0CWS2 #1, E5BWXG4H #1).
     */
    private static void readCards(MediaItemMetadata metadata) {
        List<MediaGroup> groups = metadata.getSuggestions();

        if (groups == null) {
            return;
        }

        try {
            for (MediaGroup group : groups) {
                List<MediaItem> items = group != null ? group.getMediaItems() : null;

                if (items == null) {
                    continue;
                }

                for (MediaItem item : items) {
                    if (item != null) {
                        readCard(item);
                    }
                }
            }
        } catch (RuntimeException e) {
            // Read as the cards are made, as before
            Log.e(TAG, "Can't read the suggestions: %s", e.getMessage());
        }
    }

    /**
     * The fields a card is made of
     */
    private static void readCard(MediaItem item) {
        item.getType();
        item.getContentType();
        item.getTitle();
        item.getSecondTitle();
        item.getAuthor();
        item.getVideoId();
        item.getChannelId();
        item.getChannelHandle();
        item.getPlaylistId();
        item.getPlaylistIndex();
        item.getParams();
        item.getReloadPageKey();
        item.getCardImageUrl();
        item.getBackgroundImageUrl();
        item.getVideoPreviewUrl();
        item.getBadgeText();
        item.getDurationMs();
        item.getPercentWatched();
        item.getStartTimeSeconds();
        item.getMembersLabel();
        item.getChannelTab();
        item.getSearchQuery();
        item.hasNewContent();
        item.isLive();
        item.isUpcoming();
        item.isMovie();
        item.isShow();
        YouTubeHelper.isShort(item, false);
    }

    @Override
    public void updateHistoryPosition(MediaItem item, float positionSec) {
        checkSigned();

        updateHistoryPosition(item.getVideoId(), positionSec);
    }

    @Override
    public void updateHistoryPosition(String videoId, float positionSec) {
        checkSigned();

        // Not the player's fetch: no start waits for it (see FormatInfoWrapper#getHistoryFormat)
        FormatInfoWrapper.HistoryFormat history = FormatInfoWrapper.getHistoryFormat(videoId);

        if (history == null) {
            Log.e(TAG, "Can't update history for video id %s. formatInfo == null", videoId);
            return;
        }

        MediaItemFormatInfo formatInfo = history.getFormatInfo();

        // Improve the performance by fetching the history data on the second run
        FormatInfoWrapper.syncWithAuthInfoIfNeeded(formatInfo);

        getTrackingService().updateWatchTime(
                formatInfo.getVideoId(), positionSec, Helpers.parseFloat(formatInfo.getLengthSeconds()), formatInfo.getEventId(),
                formatInfo.getVisitorMonitoringData(), formatInfo.getOfParam(), history.getNonce());
    }

    @Override
    public Observable<Void> updateHistoryPositionObserve(MediaItem item, float positionSec) {
        return RxHelper.fromRunnable(() -> updateHistoryPosition(item, positionSec));
    }

    @Override
    public Observable<Void> updateHistoryPositionObserve(String videoId, float positionSec) {
        return RxHelper.fromRunnable(() -> updateHistoryPosition(videoId, positionSec));
    }

    @Override
    public Observable<Void> subscribeObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> subscribe(item));
    }

    @Override
    public Observable<Void> subscribeObserve(String channelId) {
        return RxHelper.fromRunnable(() -> subscribe(channelId));
    }

    @Override
    public Observable<Void> unsubscribeObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> unsubscribe(item));
    }

    @Override
    public Observable<Void> unsubscribeObserve(String channelId) {
        return RxHelper.fromRunnable(() -> unsubscribe(channelId));
    }

    @Override
    public Observable<Void> setLikeObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> setLike(item));
    }

    @Override
    public Observable<Void> removeLikeObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> removeLike(item));
    }

    @Override
    public Observable<Void> setDislikeObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> setDislike(item));
    }

    @Override
    public Observable<Void> removeDislikeObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> removeDislike(item));
    }

    @Override
    public void setLike(MediaItem item) {
        checkSigned();

        getActionsService().setLike(item.getVideoId());
    }

    @Override
    public void removeLike(MediaItem item) {
        checkSigned();

        getActionsService().removeLike(item.getVideoId());
    }

    @Override
    public void setDislike(MediaItem item) {
        checkSigned();

        getActionsService().setDislike(item.getVideoId());
    }

    @Override
    public void removeDislike(MediaItem item) {
        checkSigned();

        getActionsService().removeDislike(item.getVideoId());
    }

    @Override
    public void subscribe(MediaItem item) {
        subscribe(item.getChannelId(), item.getParams());
    }

    @Override
    public void subscribe(String channelId) {
        subscribe(channelId, null);
    }

    private void subscribe(String channelId, String params) {
        checkSigned();

        getActionsService().subscribe(canonicalChannelId(channelId), params);
    }

    @Override
    public void unsubscribe(MediaItem item) {
        unsubscribe(item.getChannelId());
    }

    @Override
    public void unsubscribe(String channelId) {
        checkSigned();

        getActionsService().unsubscribe(canonicalChannelId(channelId));
    }

    /**
     * The id of a channel known by its handle (e.g. a channel page opened from a link): YouTube and the channels kept on the device
     * take the id
     */
    private static String canonicalChannelId(String channelId) {
        return Helpers.firstNonNull(UtilsService.canonicalChannelId(channelId), channelId);
    }

    @Override
    public void markAsNotInterested(String feedbackToken) {
        checkSigned();

        getFeedbackService().markAsNotInterested(feedbackToken);
    }

    @Override
    public Observable<Void> markAsNotInterestedObserve(String feedbackToken) {
        return RxHelper.fromRunnable(() -> markAsNotInterested(feedbackToken));
    }

    @Override
    public List<String> removeFromHistory(List<String> feedbackTokens) {
        checkSigned();

        List<String> removed = getFeedbackService().removeFromHistory(feedbackTokens);
        // The shorts leave the kept ones too
        HistoryShortsCache.remove(removed);

        return removed;
    }

    @Override
    public Observable<List<String>> removeFromHistoryObserve(List<String> feedbackTokens) {
        return RxHelper.fromCallable(() -> removeFromHistory(feedbackTokens));
    }

    @Override
    public FeedbackReasons getFeedbackReasons(String feedbackToken) {
        checkSigned();

        return getFeedbackService().getReasons(feedbackToken);
    }

    @Override
    public Observable<FeedbackReasons> getFeedbackReasonsObserve(String feedbackToken) {
        return RxHelper.fromCallable(() -> getFeedbackReasons(feedbackToken));
    }

    @Override
    public List<String> getFeedbackTokens(FeedbackEndpoint endpoint) {
        checkSigned();

        return getPanelService().getFeedbackTokens(endpoint);
    }

    @Override
    public Observable<List<String>> getFeedbackTokensObserve(FeedbackEndpoint endpoint) {
        return RxHelper.fromCallable(() -> getFeedbackTokens(endpoint));
    }

    @Override
    public FeedbackEndpoint getHomeFeedbackEndpoint(String videoId) {
        return getPanelService().getHomeFeedbackEndpoint(videoId);
    }

    @Override
    public List<PlaylistInfo> getPlaylistsInfo(String videoId) {
        checkSigned();

        return getPlaylistService().getPlaylistsInfo(videoId);
    }

    private void addToPlaylist(String playlistId, String videoId) {
        checkSigned();

        getPlaylistService().addToPlaylist(playlistId, videoId);
    }

    private void addToPlaylist(String playlistId, MediaItem item) {
        checkSigned();

        PlaylistGroupServiceImpl.cachedItem = item;
        getPlaylistService().addToPlaylist(playlistId, item.getVideoId());
    }

    @Override
    public void removeFromPlaylist(String playlistId, String videoId) {
        checkSigned();

        getPlaylistService().removeFromPlaylist(playlistId, videoId);
    }

    @Override
    public void removeWatchedFromWatchLater() {
        checkSigned();

        getPlaylistService().removeWatched(BrowseApiHelper.WATCH_LATER_PLAYLIST);
    }

    @Override
    public void renamePlaylist(String playlistId, String newName) {
        checkSigned();

        getPlaylistService().renamePlaylist(playlistId, newName);
    }

    @Override
    public void setPlaylistOrder(String playlistId, int playlistOrder) {
        checkSigned();

        getPlaylistService().setPlaylistOrder(playlistId, playlistOrder);
    }

    private void savePlaylist(String playlistId) {
        checkSigned();

        getPlaylistService().savePlaylist(playlistId);
    }

    private void savePlaylist(MediaItem item) {
        checkSigned();

        PlaylistGroupServiceImpl.cachedItem = item;
        getPlaylistService().savePlaylist(item.getPlaylistId());
    }

    @Override
    public void removePlaylist(String playlistId) {
        checkSigned();

        getPlaylistService().removePlaylist(playlistId);
    }

    private void createPlaylist(String playlistName, String videoId) {
        checkSigned();

        getPlaylistService().createPlaylist(playlistName, videoId);
    }

    private void createPlaylist(String playlistName, @Nullable MediaItem item) {
        checkSigned();

        PlaylistGroupServiceImpl.cachedItem = item;
        getPlaylistService().createPlaylist(playlistName, item != null ? item.getVideoId() : null);
    }

    @Override
    public List<SponsorSegment> getSponsorSegments(String videoId) {
        SegmentList segmentList = getSponsorBlockService().getSegmentList(videoId);

        return YouTubeSponsorSegment.from(segmentList);
    }

    @Override
    public List<SponsorSegment> getSponsorSegments(String videoId, Set<String> categories) {
        SegmentList segmentList = getSponsorBlockService().getSegmentList(videoId, categories);

        return YouTubeSponsorSegment.from(segmentList);
    }

    @Override
    public Observable<List<PlaylistInfo>> getPlaylistsInfoObserve(String videoId) {
        return RxHelper.fromCallable(() -> getPlaylistsInfo(videoId));
    }

    @Override
    public Observable<Void> addToPlaylistObserve(String playlistId, String videoId) {
        return RxHelper.fromRunnable(() -> addToPlaylist(playlistId, videoId));
    }

    @Override
    public Observable<Void> addToPlaylistObserve(String playlistId, MediaItem item) {
        return RxHelper.fromRunnable(() -> addToPlaylist(playlistId, item));
    }

    @Override
    public Observable<Void> removeFromPlaylistObserve(String playlistId, String videoId) {
        return RxHelper.fromRunnable(() -> removeFromPlaylist(playlistId, videoId));
    }

    @Override
    public Observable<Void> removeWatchedFromWatchLaterObserve() {
        return RxHelper.fromRunnable(this::removeWatchedFromWatchLater);
    }

    @Override
    public Observable<Void> renamePlaylistObserve(String playlistId, String newName) {
        return RxHelper.fromRunnable(() -> renamePlaylist(playlistId, newName));
    }

    @Override
    public Observable<Void> setPlaylistOrderObserve(String playlistId, int playlistOrder) {
        return RxHelper.fromRunnable(() -> setPlaylistOrder(playlistId, playlistOrder));
    }

    @Override
    public Observable<Void> savePlaylistObserve(String playlistId) {
        return RxHelper.fromRunnable(() -> savePlaylist(playlistId));
    }

    @Override
    public Observable<Void> savePlaylistObserve(MediaItem item) {
        return RxHelper.fromRunnable(() -> savePlaylist(item));
    }

    @Override
    public Observable<Void> removePlaylistObserve(String playlistId) {
        return RxHelper.fromRunnable(() -> removePlaylist(playlistId));
    }

    @Override
    public Observable<Void> createPlaylistObserve(String playlistName, String videoId) {
        return RxHelper.fromRunnable(() -> createPlaylist(playlistName, videoId));
    }

    @Override
    public Observable<Void> createPlaylistObserve(String playlistName, MediaItem item) {
        return RxHelper.fromRunnable(() -> createPlaylist(playlistName, item));
    }

    /**
     * A playlist kept on this device only, never sent to YouTube
     */
    public Observable<Void> createLocalPlaylistObserve(String playlistName) {
        return RxHelper.fromRunnable(() -> PlaylistServiceWrapper.instance().createLocalPlaylist(playlistName));
    }

    /**
     * A playlist kept on this device only (not on YouTube)
     */
    public boolean isLocalPlaylist(String playlistId) {
        return PlaylistServiceWrapper.isCachedPlaylist(playlistId);
    }

    /**
     * YouTube tells about an edit only a while after it's saved, so this comes before what it tells
     *
     * @return the video was added to the playlist (true) or removed from it (false) in the app, null when it wasn't
     */
    @Nullable
    public Boolean getRecentPlaylistEdit(String playlistId, String videoId) {
        return PlaylistServiceWrapper.instance().getRecentEdit(playlistId, videoId);
    }

    /**
     * The playlists of the add dialog by title, Watch later and Liked videos still on top. getPlaylistsInfoObserve gives them as
     * YouTube does, the latest edited first.
     */
    public List<PlaylistInfo> sortPlaylistsByTitle(List<PlaylistInfo> playlistInfos) {
        return PlaylistServiceWrapper.sortByTitle(playlistInfos);
    }

    /**
     * Creates a playlist kept on this device on YouTube, with its videos
     */
    public Observable<Void> copyPlaylistToYouTubeObserve(String playlistId) {
        return RxHelper.fromRunnable(() -> {
            checkSigned();
            PlaylistServiceWrapper.instance().copyCachedPlaylist(playlistId);
        });
    }

    /**
     * Adds the videos of a playlist kept on this device to a playlist on YouTube, the ones it hasn't yet. Both stay.
     * On a thread of its own: one request a video, so a big playlist would hold one of the pool's few threads for long
     * (see RxHelper.fromCallableNow).
     */
    public Observable<PlaylistMergeResult> mergePlaylistToYouTubeObserve(String playlistId, String youTubePlaylistId) {
        return RxHelper.createLong(emitter -> {
            checkSigned();
            emitter.onNext(PlaylistServiceWrapper.instance().mergeCachedPlaylist(playlistId, youTubePlaylistId));
            emitter.onComplete();
        });
    }

    /**
     * The titles of the playlists on YouTube and on this device, which a new playlist can't have
     */
    public Observable<Set<String>> getPlaylistTitlesObserve() {
        return RxHelper.fromCallable(() -> PlaylistServiceWrapper.instance().getPlaylistTitles());
    }

    /**
     * The selected account, or no account when signed out, has playlists kept on this device: the Playlists section shows them signed
     * out too
     */
    public boolean hasPlaylistsOnDevice() {
        return PlaylistServiceWrapper.hasPlaylistsOnDevice();
    }

    /**
     * An entry of the Playlists section that is a playlist kept on this device (its videos are exported from here), not one on YouTube
     */
    public boolean isKeptOnDevice(MediaItem playlist) {
        return PlaylistServiceWrapper.isKeptOnDevice(playlist);
    }

    /**
     * A playlist of the add dialog (see getPlaylistsInfoObserve) kept on this device, not one on YouTube
     */
    public boolean isKeptOnDevice(PlaylistInfo playlist) {
        return PlaylistServiceWrapper.isKeptOnDevice(playlist);
    }

    /**
     * A row of the Playlists section with the videos of a playlist kept on this device, not of one on YouTube
     */
    public boolean isKeptOnDevice(MediaGroup playlist) {
        return PlaylistServiceWrapper.isKeptOnDevice(playlist);
    }

    /**
     * The playlists of the Playlists section as a file, videos included. One on YouTube is read whole, page after page.
     */
    public Observable<String> exportPlaylistsObserve(List<MediaItem> playlists) {
        return RxHelper.fromCallable(() -> PlaylistServiceWrapper.instance().exportPlaylists(playlists));
    }

    /**
     * The playlists in a file made by exportPlaylistsObserve, or in a list of YouTube links or video ids, one a line.
     * Not added anywhere yet (see importPlaylistsObserve).
     */
    public Observable<List<ItemGroup>> readPlaylistsObserve(File file) {
        return RxHelper.fromCallable(() -> PlaylistFile.read(file));
    }

    /**
     * Adds the playlists read from a file, each a new playlist on this device or on YouTube
     *
     * @param playlists keyed by the title each is added under, one not taken (see getPlaylistTitlesObserve)
     */
    public Observable<Void> importPlaylistsObserve(Map<String, ItemGroup> playlists, boolean toYouTube) {
        return RxHelper.fromRunnable(() -> {
            if (toYouTube) {
                checkSigned();
            }

            PlaylistServiceWrapper.instance().importPlaylists(playlists, toYouTube);
        });
    }

    @Override
    public Observable<List<EndScreenItem>> getEndScreenObserve(String videoId) {
        return RxHelper.fromCallable(() -> new ArrayList<>(getVideoInfoService().getEndScreen(videoId)));
    }

    @Override
    public Observable<List<MediaSubtitle>> getSubtitlesObserve(String videoId) {
        return RxHelper.fromCallable(() -> {
            List<MediaSubtitle> subtitles = new ArrayList<>();

            // Fails when it isn't known whether there are any (see VideoInfoService#getCaptionTracks): not taken for none
            for (CaptionTrack track : getVideoInfoService().getCaptionTracks(videoId)) {
                subtitles.add(YouTubeMediaSubtitle.from(track));
            }

            return subtitles;
        });
    }

    @Override
    public Observable<List<MediaFormat>> getDirectFormatsObserve(String videoId) {
        return RxHelper.fromCallable(() -> {
            List<MediaFormat> formats = YouTubeMediaItemFormatInfo.from(getVideoInfoService().getDirectInfo(videoId)).getAdaptiveFormats();

            return formats != null ? formats : new ArrayList<>();
        });
    }

    @Override
    public Observable<List<InfoCardItem>> getInfoCardsObserve(String videoId) {
        return RxHelper.fromCallable(() -> new ArrayList<>(InfoCardsService.instance().getInfoCards(videoId)));
    }

    @Override
    public Observable<List<SponsorSegment>> getSponsorSegmentsObserve(String videoId) {
        return RxHelper.fromCallable(() -> getSponsorSegments(videoId));
    }

    @Override
    public Observable<List<SponsorSegment>> getSponsorSegmentsObserve(String videoId, Set<String> categories) {
        return RxHelper.fromCallable(() -> getSponsorSegments(videoId, categories));
    }

    @Override
    public Observable<DeArrowData> getDeArrowDataObserve(String videoId) {
        return RxHelper.fromCallable(() -> getDeArrowData(videoId));
    }

    @Override
    public Observable<DeArrowData> getDeArrowDataObserve(List<String> videoIds) {
        return RxHelper.create(emitter -> {
            for (String videoId : videoIds) {
                DeArrowData result = getDeArrowData(videoId);
                if (result != null) {
                    emitter.onNext(result);
                }
            }
            emitter.onComplete();
        });
    }

    private DeArrowData getDeArrowData(String videoId) {
        return DeArrowService.getData(videoId);
    }

    @Override
    public Observable<AiSListData> getAiSListDataObserve() {
        return RxHelper.fromCallable(AiSListService::getData);
    }

    @Override
    public Observable<AiSListReport> reportAiSListChannelObserve(String channelHandle, String videoUrl, String username) {
        return RxHelper.fromCallable(() -> AiSListService.report(channelHandle, videoUrl, username));
    }

    @Override
    public Observable<Map<String, String>> getChannelHandlesObserve(String videoId) {
        return RxHelper.fromCallable(() -> getWatchNextService().getChannelHandles(videoId));
    }

    @Override
    public Observable<Map<String, VideoChannel>> getVideoChannelsObserve(List<String> videoIds) {
        return RxHelper.fromCallable(() -> VideoCategoryService.getVideoChannels(videoIds));
    }

    @Override
    public Observable<Map<String, VideoCategory>> getVideoCategoriesObserve(List<String> videoIds) {
        return RxHelper.fromCallable(() -> VideoCategoryService.getCategories(videoIds));
    }

    @Override
    public Observable<Map<String, VideoCategory>> getVideoTopicsObserve(List<String> videoIds) {
        return RxHelper.fromCallable(() -> VideoCategoryService.getTopics(videoIds));
    }

    @Override
    public Observable<Map<String, Long>> getPublishedDatesObserve(List<String> videoIds) {
        return RxHelper.fromCallable(() -> VideoCategoryService.getPublishedDates(videoIds));
    }

    @Override
    public Observable<Map<String, Boolean>> getStreamedObserve(List<String> videoIds) {
        return RxHelper.fromCallable(() -> VideoCategoryService.getStreamed(videoIds));
    }

    @Override
    public Observable<Map<String, Boolean>> getAiLabelsObserve(List<String> videoIds) {
        return RxHelper.fromCallable(() -> AiLabelService.getLabels(videoIds));
    }

    @Override
    public Observable<String> checkDataApiKeyObserve(String key) {
        return RxHelper.fromCallable(() -> VideoCategoryService.checkKey(key));
    }

    @Override
    public Observable<DislikeData> getDislikeDataObserve(String videoId) {
        return RxHelper.fromCallable(() -> getWatchNextService().getDislikeData(videoId));
    }

    @Override
    public Observable<String> getUnlocalizedTitleObserve(String videoId) {
        return RxHelper.fromCallable(() -> getWatchNextService().getUnlocalizedTitle(videoId));
    }

    @Override
    public Observable<String> getUploaderNameObserve(String videoId) {
        return RxHelper.fromCallable(() -> getWatchNextService().getUploaderName(videoId));
    }

    private void checkSigned() {
        getSignInService().checkAuth();
    }

    @NonNull
    private static YouTubeSignInService getSignInService() {
        return YouTubeSignInService.instance();
    }

    @NonNull
    private static SponsorBlockService getSponsorBlockService() {
        return SponsorBlockService.instance();
    }

    @NonNull
    private static TrackingService getTrackingService() {
        return TrackingService.instance();
    }

    @NonNull
    private static VideoInfoService getVideoInfoService() {
        return VideoInfoService.instance();
    }

    @NonNull
    private static ActionsService getActionsService() {
        return ActionsServiceWrapper.instance();
    }

    @NonNull
    private static PlaylistService getPlaylistService() {
        return PlaylistServiceWrapper.instance();
    }

    @NonNull
    private static FeedbackService getFeedbackService() {
        return FeedbackService.instance();
    }

    @NonNull
    private static PanelService getPanelService() {
        return PanelService.INSTANCE;
    }

    @NonNull
    private static WatchNextService getWatchNextService() {
        return WatchNextServiceWrapper.INSTANCE;
    }

    private static void syncItem(MediaItem item, MediaItemMetadata metadata) {
        if (item instanceof BaseMediaItem) {
            ((BaseMediaItem) item).sync(metadata);
        } else if (item instanceof YouTubeMediaItem) {
            ((YouTubeMediaItem) item).sync(metadata);
        }
    }
}
