package com.liskovsoft.mediaserviceinterfaces;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;

public interface ServiceManager {
    /**
     * Of a video's formats (see #pickStreamType): its formats have no URLs, or SABR's URL besides, and it's played over SABR
     */
    int STREAM_TYPE_SABR = 1;
    /**
     * Of a video's formats: they have URLs, and it's played over DASH
     */
    int STREAM_TYPE_DASH = 2;

    SignInService getSignInService();
    RemoteControlService getRemoteControlService();
    ContentService getContentService();
    MediaItemService getMediaItemService();
    LiveChatService getLiveChatService();
    CommentsService getCommentsService();
    NotificationsService getNotificationsService();
    ChannelGroupService getChannelGroupService();
    void invalidateCache();
    /**
     * The formats kept are dropped: the next fetch of a video asks for them again (e.g. a reload that would get the same URLs)
     */
    void invalidateFormatCache();
    /**
     * Why the next fetch of the video's formats is made (e.g. "load", "streams refresh"): told by that fetch to another that waits for
     * it. Nothing by default.
     */
    default void setFormatFetchTrigger(String videoId, String trigger) {
    }
    void refreshCacheIfNeeded();
    /**
     * In the background: gets ready what the first video's formats wait for (e.g. while the user browses). With one running already,
     * only the video's subtitle languages are checked.
     *
     * @param videoId of a video that likely has subtitles (e.g. the first one shown), null when there's none
     */
    void warmUpPlayback(String videoId);
    /**
     * The next video's formats would wait for a poToken being made (e.g. the one in use expired). That's slow, and mostly on the main
     * thread.
     */
    boolean isPoTokenToMake();
    /**
     * The poToken is made, and valid: formats fetched now have it, without waiting for one. False when the next client sends none.
     */
    default boolean isPoTokenReady() {
        return false;
    }

