package com.liskovsoft.mediaserviceinterfaces.data;

import android.media.Rating;

import java.util.List;

public interface MediaItem {
    int TYPE_UNDEFINED = -1;
    int TYPE_VIDEO = 0;
    int TYPE_MUSIC = 1;
    int TYPE_CHANNEL = 2;
    int TYPE_PLAYLIST = 3;
    // The tabs of a channel's page (see getChannelTab)
    int CHANNEL_TAB_NONE = 0;
    int CHANNEL_TAB_OTHER = 1;
    int CHANNEL_TAB_VIDEOS = 2;
    int CHANNEL_TAB_SHORTS = 3;
    int CHANNEL_TAB_LIVE = 4;
    int CHANNEL_TAB_PODCASTS = 5;
    int CHANNEL_TAB_PLAYLISTS = 6;
    int CHANNEL_TAB_RELEASES = 7;
    int CHANNEL_TAB_COURSES = 8;
    // What the service's Hide content filters found the item to be (see getContentFlags)
    int CONTENT_FLAG_SHORTS = 1;
    int CONTENT_FLAG_LIVE = 1 << 1;
    int CONTENT_FLAG_UPCOMING = 1 << 2;
    int CONTENT_FLAG_WATCHED = 1 << 3;
    int CONTENT_FLAG_MIX = 1 << 4;
    int CONTENT_FLAG_STATION = 1 << 5;

    int getType();
    /**
     * What the service's Hide content filters found the item to be when its row was made, CONTENT_FLAG_* bits: only the ones the
     * filters of that row look at, so the item is hidden by the filters on now exactly as the row would hide it if it were made again
     * (see ContentFilter of youtubeapi). 0 for an item no filter looked at.
     */
    default int getContentFlags() {
        return 0;
    }
    /**
     * The tab of a channel's page the item opens (e.g. <b>"Videos"</b>, <b>"Shorts"</b> at the end of the page), one of CHANNEL_TAB_*: a
     * tile with the icon of the tab and no image. Found by the style of the tile and the name of its icon, which aren't translated.<br/>
     * CHANNEL_TAB_OTHER for a tab with another icon, CHANNEL_TAB_NONE for any other item.
     */
    default int getChannelTab() {
        return CHANNEL_TAB_NONE;
    }

    // Music/Video props
    boolean isLive();
    boolean isUpcoming();
    boolean isShorts();
    /**
     * A short that comes without its date: the second title has the channel or the views only (e.g. a shelf of shorts)
     */
    boolean isDateMissing();
    /**
     * Its thumbnail is taller than it's wide, as the ones of shorts are (e.g. 405x720). False when its size isn't known.
     */
    default boolean hasPortraitThumbnail() {
        return false;
    }
    int getPercentWatched();
    int getStartTimeSeconds();
    String getAuthor();
    String getFeedbackToken();
    String getFeedbackToken2();
    FeedbackEndpoint getFeedbackEndpoint();

    // Playlist props
    String getPlaylistId();
    int getPlaylistIndex();
    
    String getParams(); // Replacement for playlist id in channel section (use with caution: such list can't be updated)
    String getReloadPageKey(); // Replacement for playlist id in channel section

    // Channel props
    boolean hasNewContent();

    // Generic props
    int getId();
    String getTitle();
    /**
     * Additional video info such as user, published etc.
     */
    CharSequence getSecondTitle();
    /**
     * The channel the second title starts with (e.g. <b>"8K Gamer"</b> of "8K Gamer • 2.3K views • 2 weeks ago"), found by its place on the
     * card, not by its text: a name that starts with a number reads like a count.<br/>
     * Null when the second title doesn't start with one (e.g. "4.1K views • 40 minutes ago" on the channel's own tab) or it isn't known.
     */
    default String getSecondTitleChannel() {
        return null;
    }
    String getVideoId();
    /**
     * Mime content type.<br/>
     * Example: <b>"video/mp4"</b>
     */
    String getContentType();
    /**
     * Video duration in millis.<br/>
     */
    long getDurationMs();
    String getBadgeText();
    String getProductionDate();
    long getPublishedDate();
    String getCardImageUrl();
    String getBackgroundImageUrl();
    int getWidth();
    int getHeight();
    String getChannelId();
    /**
     * Channel handle with the leading "@".<br/>
     * Example: <b>"@handle"</b>
     */
    String getChannelHandle();
    String getVideoPreviewUrl();
    /**
     * Num of audio channels.<br/>
     * Example: <b>"2.0"</b>
     */
    String getAudioChannelConfig();
    /**
     * Price in local currency.<br/>
     * Example: <b>"$19.99"</b>
     */
    String getPurchasePrice();
    String getRentalPrice();
    /**
     * Video rating max points.<br/>
     * Example: {@link Rating#RATING_5_STARS}
     */
    int getRatingStyle();
    /**
     * Video rating score.<br/>
     * Example: <b>4.05f</b>
     */
    double getRatingScore();
    boolean isMovie();
    /**
     * A show (podcast): a playlist of episodes that opens as a show page (e.g. the cards of Recommended shows).<br/>
     * Found by markers that aren't translated, unlike its badge (e.g. <b>"434 episodes"</b>).
     */
    boolean isShow();
    /**
     * A video only the channel's members watch, now (<b>"Members only"</b>) or before everyone else (<b>"Members first"</b>): the label of
     * its badge, as YouTube shows it, in the language asked for. Found by the badge's style, which isn't translated.<br/>
     * Empty when the badge has no label, null for any other video.
     */
    default String getMembersLabel() {
        return null;
    }
    /**
     * The labels of the badges before the video's info, in their order, as YouTube shows them (e.g. <b>"New"</b>, <b>"4K"</b>,
     * <b>"CC"</b>): its grey ones. Not the members' badge (see {@link #getMembersLabel()}). Null or empty without one.
     */
    default List<String> getDescBadges() {
        return null;
    }
    boolean hasUploads();
    String getClickTrackingParams();
    String getSearchQuery();
}
