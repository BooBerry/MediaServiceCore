package com.liskovsoft.mediaserviceinterfaces.data;

import java.util.Collections;
import java.util.List;

public interface MediaItemMetadata {
    int LIKE_STATUS_INDIFFERENT = 0;
    int LIKE_STATUS_LIKE = 1;
    int LIKE_STATUS_DISLIKE = 2;
    String getTitle();
    CharSequence getSecondTitle();
    String getDescription();
    String getAuthor();
    String getAuthorImageUrl();
    String getViewCount();
    String getLikeCount();
    String getSubscriberCount();
    String getPublishedDate();
    String getVideoId();
    MediaItem getNextVideo();
    MediaItem getShuffleVideo();
    boolean isSubscribed();
    boolean isLive();
    String getLiveChatKey();
    String getCommentsKey();
    boolean isUpcoming();
    String getChannelId();
    String getParams();
    int getPercentWatched();
    int getLikeStatus();
    List<MediaGroup> getSuggestions();
    PlaylistInfo getPlaylistInfo();
    List<ChapterItem> getChapters();
    List<NotificationState> getNotificationStates();
    long getDurationMs();
    String getBadgeText();
    /**
     * The video only the channel's members watch, now or before everyone else: the label of its badge (see MediaItem#getMembersLabel).
     * Empty when the badge has no label, null for any other video.
     */
    default String getMembersLabel() {
        return null;
    }
    /**
     * The channels of a collaboration, in the order of the byline: the uploader's first (see getChannelId).
     * Empty for the video of one channel.
     */
    default List<Collaborator> getCollaborators() {
        return Collections.emptyList();
    }
    /**
     * The number of comments, as YouTube words it in the language of the app ("212", "1.1K").
     * Null when YouTube doesn't tell it, e.g. comments turned off or a live stream.
     */
    default String getCommentCount() {
        return null;
    }
    /**
     * YouTube labels the video as made with AI: its uploader disclosed altered or synthetic content, or YouTube found it.
     * Tells of the video the metadata is of, not of its suggestions.
     */
    default boolean isAiLabelled() {
        return false;
    }
    /**
     * What YouTube says of a video it labels as made with AI, in the language of the app (e.g. "Made with AI", or the shorter "AI").
     * Null when the video isn't labelled.
     */
    default String getAiLabelNotice() {
        return null;
    }
    /**
     * "How this was made" of the description, in the language of the app, a line each: the title of the section, what was done
     * (e.g. "Made with AI", "Auto-dubbed") and what that means. Null when the description has no such section.
     */
    default String getHowThisWasMade() {
        return null;
    }
    /**
     * YouTube's "Most replayed" graph of the video. Null when it has none (e.g. a video with few views, a live stream).
     */
    default Heatmap getHeatmap() {
        return null;
    }
    /**
     * YouTube made the chapters by itself, not the video's creator (see getChapters). False when it doesn't tell whose they are.
     */
    default boolean isAutoChapters() {
        return false;
    }
}