    /**
     * The last one wasn't tried, the app being in the background: it can be made at once with the app in front again
     */
    default boolean isPoTokenRefusedInBackground() {
        return false;
    }
    /**
     * The poToken in use expires soon, or BotGuard's cooldown is up: it's made again in the background now, as after a fetch, not by the
     * next video's fetch (e.g. as the app comes back after hours). Not while a video starts: then once it ends.
     */
    void refreshPoTokenIfDue();
    /**
     * A poToken make that couldn't connect since this was last asked, e.g. "TLS failed (www.google.com)": BotGuard's requests go to
     * www.youtube.com and www.google.com, and a network may block one. It isn't made again for a while, the fetches not waiting for a
     * make that fails the same way. Null for none.
     */
    String takePoTokenNetworkFailure();
    /**
     * The TV poToken's make can't connect (e.g. BotGuard's server refused the connection, its TLS failed), or the server answered it with
     * an error (e.g. HTTP 429) and none is made for a while: made again now, it would fail the same way
     */
    boolean isPoTokenMakeUnreachable();
    /**
     * How long ago the poToken was made, in ms: -1 when that isn't known (e.g. a web client's, or not the TV's last one)
     */
    default long getPoTokenAgeMs(String poToken) {
        return -1;
    }
    /**
     * The player's data is due its refresh, or past it (e.g. the app browsed for long without a video): the next video may load a new
     * player, which is slow on a slow device. A warm-up refreshes it (see #warmUpPlayback).
     */
    boolean isPlayerDataToRefresh();
    /**
     * A video start begins (true) or ends, in any outcome (false): while one runs, a poToken refresh that falls due waits for its end,
     * as it runs on the main thread mostly. Called on any thread. A start told as running for a minute is taken as ended.
     */
    void setStartInProgress(boolean inProgress);
    /**
     * The video whose start may go without a poToken that takes a while to make: it starts near its beginning, the part the server gives
     * without one, and isn't live as far as the app knows. Told before its formats are fetched. Any other video's fetch waits for it.
     *
     * @param videoId null for none
     */
    default void setStartWithoutPoToken(String videoId) {
    }
    void switchNextClient();
    /**
     * As #switchNextClient, telling what it did: the client's poToken may be made again instead, the client staying
     *
     * @return the client tried next when that's another one, e.g. WEB; null when it stays the one before, its poToken reset
     */
    String switchNextClientOrPoToken();
    void switchNextClientNow();
    /**
     * The client's SABR stream held back the media pending its poToken's attestation, past its grace period (the attestation wall): it's
     * asked after the order's others for a while, in this run and the ones after it
     *
     * @param clientName one of the order's, e.g. WEB: another changes nothing
     */
    void onAttestationWall(String clientName);
    /**
     * The client's server refused the video's media (e.g. HTTP 403): its fetches ask it after the order's others for a while
     *
     * @param clientName one of the order's, e.g. VISIONOS: another changes nothing
     * @param isPlainFile it was the client's plain file (see #setPlainFilePlayed): asked last for every video played from one
     */
    default void onMediaRefused(String videoId, String clientName, boolean isPlainFile) {
    }
    /**
     * The videos are played from their plain files, not DASH, HLS or SABR, where a client has one
     */
    default void setPlainFilePlayed(boolean isPlayed) {
    }
    /**
     * The video about to be opened is a live stream, as its card says, null for one that isn't: with DASH preferred for live streams,
     * the clients that have it are asked for its formats first
     */
    default void setLiveVideo(String videoId) {
    }
    /**
     * The formats fetched ahead for the video (see MediaItemService#prefetchFormatInfoObserve), still kept for its start: nothing is
     * fetched, null for none
     */
    default MediaItemFormatInfo getPrefetchedFormatInfo(String videoId) {
        return null;
    }
    /**
     * The formats kept (e.g. the next video's, fetched ahead) that the client gave more than a while ago are dropped: it refused media
     * since, or before with none played since
     */
    default void dropOldFormats(String clientName) {
    }
    /**
     * The client asked for a sign-in, not for the viewer's age, of a video another client then played, lately: YouTube's bot check
     * refuses the session on it, and the fetches ask it after the others for a while
     *
     * @param clientName one of the order's, e.g. VISIONOS: false for another
     */
    boolean isClientAtBotCheck(String clientName);
    /**
     * The clients at the bot check now (see #isClientAtBotCheck), and since when, e.g. "TV, TV_SAMSUNG at the bot check 3 min ago": why
     * the run's fetches go to another client than the order's first. Null for none.
     */
    String describeClientsAtBotCheck();
    void resetClient();
    /**
     * The video's formats are fetched again, asked of the client first and of the order's others after it (e.g. a client picked in the
     * player). For that video only, till another one is picked, it's cleared (see #clearPickedClient), or the client is switched past it
     * (see #switchNextClient).
     *
     * @param clientName one of the order's, e.g. WEB: another changes nothing
     */
    void pickClient(String videoId, String clientName);
    /**
     * The videos are asked of the order's clients again (see #pickClient)
     */
    void clearPickedClient();
    /**
     * The video's formats are fetched again for the stream type (e.g. picked in the player): an answer with no formats of that type is
     * passed over for the next client's, and played only when no client has them. For that video only, till another type is picked,
     * it's cleared (see #clearPickedStreamType), or the client is switched past the one that gave them (see #switchNextClient).
     *
     * @param streamType {@link #STREAM_TYPE_SABR} or {@link #STREAM_TYPE_DASH}: another changes nothing
     */
    void pickStreamType(String videoId, int streamType);
    /**
     * The videos are asked for any stream type again (see #pickStreamType)
     */
    void clearPickedStreamType();
    void switchNextSubsFormat();
    void reloadPlayerResponse(String videoId, String reloadPlaybackToken);
    /**
     * The next fetch of the video's formats is for the streams playing, to be swapped for new ones: asked first of the client they came
     * from, as another client's can't be. The others are asked when it refuses.
     *
     * @param clientName of the streams playing, null for not known: nothing changes
     */
    default void refreshWithClient(String videoId, String clientName) {
    }
    /**
     * The SABR server rejected the poToken the video streamed with (attestation required): the next player request for the video
     * goes without it when the client can
     *
     * @param clientName of the video's formats, e.g. TV
     * @return false when the client can't go on without its poToken: another client is needed
     */
    boolean rejectPoToken(String clientName);
    /**
     * Off (e.g. Child mode): the videos are fetched without the account, so the ones only a signed in adult may watch (18+) aren't played.
     * On by default. Called before each video's formats are fetched.
     */
    void allowRestrictedVideos(boolean allow);
}
