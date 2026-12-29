package com.liskovsoft.mediaserviceinterfaces;

import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import io.reactivex.Observable;

import java.util.List;

public interface ContentService {
    List<MediaGroup> getSearch(String searchText);
    List<MediaGroup> getSearch(String searchText, int options);
    List<String> getSearchTags(String searchText);
    MediaGroup getSubscriptions();
    /**
     * The newest videos and live streams of the channels, newest first (e.g. of a channel group)
     */
    MediaGroup getChannelFeed(String... channelIds);
    /**
     * NOTE: recommended is a part of Home
     */
    MediaGroup getRecommended();
    MediaGroup getHistory();
    /**
     * The rows of History on this thread, like My videos: its videos, then its shorts (row kind MediaGroup.ROW_KIND_SHORTS),
     * each continued with its own kind. A row with no video is left out.
     */
    List<MediaGroup> getHistoryRows();
    /**
     * The videos of History without its shorts, as a grid: its row of videos (see getHistoryRows) on its own, each page without the shorts
     */
    MediaGroup getHistoryVideos();
    /**
     * The signed-in account's Watch later as a grid (MediaGroup.TYPE_WATCH_LATER), unfiltered
     */
    MediaGroup getWatchLater();
    /**
     * The first page of a playlist as YouTube lists it, unfiltered, or of one kept on the device
     * @param playlistId the playlist's id, not "VL" + it
     * @return empty when the playlist has no videos, null when it can't be read
     */
    MediaGroup getPlaylist(String playlistId);
    List<MediaGroup> getHome();
    /**
     * The rows of My videos on this thread: the videos, then the shorts (see getMyVideosObserve)
     */
    List<MediaGroup> getMyVideos();
    MediaGroup getSubscribedChannels();
    MediaGroup getSubscribedChannelsByNewContent();
    MediaGroup getSubscribedChannelsByName();
    /**
     * The subscribed channels, the most relevant first, as YouTube's apps list them sorted Most relevant
     */
    MediaGroup getSubscribedChannelsByRelevance();
    /**
     * The subscribed channels by name, each with its channel id (see {@link #getSubscribedChannelsByName})
     */
    MediaGroup getSubscribedChannelsWithIds();
    MediaGroup getGroup(MediaItem mediaItem);
    MediaGroup getChannelSearch(String channelId, String query);
    /**
     * NOTE: returns unnamed group
     */
    MediaGroup getGroup(String reloadPageKey);
    MediaGroup continueGroup(MediaGroup mediaGroup);
    void enableHistory(boolean enable);
    void clearHistory();
    void clearSearchHistory();
    void removeSearchTag(String tag);

