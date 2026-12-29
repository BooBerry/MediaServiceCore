package com.liskovsoft.youtubeapi.service;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.mediaserviceinterfaces.ContentService;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.actions.ActionsService;
import com.liskovsoft.youtubeapi.actions.ActionsServiceWrapper;
import com.liskovsoft.youtubeapi.browse.v2.BrowseService2;
import com.liskovsoft.youtubeapi.browse.v2.BrowseService2Wrapper;
import com.liskovsoft.youtubeapi.browse.v2.HistoryShortsCache;
import com.liskovsoft.youtubeapi.browse.v2.ShortsProbe;
import com.liskovsoft.youtubeapi.browse.v2.SubscriptionsShortsCache;
import com.liskovsoft.youtubeapi.browse.v2.WatchedChannelsCache;
import com.liskovsoft.youtubeapi.channelfeed.ChannelFeedService;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SearchContinuationMediaGroup;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SearchSectionMediaGroup;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SuggestionsGroup;
import com.liskovsoft.youtubeapi.next.v2.WatchNextService;
import com.liskovsoft.youtubeapi.next.v2.WatchNextServiceWrapper;
import com.liskovsoft.youtubeapi.search.v1.SearchServiceWrapper;
import com.liskovsoft.youtubeapi.search.v2.SearchService2;
import com.liskovsoft.youtubeapi.search.v2.SearchService2Wrapper;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.utils.UtilsService;
import com.liskovsoft.youtubeapi.browse.v1.BrowseService;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.googlecommon.common.helpers.AccountChanges;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.BaseMediaGroup;
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.youtubeapi.search.v1.SearchService;
import com.liskovsoft.youtubeapi.search.v1.models.SearchResult;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup;
import io.reactivex.Observable;
import io.reactivex.ObservableEmitter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class YouTubeContentService implements ContentService {
    private static final String TAG = YouTubeContentService.class.getSimpleName();
    /**
     * Of a section's rows (Home, a channel, News): the pages of them read one after another as the section loads, about 4 rows each
     * (see emitGroupsPartial). The server says whether another follows: News, Music, Sports and Live ended at their second page
     * (signed out, 2026-12-14). One that never stopped saying so would be read for as long as the section stays open, behind the
     * player too, every page's rows kept.
     */
    @VisibleForTesting
    static final int MAX_SECTION_LIST_PAGES = 30;
    private static YouTubeContentService sInstance;

    private YouTubeContentService() {
        Log.d(TAG, "Starting...");
    }

    public static ContentService instance() {
        if (sInstance == null) {
            sInstance = new YouTubeContentService();
        }

        return sInstance;
    }

    @Override
    public List<MediaGroup> getSearch(String searchText) {
        checkSigned();

        //SearchResult search = getSearchService().getSearch(searchText);
        //return YouTubeMediaGroup.from(search, MediaGroup.TYPE_SEARCH);
        return getSearchService2().getSearch(searchText);
    }

    @Override
    public List<MediaGroup> getSearch(String searchText, int options) {
        checkSigned();

        //SearchResult search = getSearchService().getSearch(searchText, options);
        //return YouTubeMediaGroup.from(search, MediaGroup.TYPE_SEARCH);
        return getSearchService2().getSearch(searchText, options);
    }

    @Override
    public Observable<List<MediaGroup>> getSearchObserve(String searchText) {
        return RxHelper.fromCallable(() -> getSearch(searchText));
    }

    @Override
    public Observable<List<MediaGroup>> getSearchObserve(String searchText, int options) {
        return RxHelper.fromCallable(() -> getSearch(searchText, options));
    }

    @Override
    public List<String> getSearchTags(String searchText) {
        checkSigned();

        return getSearchService2().getSearchTags(searchText);
    }

    @Override
    public Observable<List<String>> getSearchTagsObserve(String searchText) {
        return RxHelper.fromCallable(() -> getSearchTags(searchText));
    }

    @Override
    public Observable<List<String>> getChannelNamesObserve(String query) {
        return RxHelper.fromCallable(() -> getSearchService2().getChannelNames(query));
    }

    @Override
    public Observable<List<MediaItem>> getChannelsByNameObserve(String name) {
        return RxHelper.fromCallable(() -> getSearchService2().getChannels(name));
    }

    @Override
    public MediaGroup getSubscriptions() {
        Log.d(TAG, "Getting subscriptions...");

        checkSigned();

        MediaGroup subscriptions = getBrowseService2().getSubscriptions();

        // TEMP fix. Subs not fully populated.
        //if (subscriptions != null && subscriptions.getMediaItems() != null && subscriptions.getMediaItems().size() <= 5) {
        //    MediaGroup continuation = continueGroup(subscriptions);
        //    if (continuation == null || continuation.getMediaItems() == null || continuation.getMediaItems().isEmpty()) {
        //        if (getMediaServiceData() != null && !getMediaServiceData().isLegacyUIEnabled()) {
        //            getMediaServiceData().setLegacyUIEnabled(true);
        //            return getBrowseService2().getSubscriptions();
        //        }
        //    }
        //}

        return subscriptions;
    }

    @Override
    public Observable<MediaGroup> getSubscriptionsObserve() {
        return RxHelper.fromCallable(this::getSubscriptions);
    }

    @Override
    public MediaGroup getChannelFeed(String... channelIds) {
        if (channelIds == null) {
            return null;
        }

        checkSigned();

        return ChannelFeedService.getFeed(Arrays.asList(channelIds));
    }

    @Override
    public Observable<MediaGroup> getChannelFeedObserve(String... channelIds) {
        return RxHelper.fromCallable(() -> getChannelFeed(channelIds));
    }

    @Override
    public Observable<MediaGroup> getSubscriptionsShortsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return SubscriptionsShortsCache.getOrRead(() -> getBrowseService2().getSubscriptionsShorts());
        });
    }

    @Override
    public void clearSubscriptionsShorts() {
        SubscriptionsShortsCache.clear();
    }

    @Override
    public long getLastChangeTimeMs() {
        return AccountChanges.getLastChangeTimeMs();
    }

    @Override
    public Observable<MediaGroup> getChannelFeedShortsObserve(String... channelIds) {
        return RxHelper.fromCallable(() -> {
            if (channelIds == null) {
                return null;
            }

            checkSigned();

            return ChannelFeedService.getShortsFeed(Arrays.asList(channelIds));
        });
    }

    @Override
    public Observable<MediaGroup> getChannelShortsObserve(MediaItem channel) {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getChannelShortsAsGrid(channel);
        });
    }

    @Override
    public MediaGroup getSubscribedChannels() {
        checkSigned();

        return getBrowseService2().getSubscribedChannels();
    }

    @Override
    public MediaGroup getSubscribedChannelsByNewContent() {
        checkSigned();

        //List<GridTab> subscribedChannels = getBrowseService().getSubscribedChannelsUpdate();
        //return YouTubeMediaGroup.fromTabs(subscribedChannels, MediaGroup.TYPE_CHANNEL_UPLOADS);

        return getBrowseService2().getSubscribedChannelsByNewContent();
    }

    @Override
    public MediaGroup getSubscribedChannelsByName() {
        checkSigned();

        return getBrowseService2().getSubscribedChannelsByName();
    }

    @Override
    public MediaGroup getSubscribedChannelsByRelevance() {
        checkSigned();

        return getBrowseService2().getSubscribedChannelsByRelevance();
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannels);
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsByNewContentObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsByNewContent);
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsByNameObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsByName);
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsByRelevanceObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsByRelevance);
    }

    @Override
    public MediaGroup getRecommended() {
        Log.d(TAG, "Getting recommended...");

        checkSigned();

        kotlin.Pair<List<MediaGroup>, String> home = getBrowseService2().getHome();

        List<MediaGroup> groups = home != null ? home.getFirst() : null;

        return groups != null && !groups.isEmpty() ? groups.get(0) : null;
    }

    @Override
    public Observable<MediaGroup> getRecommendedObserve() {
        return RxHelper.fromCallable(this::getRecommended);
    }

    @Override
    public MediaGroup getHistory() {
        Log.d(TAG, "Getting history...");

        checkSigned();

        return getBrowseService2().getHistory();
    }

    @Override
    public Observable<MediaGroup> getHistoryObserve() {
        return RxHelper.fromCallable(this::getHistory);
    }

    @Override
    public List<MediaGroup> getHistoryRows() {
        Log.d(TAG, "Getting history rows...");

        checkSigned();

        return getBrowseService2().getHistoryRows();
    }

    @Override
    public Observable<List<MediaGroup>> getHistoryRowsObserve() {
        // One emission: the shorts row is there with the videos, not popped in under them
        return RxHelper.create(emitter -> emitGroups(emitter, getHistoryRows()));
    }

    @Override
    public MediaGroup getHistoryVideos() {
        Log.d(TAG, "Getting history videos...");

        checkSigned();

        return getBrowseService2().getHistoryVideos();
    }

    @Override
    public Observable<MediaGroup> getHistoryVideosObserve() {
        return RxHelper.fromCallable(this::getHistoryVideos);
    }

    @Override
    public Observable<MediaGroup> getHistoryShortsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getHistoryShorts();
        });
    }

    @Override
    public MediaGroup getWatchLater() {
        checkSigned();

        return getBrowseService2().getWatchLater();
    }

    @Override
    public MediaGroup getPlaylist(String playlistId) {
        checkSigned();

        return getBrowseService2().getPlaylist(playlistId);
    }

    @Override
    public Observable<MediaGroup> getWatchLaterObserve() {
        return RxHelper.fromCallable(this::getWatchLater);
    }

    @Override
    public Observable<MediaGroup> getWatchLaterVideosObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getWatchLaterVideos();
        });
    }

    @Override
    public Observable<MediaGroup> getWatchLaterShortsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getWatchLaterShorts();
        });
    }

    @Override
    public MediaGroup getGroup(String reloadPageKey) {
        return getBrowseService2().getGroup(reloadPageKey, MediaGroup.TYPE_UNDEFINED, null);
    }

    @Override
    public MediaGroup getGroup(MediaItem mediaItem) {
        return mediaItem.getReloadPageKey() != null ?
                getBrowseService2().getGroup(mediaItem.getReloadPageKey(), mediaItem.getType(), mediaItem.getTitle()) :
                getBrowseService2().getChannelAsGrid(mediaItem.getChannelId());
    }

    @Override
    public Observable<MediaGroup> getGroupObserve(MediaItem mediaItem) {
        return RxHelper.fromCallable(() -> getGroup(mediaItem));
    }

    @Override
    public Observable<MediaGroup> getGroupObserve(String reloadPageKey) {
        return RxHelper.fromCallable(() -> getGroup(reloadPageKey));
    }

    @Override
    public List<MediaGroup> getHome() {
        checkSigned();

        List<MediaGroup> result = new ArrayList<>();
        kotlin.Pair<List<MediaGroup>, String> home = getBrowseService2().getHome();
        List<MediaGroup> groups = home != null ? home.getFirst() : null;

        if (groups == null) {
            Log.e(TAG, "Home group is empty");
            return null;
        }

        for (MediaGroup group : groups) {
            // Load chips
            if (group != null && group.isEmpty()) {
                List<MediaGroup> sections = getBrowseService2().continueEmptyGroup(group);

                if (sections != null) {
                    result.addAll(sections);
                }
            } else if (group != null) {
                result.add(group);
            }
        }

        return result;
    }

    @Override
    public Observable<List<MediaGroup>> getHomeObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getHome());
        });
    }

    @Override
    public Observable<MediaGroup> getShortsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            //emitGroup(emitter, getBrowseService2().getShorts());

            MediaGroup shorts = getBrowseService2().getShorts();

            if (shorts != null && shorts.getNextPageKey() != null) {
                emitGroup(emitter, shorts);
            } else {
                emitGroupPartial(emitter, shorts);
                emitGroup(emitter, getBrowseService2().getShorts2());
            }
        });
    }

    @Override
    public Observable<List<MediaGroup>> getKidsHomeObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getKidsHome());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getSportsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getSports());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getLiveObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getLive());
        });
    }

    @Override
    public List<MediaGroup> getMyVideos() {
        checkSigned();

        MediaGroup videos = getBrowseService2().getMyVideos();

        return Arrays.asList(videos, getBrowseService2().getMyShorts(videos));
    }

    @Override
    public Observable<List<MediaGroup>> getMyVideosObserve() {
        // One emission: the shorts row is there with the videos, not popped in under them
        return RxHelper.create(emitter -> emitGroups(emitter, getMyVideos()));
    }

    @Override
    public Observable<MediaGroup> getMyVideosGridObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getMyVideos();
        });
    }

    @Override
    public Observable<MediaGroup> getMyShortsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            // The shorts are on the channel of the account's videos (see BrowseService2.getMyShorts)
            return getBrowseService2().getMyShorts(getBrowseService2().getMyVideos());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getMusicObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            MediaGroup firstRow = getBrowseService2().getLikedMusic();
            emitGroupsPartial(emitter, Collections.singletonList(firstRow));

            emitGroups(emitter, getBrowseService2().getMusic());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getNewsObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getNews());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getGamingObserve() {
        return RxHelper.create(emitter -> {
            checkSigned();

            emitGroups(emitter, getBrowseService2().getGaming());
        });
    }

    @Override
    public Observable<List<MediaGroup>> getChannelObserve(String channelId) {
        return getChannelObserve(channelId, null, null);
    }

    @Override
    public Observable<List<MediaGroup>> getChannelObserve(MediaItem item) {
        return getChannelObserve(item.getChannelId(), item.getTitle(), item.getParams());
    }

    private Observable<List<MediaGroup>> getChannelObserve(String channelId, String title, String params) {
        return RxHelper.create(emitter -> {
            checkSigned();

            String canonicalId = UtilsService.canonicalChannelId(channelId);

            // Special type of channel that could be found inside Music section (see Liked row More button)
            if (YouTubeHelper.isGridChannel(canonicalId)) {
                MediaGroup gridChannel = getBrowseService2().getGridChannel(canonicalId, params);

                if (gridChannel instanceof BaseMediaGroup && !gridChannel.isEmpty()) {
                    ((BaseMediaGroup) gridChannel).setTitle(title);
                    emitGroups(emitter, Collections.singletonList(gridChannel));
                } else {
                    kotlin.Pair<List<MediaGroup>, String> channel = getBrowseService2().getChannel(canonicalId, params);
                    emitGroups(emitter, channel);
                }
            } else {
                kotlin.Pair<List<MediaGroup>, String> channel = getBrowseService2().getChannel(canonicalId, params);
                emitGroups(emitter, channel);
            }
        });
    }

    @Nullable
    private List<MediaGroup> getChannelSortingOptions(String channelId) {
        checkSigned();

        return getBrowseService2().getChannelSortingOptions(channelId);
    }

    @Override
    public Observable<List<MediaGroup>> getChannelSortingOptionsObserve(String channelId) {
        return RxHelper.fromCallable(() -> getChannelSortingOptions(channelId));
    }

    @Override
    public Observable<List<MediaGroup>> getChannelSortingOptionsObserve(MediaItem item) {
        return item != null && item.getChannelId() != null ? getChannelSortingOptionsObserve(item.getChannelId()) : null;
    }

    @Override
    public MediaGroup getChannelSearch(String channelId, String query) {
        checkSigned();

        return getBrowseService2().getChannelSearch(channelId, query);
    }

    @Override
    public Observable<MediaGroup> getChannelSearchObserve(String channelId, String query) {
        return RxHelper.fromCallable(() -> getChannelSearch(channelId, query));
    }

    @Override
    public Observable<MediaGroup> getPlaylistVideosObserve(String playlistId) {
        return RxHelper.fromCallable(() -> getPlaylistVideos(playlistId));
    }

    @Override
    public Observable<MediaGroup> markShortsObserve(MediaGroup group) {
        return RxHelper.fromCallable(() -> {
            ShortsProbe.INSTANCE.markShorts(group.getMediaItems(), MediaServiceData.instance().isLegacyUIEnabled());
            return group;
        });
    }

    private MediaGroup getPlaylistVideos(String playlistId) {
        checkSigned();

        MediaGroup videos = getBrowseService2().getPlaylistVideos(playlistId);

        // Says why, with the host (see RetrofitHelper.takeNoAnswerReason): a page that failed isn't an empty playlist
        if (videos == null) {
            throw new IllegalStateException(RxHelper.NULL_RESULT + ": " + RetrofitHelper.takeNoAnswerReason());
        }

        return videos;
    }

    /**
     * The next page of a section's rows (see BrowseService2#continueSectionList)
     */
    @VisibleForTesting
    interface SectionListPages {
        /**
         * @return the page's rows and the key of the one after it, null when it couldn't be read
         */
        @Nullable
        kotlin.Pair<List<MediaGroup>, String> next(String nextKey, int groupType);
    }

    private void emitGroups(ObservableEmitter<List<MediaGroup>> emitter, kotlin.Pair<List<MediaGroup>, String> groupsAndKey) {
        if ((groupsAndKey == null || groupsAndKey.getFirst() == null || groupsAndKey.getFirst().isEmpty()) && failNoAnswer(emitter)) {
            return;
        }

        emitGroupsPartial(emitter, groupsAndKey);

        emitter.onComplete();
    }

    /**
     * Nothing came because the section's request failed (an HTTP error, a refused connection): fails with why and from which host, as
     * a source that gives nothing says it (see RxHelper#NULL_RESULT), e.g. "fromNullable result is null: refused (www.youtube.com)".
     * Completing with nothing read as an empty section, and the page said only "Can't load content" (electriceel#157 follow-up).
     *
     * @return it failed; false for an answer with nothing in it, which completes as before
     */
    private static boolean failNoAnswer(ObservableEmitter<?> emitter) {
        String reason = RetrofitHelper.takeFailureReason();

        if (reason == null) {
            return false;
        }

        emitter.tryOnError(new IllegalStateException(RxHelper.NULL_RESULT + ": " + reason));

        return true;
    }

    private void emitGroupsPartial(ObservableEmitter<List<MediaGroup>> emitter, kotlin.Pair<List<MediaGroup>, String> groupsAndKey) {
        emitGroupsPartial(emitter, groupsAndKey, (nextKey, groupType) -> getBrowseService2().continueSectionList(nextKey, groupType));
    }

    /**
     * The section's rows, then the ones of its next pages, each page as it comes. The server says whether there's a next one, so it's
     * taken at its word only so far: up to MAX_SECTION_LIST_PAGES of them, none it gave before, none that begins as the first one
     * did (see leadingTitles), and none once nobody listens.
     */
    @VisibleForTesting
    void emitGroupsPartial(ObservableEmitter<List<MediaGroup>> emitter, kotlin.Pair<List<MediaGroup>, String> groupsAndKey,
                           SectionListPages pages) {
        if (groupsAndKey == null) {
            Log.e(TAG, "emitGroupsPartial: groupsAndKey is null");
            return;
        }

        List<MediaGroup> groups = groupsAndKey.getFirst();
        String nextKey = groupsAndKey.getSecond();
        Set<String> readKeys = new HashSet<>();
        List<String> firstTitles = leadingTitles(groups);
        int pageCount = 1;

        while (groups != null && !groups.isEmpty()) {
            // The section's start again, under a key not read before: its rows would be shown twice
            if (pageCount > 1 && firstTitles != null && firstTitles.equals(leadingTitles(groups))) {
                Log.d(TAG, "emitGroupsPartial: page %s begins as the first one did, the section has started over", pageCount);
                break;
            }

            emitGroupsPartial(emitter, groups);

            if (nextKey == null || emitter.isDisposed()) {
                break;
            }

            if (pageCount >= MAX_SECTION_LIST_PAGES) {
                Log.e(TAG, "emitGroupsPartial: the section still has a next page after %s, the rest isn't read", pageCount);
                break;
            }

            // The page it leads to was read: asked again, it would lead here again
            if (!readKeys.add(nextKey)) {
                Log.e(TAG, "emitGroupsPartial: page %s's next page is one read before, the section ends here", pageCount);
                break;
            }

            // A list of rows may have none in a place (see below): the type is a row's that is there, and a page of none ends it
            MediaGroup firstGroup = Helpers.findFirst(groups, group -> group != null);

            if (firstGroup == null) {
                break;
            }

            groupsAndKey = pages.next(nextKey, firstGroup.getType());
            pageCount++;
            groups = groupsAndKey != null ? groupsAndKey.getFirst() : null;
            nextKey = groupsAndKey != null ? groupsAndKey.getSecond() : null;
        }
    }

    /**
     * How a page begins: the titles of its rows up to its second titled one, in order (null for a row without one), or null when it
     * has fewer than two. Home's last page leads to its first one again, refreshed, under a new key (upstream MediaServiceCore
     * 62962704, which tells it by the first row's title). One title is too little to tell it by: a later row may have the first
     * one's name (e.g. Shorts) without being the start.
     */
    @Nullable
    private static List<String> leadingTitles(List<MediaGroup> groups) {
        if (groups == null) {
            return null;
        }

        List<String> titles = new ArrayList<>();
        int titled = 0;

        for (MediaGroup group : groups) {
            String title = group != null ? group.getTitle() : null;
            boolean hasTitle = title != null && !title.isEmpty();
            titles.add(hasTitle ? title : null);

            if (hasTitle && ++titled == 2) {
                return titles;
            }
        }

        return null;
    }

    private void emitGroups(ObservableEmitter<List<MediaGroup>> emitter, List<MediaGroup> groups) {
        if ((groups == null || groups.isEmpty()) && failNoAnswer(emitter)) {
            return;
        }

        emitGroupsPartial(emitter, groups);

        emitter.onComplete();
    }

    private void emitGroupsPartial(ObservableEmitter<List<MediaGroup>> emitter, List<MediaGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            Log.e(TAG, "emitGroupsPartial: groups are null or empty");
            return;
        }

        MediaGroup firstGroup = groups.get(0);
        Log.d(TAG, "emitGroupsPartial: begin emitting group of type %s...", firstGroup != null ? firstGroup.getType() : null);

        List<MediaGroup> collector = new ArrayList<>();

        for (MediaGroup group : groups) { // Preserve positions
            if (group == null) {
                continue;
            }

            if (group.isEmpty()) { // Contains Chips (nested sections)?
                if (!collector.isEmpty()) {
                    emitter.onNext(collector);
                    collector = new ArrayList<>();
                }

                List<MediaGroup> sections = getBrowseService2().continueEmptyGroup(group);

                if (sections != null) {
                    emitter.onNext(sections);
                }
            } else {
                collector.add(group);
            }
        }

        if (!collector.isEmpty()) {
            emitter.onNext(collector);
        }
    }

    private void emitGroup(ObservableEmitter<MediaGroup> emitter, MediaGroup group) {
        emitGroupPartial(emitter, group);

        emitter.onComplete();
    }

    private void emitGroupPartial(ObservableEmitter<MediaGroup> emitter, MediaGroup group) {
        if (group == null) {
            Log.e(TAG, "emitGroupPartial: group is null");
            return;
        }

        Log.d(TAG, "emitGroupPartial: begin emitting group of type %s...", group.getType());

        emitter.onNext(group);
    }

    @Override
    public MediaGroup continueGroup(MediaGroup mediaGroup) {
        MediaGroup result = continueGroupChecked(mediaGroup);

        if (result == null) {
            return null;
        }

        if (result.isEmpty()) {
            // All contents has been filtered (e.g. shorts)
            return continueGroupChecked(result);
        }

        return result;
    }

    private MediaGroup continueGroupChecked(MediaGroup mediaGroup) {
        MediaGroup result = continueGroupInt(mediaGroup);

        if (result == null) {
            return null;
        }

        if (Helpers.equals(mediaGroup.getMediaItems(), result.getMediaItems()) &&
                Helpers.equals(mediaGroup.getNextPageKey(), result.getNextPageKey())) {
            // Result group is duplicate of the original. Seems that we've reached the end before. Skipping...
            return null;
        }

        return result;
    }

    private MediaGroup continueGroupInt(MediaGroup mediaGroup) {
        if (mediaGroup == null) {
            return null;
        }

        checkSigned();

        Log.d(TAG, "Continue group " + mediaGroup.getTitle() + "...");

        if (mediaGroup instanceof SuggestionsGroup) {
            return getWatchNextService().continueGroup(mediaGroup);
        }

        if (mediaGroup instanceof SearchSectionMediaGroup || mediaGroup instanceof SearchContinuationMediaGroup) {
            return getSearchService2().continueSearch(mediaGroup.getNextPageKey());
        }

        if (mediaGroup instanceof BaseMediaGroup) {
            MediaGroup group = null;

            // Fix channels with multiple empty groups (e.g. https://www.youtube.com/@RuhiCenetMedya/videos)
            for (int i = 0; i < 3; i++) {
                group = getBrowseService2().continueGroup(group == null ? mediaGroup : group);

                if (group == null || !group.isEmpty()) {
                    break;
                }
            }

            return group;
        }

        String nextKey = YouTubeHelper.extractNextKey(mediaGroup);

        switch (mediaGroup.getType()) {
            case MediaGroup.TYPE_SEARCH:
                return YouTubeMediaGroup.from(
                        getSearchService().continueSearch(nextKey),
                        mediaGroup);
            case MediaGroup.TYPE_HISTORY:
            case MediaGroup.TYPE_SUBSCRIPTIONS:
            case MediaGroup.TYPE_USER_PLAYLISTS:
            case MediaGroup.TYPE_CHANNEL_UPLOADS:
            case MediaGroup.TYPE_UNDEFINED:
                return YouTubeMediaGroup.from(
                        getBrowseService().continueGridTab(nextKey),
                        mediaGroup
                );
            default:
                return YouTubeMediaGroup.from(
                        getBrowseService().continueSection(nextKey),
                        mediaGroup
                );
        }
    }

    @Override
    public Observable<MediaGroup> continueGroupObserve(MediaGroup mediaGroup) {
        return RxHelper.fromCallable(() -> continueGroup(mediaGroup));
    }

    private void checkSigned() {
        getSignInService().checkAuth();
    }

    @Override
    public Observable<List<MediaGroup>> getPlaylistRowsObserve() {
        return getPlaylistRowsObserve(true);
    }

    @Override
    public Observable<List<MediaGroup>> getPlaylistRowsByLastEditedObserve() {
        return getPlaylistRowsObserve(false);
    }

    private Observable<List<MediaGroup>> getPlaylistRowsObserve(boolean byTitle) {
        return RxHelper.create(emitter -> {
            checkSigned();

            MediaGroup playlists = byTitle ? getPlaylists() : getPlaylistsByLastEdited();

            if (playlists != null && playlists.getMediaItems() != null) {
                for (MediaItem playlist : playlists.getMediaItems()) {
                    kotlin.Pair<List<MediaGroup>, String> content = getBrowseService2().getChannel(playlist.getChannelId(), playlist.getParams());
                    if (content != null && content.getFirst() != null) {
                        MediaGroup mediaGroup = content.getFirst().get(0);
                        if (mediaGroup instanceof BaseMediaGroup) {
                            ((BaseMediaGroup) mediaGroup).setTitle(playlist.getTitle());
                        }
                        emitter.onNext(content.getFirst());
                    }
                }
                emitter.onComplete();
            } else {
                RxHelper.onError(emitter, "getPlaylistsRowObserve: the content is null");
            }
        });
    }

    @Override
    public Observable<MediaGroup> getPlaylistsObserve() {
        return RxHelper.fromCallable(this::getPlaylists);
    }

    @Override
    public Observable<MediaGroup> getPlaylistsByLastEditedObserve() {
        return RxHelper.fromCallable(this::getPlaylistsByLastEdited);
    }

    private MediaGroup getPlaylists() {
        checkSigned();

        return getBrowseService2().getMyPlaylists();
    }

    private MediaGroup getPlaylistsByLastEdited() {
        checkSigned();

        return getBrowseService2().getMyPlaylistsByLastEdited();
    }

    @Override
    public Observable<List<String>> getWatchLaterVideoIdsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getWatchLaterVideoIds();
        });
    }

    @Override
    public MediaGroup getSubscribedChannelsWithIds() {
        checkSigned();

        return getBrowseService2().getSubscribedChannelsWithIds();
    }

    @Override
    public Observable<MediaGroup> getSubscribedChannelsWithIdsObserve() {
        return RxHelper.fromCallable(this::getSubscribedChannelsWithIds);
    }

    @Override
    public Observable<List<String>> getSubscribedChannelIdsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            return getBrowseService2().getSubscribedChannelIds();
        });
    }

    @Override
    public Observable<List<String>> getMembershipChannelIdsObserve() {
        return RxHelper.fromCallable(() -> {
            checkSigned();

            // Signed out, the guide is the one of no account: null, an error
            return getSignInService().isSigned() ? getBrowseService2().getMembershipChannelIds() : null;
        });
    }

    @Override
    public void enableHistory(boolean enable) {
        if (enable) {
            getActionsService().resumeWatchHistory();
        } else {
            getActionsService().pauseWatchHistory();
        }
    }

    @Override
    public void clearHistory() {
        getActionsService().clearWatchHistory();
        HistoryShortsCache.clear();
        WatchedChannelsCache.clear();
    }

    @Override
    public void clearSearchHistory() {
        getActionsService().clearSearchHistory();
        getSearchService2().clearSearchHistory();
    }

    @Override
    public void removeSearchTag(String tag) {
        getSearchService2().removeTag(tag);
    }

    @NonNull
    private static YouTubeSignInService getSignInService() {
        return YouTubeSignInService.instance();
    }

    @NonNull
    private static ActionsService getActionsService() {
        return ActionsServiceWrapper.instance();
    }

    @NonNull
    private static SearchService getSearchService() {
        return SearchServiceWrapper.instance();
    }

    @NonNull
    private static SearchService2 getSearchService2() {
        return SearchService2Wrapper.INSTANCE;
    }

    @NonNull
    private static BrowseService getBrowseService() {
        return BrowseService.instance();
    }

    @NonNull
    private static BrowseService2 getBrowseService2() {
        return BrowseService2Wrapper.INSTANCE;
    }

    @NonNull
    private static WatchNextService getWatchNextService() {
        return WatchNextServiceWrapper.INSTANCE;
    }

    @Nullable
    private static MediaServiceData getMediaServiceData() {
        return MediaServiceData.instance();
    }
}
