package com.liskovsoft.mediaserviceinterfaces;

import com.liskovsoft.mediaserviceinterfaces.data.AiSListData;
import com.liskovsoft.mediaserviceinterfaces.data.AiSListReport;
import com.liskovsoft.mediaserviceinterfaces.data.DeArrowData;
import com.liskovsoft.mediaserviceinterfaces.data.DislikeData;
import com.liskovsoft.mediaserviceinterfaces.data.EndScreenItem;
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackEndpoint;
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackReasons;
import com.liskovsoft.mediaserviceinterfaces.data.InfoCardItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.mediaserviceinterfaces.data.SponsorSegment;
import com.liskovsoft.mediaserviceinterfaces.data.VideoCategory;
import com.liskovsoft.mediaserviceinterfaces.data.VideoChannel;
import com.liskovsoft.mediaserviceinterfaces.data.PlaylistInfo;
import io.reactivex.Observable;

import java.util.List;
import java.util.Map;
import java.util.Set;

public interface MediaItemService {
    int PLAYLIST_ORDER_ADDED_DATE_NEWER_FIRST = 1;
    int PLAYLIST_ORDER_ADDED_DATE_OLDER_FIRST = 2;
    int PLAYLIST_ORDER_POPULARITY = 3;
    int PLAYLIST_ORDER_PUBLISHED_DATE_NEWER_FIRST = 4;
    int PLAYLIST_ORDER_PUBLISHED_DATE_OLDER_FIRST = 5;

    // Blocking interfaces
    MediaItemFormatInfo getFormatInfo(MediaItem item);
    MediaItemFormatInfo getFormatInfo(String videoId);
    MediaItemFormatInfo getFormatInfo(String videoId, String clickTrackingParams);
    /**
     * The video's formats when they're cached or fetched ahead already (e.g. its card was focused), without a request: null otherwise
     */
    default MediaItemFormatInfo peekFormatInfo(String videoId) {
        return null;
    }
    MediaItemStoryboard getStoryboard(MediaItem item);
    MediaItemStoryboard getStoryboard(String videoId);
    MediaItemMetadata getMetadata(MediaItem item);
    MediaItemMetadata getMetadata(String videoId);
    MediaItemMetadata getMetadata(String videoId, String playlistId, int playlistIndex, String playlistParams);
    //MediaGroup continueGroup(MediaGroup mediaGroup);
    void updateHistoryPosition(MediaItem item, float positionSec);
    void updateHistoryPosition(String videoId, float positionSec);
    void setLike(MediaItem item);
    void removeLike(MediaItem item);
    void setDislike(MediaItem item);
    void removeDislike(MediaItem item);
    void subscribe(MediaItem item);
    void subscribe(String channelId);
    void unsubscribe(MediaItem item);
    void unsubscribe(String channelId);
    void markAsNotInterested(String feedbackToken);
    /**
     * Removes the videos from History by their feedback tokens (see MediaItem#getFeedbackToken)
     * @return the tokens of the videos removed: YouTube may not take them all. Throws when the request failed and none was.
     */
    List<String> removeFromHistory(List<String> feedbackTokens);
    FeedbackReasons getFeedbackReasons(String feedbackToken);
    List<String> getFeedbackTokens(FeedbackEndpoint endpoint);
    /**
     * The feedback of the video as on a Home tile, for the videos that come without it
     */
    FeedbackEndpoint getHomeFeedbackEndpoint(String videoId);
    List<PlaylistInfo> getPlaylistsInfo(String videoId);
    void removeFromPlaylist(String playlistId, String videoId);
    /**
     * Removes the watched videos from Watch later, the ones YouTube picks: every one with any of it watched
     */
    void removeWatchedFromWatchLater();
    void renamePlaylist(String playlistId, String newName);
    void setPlaylistOrder(String playlistId, int playlistOrder);
    void removePlaylist(String playlistId);
    List<SponsorSegment> getSponsorSegments(String videoId);
    List<SponsorSegment> getSponsorSegments(String videoId, Set<String> categories);