    // RxJava interfaces
    Observable<List<MediaGroup>> getSearchObserve(String searchText);
    Observable<List<MediaGroup>> getSearchObserve(String searchText, int options);
    Observable<List<String>> getSearchTagsObserve(String searchText);
    /**
     * The names of the channels a signed-out channel search finds (the first page). Kept out of every search history.
     */
    Observable<List<String>> getChannelNamesObserve(String query);
    /**
     * The channels a signed-out channel search for the name finds (the first page), each with its name, id and avatar. Kept out of
     * every search history.
     */
    Observable<List<MediaItem>> getChannelsByNameObserve(String name);
    Observable<MediaGroup> getSubscriptionsObserve();
    /**
     * The newest shorts of the subscribed channels in one grid, newest first (the Videos/Shorts toggle of Subscriptions): YouTube's
     * Subscriptions has only its 15 latest shorts. Each channel's latest page of its shorts, the channels with new videos first, as
     * many of them as {@link #getChannelFeedShortsObserve} reads. The ones kept on the device when signed out.<br/>
     * Kept in memory for 10 minutes for the account, as they take long to read: till then, the ones read before, unless a channel
     * was subscribed to or unsubscribed from in the app, or {@link #clearSubscriptionsShorts} was called.
     */
    Observable<MediaGroup> getSubscriptionsShortsObserve();
    /**
     * The shorts of the Subscriptions are read again next time, not the ones kept (see {@link #getSubscriptionsShortsObserve}),
     * e.g. Subscriptions is refreshed
     */
    void clearSubscriptionsShorts();
    /**
     * When the app last changed something YouTube recommends from, in System.currentTimeMillis: a watch, a like or dislike, a
     * subscription, a feedback (e.g. Not interested), the history cleared. Home loaded before it is out of date, as YouTube's apps
     * load it again then.<br/>
     * 0 when none was made since the app started.
     */
    default long getLastChangeTimeMs() {
        return 0;
    }
    /**
     * See {@link #getChannelFeed(String...)}
     */
    Observable<MediaGroup> getChannelFeedObserve(String... channelIds);
    /**
     * The newest shorts of the channels in one grid, newest first, as {@link #getChannelFeedObserve} has their videos (the
     * Videos/Shorts toggle of a channel group)
     */
    Observable<MediaGroup> getChannelFeedShortsObserve(String... channelIds);
    /**
     * The shorts of the channel, newest first, a page at a time (the Videos/Shorts toggle of Channels): its playlist of shorts. A card
     * of the Channels section too, which has no channel id. Empty when the channel has none.
     */
    Observable<MediaGroup> getChannelShortsObserve(MediaItem channel);
    /**
     * NOTE: recommended is a part of Home
     */
    Observable<MediaGroup> getRecommendedObserve();
    Observable<MediaGroup> getHistoryObserve();
    /**
     * The rows of History (see getHistoryRows), emitted together once both are read
     */
    Observable<List<MediaGroup>> getHistoryRowsObserve();
    /**
     * See getHistoryVideos
     */
    Observable<MediaGroup> getHistoryVideosObserve();
    /**
     * The shorts of History, as a grid: its row of shorts (see getHistoryRows) on its own, each page with its shorts only
     */
    Observable<MediaGroup> getHistoryShortsObserve();
    Observable<MediaGroup> getWatchLaterObserve();
    /**
     * The videos of Watch later without its shorts, as a grid, each page without the shorts
     */
    Observable<MediaGroup> getWatchLaterVideosObserve();
    /**
     * The shorts of Watch later, as a grid, each page with its shorts only
     */
    Observable<MediaGroup> getWatchLaterShortsObserve();
    Observable<List<MediaGroup>> getHomeObserve();
    Observable<MediaGroup> getShortsObserve();
    Observable<List<MediaGroup>> getKidsHomeObserve();
    Observable<List<MediaGroup>> getSportsObserve();
    Observable<List<MediaGroup>> getLiveObserve();
    /**
     * The rows of My videos (see getMyVideos), emitted together once both are read
     */
    Observable<List<MediaGroup>> getMyVideosObserve();
    /**
     * The videos of My videos, as a grid: its row of videos (see getMyVideos) on its own
     */
    Observable<MediaGroup> getMyVideosGridObserve();
    /**
     * The shorts of My videos, as a grid: its row of shorts (see getMyVideos) on its own. Nothing when Hide content hides them.
     */
    Observable<MediaGroup> getMyShortsObserve();
    Observable<List<MediaGroup>> getMusicObserve();
    Observable<List<MediaGroup>> getNewsObserve();
    Observable<List<MediaGroup>> getGamingObserve();
    Observable<List<MediaGroup>> getChannelObserve(String channelId);
    Observable<List<MediaGroup>> getChannelObserve(MediaItem item);
    Observable<List<MediaGroup>> getChannelSortingOptionsObserve(String channelId);
    Observable<List<MediaGroup>> getChannelSortingOptionsObserve(MediaItem item);
    Observable<MediaGroup> getChannelSearchObserve(String channelId, String query);
    /**
     * Every video of a playlist, in its order, for a search inside it: YouTube has none, the app matches the videos itself.
     * YouTube's playlist is read page after page, one kept on this device as its cards show it.
     * @param playlistId the playlist's id (not "VL" + it)
     * @return fails, with why and the host, when a page failed: a part of the playlist is never taken for the whole
     */
    Observable<MediaGroup> getPlaylistVideosObserve(String playlistId);
    /**
     * The page of a playlist with the Videos/Shorts toggle (see the app's ChannelUploadsPresenter), with its shorts that nothing marks
     * marked, as YouTube serves them: its pages tell their shorts as the grids of Watch later do
     */
    Observable<MediaGroup> markShortsObserve(MediaGroup group);
    /**
     * The Playlists section as rows, Watch later and Liked videos on top, then by title (see {@link #getPlaylistsObserve})
     */
    Observable<List<MediaGroup>> getPlaylistRowsObserve();
    /**
     * The Playlists section as rows, in the order of {@link #getPlaylistsByLastEditedObserve}
     */
    Observable<List<MediaGroup>> getPlaylistRowsByLastEditedObserve();
    /**
     * The Playlists section: Watch later and Liked videos on top, then by title, so that they don't move around
     */
    Observable<MediaGroup> getPlaylistsObserve();
    /**
     * The Playlists section as YouTube gives it, the latest edited first, but the ones a video was added to in the app first of all:
     * YouTube tells about it only a while after it's saved. Watch later and Liked videos on top.
     */
    Observable<MediaGroup> getPlaylistsByLastEditedObserve();
    /**
     * The ids of every video in the signed-in account's Watch later, unfiltered. An error when a page failed.
     */
    Observable<List<String>> getWatchLaterVideoIdsObserve();
    /**
     * The ids of the channels the selected account is subscribed to. When they can't be read, or signed out,
     * the ones kept on the device. An error when neither is known.
     */
    Observable<List<String>> getSubscribedChannelIdsObserve();
    /**
     * The ids of the channels the signed-in account is a member of, empty for none. An error when they can't be read or signed out.
     */
    Observable<List<String>> getMembershipChannelIdsObserve();
    Observable<MediaGroup> getSubscribedChannelsObserve();
    Observable<MediaGroup> getSubscribedChannelsByNewContentObserve();
    Observable<MediaGroup> getSubscribedChannelsByNameObserve();
    Observable<MediaGroup> getSubscribedChannelsByRelevanceObserve();
    Observable<MediaGroup> getSubscribedChannelsWithIdsObserve();
    Observable<MediaGroup> getGroupObserve(MediaItem mediaItem);
    /**
     * NOTE: returns unnamed group
     */
    Observable<MediaGroup> getGroupObserve(String reloadPageKey);
    Observable<MediaGroup> continueGroupObserve(MediaGroup mediaGroup);
}
