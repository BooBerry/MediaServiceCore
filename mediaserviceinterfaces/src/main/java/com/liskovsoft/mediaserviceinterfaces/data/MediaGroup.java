package com.liskovsoft.mediaserviceinterfaces.data;

import androidx.annotation.Nullable;

import java.util.List;

public interface MediaGroup {
    int TYPE_UNDEFINED = -1;
    int TYPE_HOME = 0;
    int TYPE_SEARCH = 1;
    int TYPE_RECOMMENDED = 2;
    int TYPE_HISTORY = 3;
    int TYPE_SUBSCRIPTIONS = 4;
    int TYPE_MUSIC = 5;
    int TYPE_NEWS = 6;
    int TYPE_GAMING = 7;
    int TYPE_USER_PLAYLISTS = 8;
    int TYPE_SUGGESTIONS = 9;
    int TYPE_CHANNEL = 10;
    int TYPE_SETTINGS = 11;
    int TYPE_CHANNEL_UPLOADS = 12;
    int TYPE_KIDS_HOME = 13;
    // 14 was Trending, which YouTube removed. Not reused: the sidebar of an older version keeps it.
    int TYPE_SHORTS = 15;
    int TYPE_NOTIFICATIONS = 16;
    int TYPE_SPORTS = 17;
    int TYPE_MOVIES = 18;
    int TYPE_LIVE = 19;
    int TYPE_MY_VIDEOS = 20;
    int TYPE_PLAYBACK_QUEUE = 21;
    int TYPE_BLOCKED_CHANNELS = 22;
    int TYPE_BLOCKED_AI_CHANNELS = 23;
    int TYPE_WATCH_LATER = 24;
    // The videos hidden with the app's Hide, kept on the device (Electric Eel's Unhide section). Not YouTube's.
    int TYPE_HIDDEN_VIDEOS = 25;
    int TOPIC_NONE = 0;
    int TOPIC_MUSIC = 1;
    int TOPIC_GAMING = 2;
    int TOPIC_SPORTS = 3;
    int TOPIC_NEWS = 4;
    int ROW_KIND_NONE = 0;
    int ROW_KIND_RECOMMENDED = 1;
    int ROW_KIND_RECENTLY_UPLOADED = 2;
    int ROW_KIND_CONTINUE_WATCHING = 3;
    int ROW_KIND_WATCH_LATER = 4;
    int ROW_KIND_SHOWS = 5;
    int ROW_KIND_TOP_CHANNELS = 6;
    int ROW_KIND_SEARCH_TOPICS = 7;
    int ROW_KIND_SHORTS = 8;
    int getType();
    @Nullable
    List<MediaItem> getMediaItems();
    /**
     * Every item of the row in its order: the ones of getMediaItems() and the ones the service's Hide content filters left out of
     * them (see MediaItem.getContentFlags), so a change of the filters can show them without loading the row again.<br/>
     * Null when the filters left none out: getMediaItems() is all of it then.
     */
    @Nullable
    default List<MediaItem> getAllMediaItems() {
        return null;
    }
    String getTitle();
    // Below settings for Channel section group
    String getChannelId();
    String getParams();
    String getReloadPageKey();
    String getNextPageKey();
    String getChannelUrl();
    boolean isEmpty();
    /**
     * What the whole row is about when the service marks it (e.g. a Home music shelf), one of TOPIC_*
     */
    int getTopic();
    /**
     * Every item of the row is a channel shown as its avatar (e.g. <b>"Top channels you watch"</b> of Home).
     * Not a row of games (e.g. <b>"Top live games"</b>), though a game is a channel too.<br/>
     * Found by its items, unlike its title, which is translated.
     */
    boolean isChannelRow();
    /**
     * Every item of the row is a topic that opens a search (e.g. <b>"Explore more topics"</b> of Home).<br/>
     * Found by its items, unlike its title, which is translated.
     */
    boolean isSearchTopicRow();
    /**
     * Which of the rows the service shows on every load the row is (e.g. <b>"Recently uploaded"</b> of Home), one of ROW_KIND_*,
     * or ROW_KIND_NONE (e.g. a row about a topic).<br/>
     * Found by its items, unlike its title, which is translated.
     */
    int getRowKind();
    /**
     * The videos the service left out of the row before its items (e.g. the watched ones of <b>"Hide watched videos from Home"</b>).
     * Not the cards without a video.<br/>
     * A row left with cards only (e.g. <b>"More music"</b> of <b>"Listen again"</b>) has lost its videos.
     */
    int getFilteredVideoCount();
    /**
     * The art of the channel behind its page, whole (16:9, not the strip of the website), on the rows of a channel's page.<br/>
     * Null on any other row, or when the channel has none.
     */
    default String getChannelBannerUrl() {
        return null;
    }
    /**
     * Whether the account is subscribed to the channel, on the rows of a channel's page (signed out: the channels kept on the
     * device).<br/>
     * Null on any other row, or when it isn't known.
     */
    default Boolean isChannelSubscribed() {
        return null;
    }
    /**
     * The header of the channel's page (its avatar, handle, description), on the rows of a channel's page.<br/>
     * Null on any other row, or when the page has none.
     */
    default ChannelHeader getChannelHeader() {
        return null;
    }
    /**
     * How long the rows stay fresh from when they were loaded, as YouTube says with its answer (e.g. 20 min for Home): YouTube's apps
     * load them again when they're shown after that.<br/>
     * 0 when YouTube doesn't say.
     */
    default long getMaxAgeMs() {
        return 0;
    }
}