    // RxJava interfaces
    Observable<MediaItemFormatInfo> getFormatInfoObserve(MediaItem item);
    Observable<MediaItemFormatInfo> getFormatInfoObserve(String videoId);
    Observable<MediaItemFormatInfo> getFormatInfoObserve(String videoId, String clickTrackingParams);
    /**
     * The formats of the video that plays next (e.g. by autoplay), fetched while another one plays: getting them then needs no
     * request. The ones of the video playing stay cached. Disposing it may cancel its request: a client that failed that way would be
     * thought to fail.
     */
    Observable<Void> prefetchFormatInfoObserve(String videoId);
    /**
     * As prefetchFormatInfoObserve, for a card the focus rests on: its start, if it comes, waits for it named as such
     */
    Observable<Void> prefetchFocusedFormatInfoObserve(String videoId);
    Observable<MediaItemStoryboard> getStoryboardObserve(MediaItem item);
    Observable<MediaItemStoryboard> getStoryboardObserve(String videoId);
    Observable<MediaItemMetadata> getMetadataObserve(MediaItem item);
    Observable<MediaItemMetadata> getMetadataObserve(String videoId);
    Observable<MediaItemMetadata> getMetadataObserve(String videoId, String playlistId, int playlistIndex, String playlistParams);
    /**
     * As {@link #getMetadataObserve(String, String, int, String)}, sent with the click tracking params of the tile tapped to open the
     * video ({@link MediaItem#getClickTrackingParams()}), as YouTube's own app sends them
     */
    default Observable<MediaItemMetadata> getMetadataObserve(String videoId, String playlistId, int playlistIndex, String playlistParams,
                                                             String clickTrackingParams) {
        return getMetadataObserve(videoId, playlistId, playlistIndex, playlistParams);
    }
    //Observable<MediaGroup> continueGroupObserve(MediaGroup mediaGroup);
    Observable<Void> updateHistoryPositionObserve(MediaItem item, float positionSec);
    Observable<Void> updateHistoryPositionObserve(String videoId, float positionSec);
    Observable<Void> subscribeObserve(MediaItem item);
    Observable<Void> subscribeObserve(String channelId);
    Observable<Void> unsubscribeObserve(MediaItem item);
    Observable<Void> unsubscribeObserve(String channelId);
    Observable<Void> markAsNotInterestedObserve(String feedbackToken);
    Observable<List<String>> removeFromHistoryObserve(List<String> feedbackTokens);
    Observable<FeedbackReasons> getFeedbackReasonsObserve(String feedbackToken);
    Observable<List<String>> getFeedbackTokensObserve(FeedbackEndpoint endpoint);
    Observable<Void> setLikeObserve(MediaItem item);
    Observable<Void> removeLikeObserve(MediaItem item);
    Observable<Void> setDislikeObserve(MediaItem item);
    Observable<Void> removeDislikeObserve(MediaItem item);
    Observable<List<PlaylistInfo>> getPlaylistsInfoObserve(String videoId);
    Observable<Void> addToPlaylistObserve(String playlistId, String videoId);
    Observable<Void> addToPlaylistObserve(String playlistId, MediaItem item);
    Observable<Void> removeFromPlaylistObserve(String playlistId, String videoId);
    Observable<Void> removeWatchedFromWatchLaterObserve();
    Observable<Void> renamePlaylistObserve(String playlistId, String newName);
    Observable<Void> setPlaylistOrderObserve(String playlistId, int playlistOrder);
    Observable<Void> savePlaylistObserve(String playlistId);
    Observable<Void> savePlaylistObserve(MediaItem item);
    Observable<Void> removePlaylistObserve(String playlistId);
    Observable<Void> createPlaylistObserve(String playlistName, String videoId);
    Observable<Void> createPlaylistObserve(String playlistName, MediaItem item);
    /**
     * The end screen of a video whose format info doesn't tell it (see MediaItemFormatInfo#getEndScreen), asked of a client that sends
     * it. Empty when the video has none.
     */
    Observable<List<EndScreenItem>> getEndScreenObserve(String videoId);
    /**
     * The seek previews of the video with the largest frames there are, asked of the web client: most others list small ones only (see
     * getStoryboardObserve). Fails when that client has none either, or when that isn't known (e.g. its request failed).
     */
    Observable<MediaItemStoryboard> getLargeStoryboardObserve(String videoId);
    /**
     * The subtitles of a video whose format info had none at all (see MediaItemFormatInfo#getSubtitles), asked of another client:
     * TV's answer leaves them out for some videos (e.g. ones with styled captions). Empty when that client has none either. Fails
     * when that isn't known (its request failed, or its answer was unplayable).
     */
    Observable<List<MediaSubtitle>> getSubtitlesObserve(String videoId);
    /**
     * The formats of a video with their direct URLs, whose format info has none of them (SABR formats only, see
     * MediaItemFormatInfo#containsSabrFormats), asked of another client: for the edge of the video to cache it, and
     * for what it cached to be read. Empty when that client has none either. Fails when that isn't known (its request failed, or its
     * answer was unplayable).
     */
    Observable<List<MediaFormat>> getDirectFormatsObserve(String videoId);
    /**
     * The cards the creator put partway through the video (see InfoCardItem), in no particular order. Empty when it has none.
     */
    Observable<List<InfoCardItem>> getInfoCardsObserve(String videoId);
    Observable<List<SponsorSegment>> getSponsorSegmentsObserve(String videoId);
    Observable<List<SponsorSegment>> getSponsorSegmentsObserve(String videoId, Set<String> categories);
    Observable<DeArrowData> getDeArrowDataObserve(String videoId);
    Observable<DeArrowData> getDeArrowDataObserve(List<String> videoIds);
    Observable<AiSListData> getAiSListDataObserve();
    /**
     * Sends the channel to AiSList's review as one that publishes AI-generated content.
     * @param channelHandle the handle with the leading "@"
     * @param videoUrl a video of the channel, the evidence
     * @param username who the report is credited to, e.g. "Anonymous"
     */
    Observable<AiSListReport> reportAiSListChannelObserve(String channelHandle, String videoUrl, String username);
    /**
     * The channel handles (e.g. "@handle") of the video's owners -> their channel ids (or null), the uploader first.
     * A collaboration has one per channel. An error when none is found.
     */
    Observable<Map<String, String>> getChannelHandlesObserve(String videoId);
    /**
     * Video id -> the channel that uploaded the video, with its handle, from the user's Data API key only
     * (the uploader alone, not each channel of a collaboration).<br/>
     * Empty without a usable key. Videos whose channel has no handle, or whose lookup failed, are left out.
     */
    Observable<Map<String, VideoChannel>> getVideoChannelsObserve(List<String> videoIds);
    /**
     * Video id -> the category of the video and, with the user's Data API key, its topics.<br/>
     * Videos whose lookup failed are left out.
     */
    Observable<Map<String, VideoCategory>> getVideoCategoriesObserve(List<String> videoIds);
    /**
     * Video id -> the category and the topics of the video, from the user's Data API key only.<br/>
     * Empty without a usable key. Videos whose lookup failed are left out.
     */
    Observable<Map<String, VideoCategory>> getVideoTopicsObserve(List<String> videoIds);
    /**
     * Video id -> the time the video was published (ms), 0 when it has none (e.g. private).<br/>
     * From the user's Data API key, or the player without one. Videos whose lookup failed are left out.
     */
    Observable<Map<String, Long>> getPublishedDatesObserve(List<String> videoIds);
    /**
     * Video id -> the video is a live stream that ended (a premiere isn't one). From the player, a request per video.
     * Live and upcoming videos are left out, like the ones the response doesn't tell (e.g. removed) or whose lookup failed.
     */
    Observable<Map<String, Boolean>> getStreamedObserve(List<String> videoIds);
    /**
     * Video id -> YouTube labels the video as made with AI (see MediaItemMetadata#isAiLabelled). No feed tells it, so it's a request
     * per video, sent without the account.<br/>
     * Videos whose lookup failed, or whose response doesn't tell, are left out.
     */
    Observable<Map<String, Boolean>> getAiLabelsObserve(List<String> videoIds);
    /**
     * Tries the user's Data API key with one request.
     * @return why the key doesn't work, empty when it works
     */
    Observable<String> checkDataApiKeyObserve(String key);
    Observable<DislikeData> getDislikeDataObserve(String videoId);
    /**
     * The video's title as its channel wrote it, not translated: one request, two for the few videos YouTube refuses the first of or
     * gives no title in it (e.g. an upcoming one).<br/>
     * Fails when it has none (e.g. a private video), with the reason.
     */
    Observable<String> getUnlocalizedTitleObserve(String videoId);
    /**
     * The name of the channel that uploaded the video, asked without the account: one request. Of a collaboration it's the uploader's
     * alone (e.g. "LEGO" for the card of "LEGO and Marvel HQ").<br/>
     * Fails when YouTube doesn't tell it (e.g. a private video, and a few public ones), with the reason: "HTTP 401 (www.youtube.com)",
     * or "HTTP 403 automated queries (www.youtube.com)" when it refuses the network rather than the video.
     */
    Observable<String> getUploaderNameObserve(String videoId);
}
