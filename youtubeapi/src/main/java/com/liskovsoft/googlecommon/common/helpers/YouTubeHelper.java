package com.liskovsoft.googlecommon.common.helpers;

import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.sharedutils.querystringparser.UrlQueryString;
import com.liskovsoft.sharedutils.querystringparser.UrlQueryStringFactory;
import com.liskovsoft.googlecommon.common.models.items.Thumbnail;
import com.liskovsoft.youtubeapi.common.models.gen.ThumbnailItem;
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SuggestionsGroup;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaGroup;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem;
import com.liskovsoft.youtubeapi.service.internal.ContentFilter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

public final class YouTubeHelper {
    public static final String TEXT_DELIM = "•";
    public static final String TEXT_DELIM_ALT = "·";
    /**
     * NOTE: Optimal thumbnail index is 3. Lower values cause black borders around images on Chromecast and Sony.
     */
    public static final int OPTIMAL_RES_THUMBNAIL_INDEX = 3;
    //private static final int SHORTS_LEN_MS = 61_000;
    private static final int SHORTS_LEN_MS = 90_000;
    private static final int SHORTS_LEN_MAX_MS = 3 * 60_000;
    private static final String CHANNEL_KEY = "channel";
    private static final String CHANNEL_ALT_KEY = "c";
    private static final String HYPHEN_SIGN = "\u2010";

    /**
     * Find optimal thumbnail for tv screen<br/>
     * For Kotlin counterpart see: {@link com.liskovsoft.youtubeapi.common.models.gen.CommonHelperKt#getOptimalResThumbnailUrl(ThumbnailItem)}
     */
    public static String findOptimalResThumbnailUrl(List<Thumbnail> thumbnails) {
        if (thumbnails == null) {
            return null;
        }

        int size = thumbnails.size();

        if (size == 0) {
            return null;
        }

        return thumbnails.get(size > OPTIMAL_RES_THUMBNAIL_INDEX ? OPTIMAL_RES_THUMBNAIL_INDEX : size - 1).getUrl();
    }

    /**
     * For Kotlin counterpart see: {@link com.liskovsoft.youtubeapi.common.models.gen.CommonHelperKt#getHighResThumbnailUrl(ThumbnailItem)}
     */
    public static String findHighResThumbnailUrl(List<Thumbnail> thumbnails) {
        if (thumbnails == null) {
            return null;
        }

        int size = thumbnails.size();

        if (size == 0) {
            return null;
        }

        return thumbnails.get(size - 1).getUrl();
    }

    /**
     * Taller than wide, as the thumbnails of shorts are (e.g. 405x720): the first thumbnail with its size. False when none has it.<br/>
     * For Kotlin counterpart see: {@link com.liskovsoft.youtubeapi.common.models.gen.CommonHelperKt#isPortrait(ThumbnailItem)}
     */
    public static boolean isPortrait(List<Thumbnail> thumbnails) {
        if (thumbnails == null) {
            return false;
        }

        for (Thumbnail thumbnail : thumbnails) {
            if (thumbnail != null && thumbnail.getWidth() > 0 && thumbnail.getHeight() > 0) {
                return thumbnail.getHeight() > thumbnail.getWidth();
            }
        }

        return false;
    }

    /**
     * Additional video info such as user, published etc.
     */
    public static @Nullable CharSequence createInfo(Object... items) {
        return ServiceHelper.createInfo(items);
    }

    public static String extractNextKey(MediaGroup mediaGroup) {
        String result = null;

        if (mediaGroup instanceof YouTubeMediaGroup) {
            result = ((YouTubeMediaGroup) mediaGroup).mNextPageKey;
        } else if (mediaGroup instanceof SuggestionsGroup) {
            result = ((SuggestionsGroup) mediaGroup).getNextPageKey();
        }

        return result;
    }

    public static void filterIfNeeded(MediaGroup mediaGroup) {
        if (mediaGroup == null || mediaGroup.getMediaItems() == null) {
            return;
        }

        if (mediaGroup.getType() == MediaGroup.TYPE_SUBSCRIPTIONS) {
            // LIVE & UPCOMING videos always on top
            Collections.sort(mediaGroup.getMediaItems(), (o1, o2) ->
                    o1.isLive() == o2.isLive() && o1.isUpcoming() == o2.isUpcoming() ? 0 :
                            o1.isLive() || (o1.isUpcoming() && !o2.isLive()) ? -1 : 1
            );
        }

        // The group is used again for the next page (see YouTubeMediaGroup.create): not the items of the page before
        if (mediaGroup instanceof YouTubeMediaGroup) {
            ((YouTubeMediaGroup) mediaGroup).setAllMediaItems(null);
        }

        if (GlobalPreferences.isInitialized()) {
            int type = mediaGroup.getType();

            for (MediaItem mediaItem : mediaGroup.getMediaItems()) {
                if (mediaItem instanceof YouTubeMediaItem) {
                    ((YouTubeMediaItem) mediaItem).setContentFlags(getLegacyContentFlags(mediaItem, type));
                }
            }

            int hiddenFlags = ContentFilter.getHiddenFlags(type);

            if (hiddenFlags != 0) {
                // NOTE: The group could be empty after filtering! Fix for that.
                List<MediaItem> all = mediaGroup instanceof YouTubeMediaGroup ? new ArrayList<>(mediaGroup.getMediaItems()) : null;

                // Remove Shorts and/or Upcoming
                // NOTE: Predicate replacement function for devices with Android 6.0 and below.
                Helpers.removeIf(mediaGroup.getMediaItems(), mediaItem -> mediaItem != null && (mediaItem.getContentFlags() & hiddenFlags) != 0);

                // Kept, so a change of the filters can show them without a reload (see MediaGroup.getAllMediaItems)
                if (all != null && all.size() != mediaGroup.getMediaItems().size()) {
                    ((YouTubeMediaGroup) mediaGroup).setAllMediaItems(all);
                }
            }
        }
    }

    /**
     * What the legacy filters look at in the item, by the type of its row (see MediaItem.getContentFlags): they hide the shorts of
     * Subscriptions, Home, the channels and search, the upcoming videos of Subscriptions and the channels' uploads, the live streams of
     * Subscriptions, and the mixes of any row, by the same settings as the other rows (see MediaGroupOptions). Not the watched videos
     * or the stations: the legacy tiles don't tell a station from a live stream.
     */
    private static int getLegacyContentFlags(MediaItem mediaItem, int type) {
        int flags = 0;

        if ((type == MediaGroup.TYPE_SUBSCRIPTIONS || type == MediaGroup.TYPE_HOME || type == MediaGroup.TYPE_CHANNEL_UPLOADS
                || type == MediaGroup.TYPE_CHANNEL || type == MediaGroup.TYPE_SEARCH) && isShort(mediaItem, false)) {
            flags |= MediaItem.CONTENT_FLAG_SHORTS;
        }

        if ((type == MediaGroup.TYPE_SUBSCRIPTIONS || type == MediaGroup.TYPE_CHANNEL_UPLOADS) && mediaItem.isUpcoming()) {
            flags |= MediaItem.CONTENT_FLAG_UPCOMING;
        }

        if (type == MediaGroup.TYPE_SUBSCRIPTIONS && mediaItem.isLive()) {
            flags |= MediaItem.CONTENT_FLAG_LIVE;
        }

        if (isMix(mediaItem)) {
            flags |= MediaItem.CONTENT_FLAG_MIX;
        }

        return flags;
    }

    /**
     * Whether the item is a short: the one rule of everything that tells the shorts from the videos, the service's and the app's alike.
     * Hide shorts (the items' flags, see BaseMediaGroup.findContentFlags and getLegacyContentFlags), the grids of a feed split by kind
     * (History, Watch later, see BaseMediaGroup.isOnOtherPart), the search of a section, the Videos/Shorts toggle of a playlist, and the
     * card and the player (see Video.from).<br/>
     * Marked as one: by its tile (a shorts badge or style, a reel endpoint, a short's lockup), by the row of shorts it's on, or by
     * YouTube's answer about it (see ShortsProbe). Otherwise by its length, thumbnail and title (see looksLikeShort).
     * @param isLegacyUI the item is a tile of the legacy UI, which marks no short (see MediaGroupOptions.enableLegacyUI)
     */
    public static boolean isShort(@Nullable MediaItem mediaItem, boolean isLegacyUI) {
        return mediaItem != null && (mediaItem.isShorts() || looksLikeShort(mediaItem, isLegacyUI));
    }

    /**
     * An item that isn't marked as a short but looks like one (see isShort): the thumbnail of a short, or by its length with a portrait
     * thumbnail, or a hashtag in the title of one of three minutes at most
     */
    private static boolean looksLikeShort(MediaItem mediaItem, boolean isLegacyUiEnabled) {
        if (mediaItem.getTitle() == null) {
            return false;
        }

        // The thumbnail of a short, whatever its length: YouTube leaves some of a minute or less unmarked, e.g. all five shorts of a
        // Watch later on 2026-12-13 (0:25 and 0:28 among them), whose tiles had only this. In the test files every item of a minute or
        // less with it is a short (10 of 10).
        String imageUrl = mediaItem.getCardImageUrl();

        if (imageUrl != null && (imageUrl.contains("-AG2CIACgA-") || imageUrl.contains("-oaymwEmCIAFEOAD8quKqQMa8AEB-AHOBYAC"))) {
            return true;
        }

        String title = mediaItem.getTitle().toLowerCase();

        long lengthMs = mediaItem.getDurationMs();

        // YT already able to mark shorts shorter than one minute (but not more than that)
        if (!isLegacyUiEnabled && lengthMs > 0 && lengthMs <= 60_000) {
            return false;
        }

        boolean isShortsLength = lengthMs > 0 && lengthMs <= SHORTS_LEN_MS;

        // Over a minute it takes a portrait thumbnail as well: a video of that length isn't a short (e.g. a trailer of 1:12). Not with
        // the legacy UI, which marks no short: its thumbnails of shorts haven't been seen.
        if (isShortsLength && (isLegacyUiEnabled || mediaItem.hasPortraitThumbnail())) {
            return true;
        }

        boolean isShortsMaxLength = lengthMs > 0 && lengthMs <= SHORTS_LEN_MAX_MS && title.contains("#");

        return isShortsMaxLength;
    }

    public static boolean isMix(MediaItem mediaItem) {
        if (mediaItem == null || mediaItem.getTitle() == null) {
            return false;
        }

        return !mediaItem.isLive() && Helpers.hasWords(mediaItem.getBadgeText()) && mediaItem.getDurationMs() <= 0 &&
                (mediaItem.getPlaylistId() != null || mediaItem.getChannelId() != null || mediaItem.hasUploads());
    }

    /**
     * The hosts of YouTube's images other than the video thumbnails (avatars, banners, posts, posters, album art) that some regions
     * block (yt3.ggpht.com in Russia since 2022). They're one image server under many names, on the same addresses: yt4.ggpht.com,
     * on others, serves the same image at the same path. yt3.googleusercontent.com is the TV client's (its channel list, channel pages
     * and search), lh3 its posters and album art.<br/>
     * The whole host, up to its path: not one that only starts like it.
     */
    private static final Pattern BLOCKED_IMAGE_HOST =
            Pattern.compile("^https://(?:yt3\\.ggpht|(?:yt3|lh[3-6]|play-lh)\\.googleusercontent)\\.com(?=/)");
    private static final String UNBLOCKED_IMAGE_HOST = "https://yt4.ggpht.com";

    /**
     * The image's url on the host that isn't blocked (see BLOCKED_IMAGE_HOST). Any other url as it is (e.g. a video thumbnail of
     * i.ytimg.com).
     */
    public static String avatarBlockFix(String url) {
        if (url != null) {
            url = BLOCKED_IMAGE_HOST.matcher(url).replaceFirst(UNBLOCKED_IMAGE_HOST);
        }

        return url;
    }

    /**
     * Exclude an items like Refresh button etc
     */
    public static boolean isEmpty(MediaItem item) {
        if (item == null) {
            return true;
        }

        return Helpers.allNulls(item.getVideoId(), item.getPlaylistId(), item.getReloadPageKey(), item.getParams(), item.getChannelId(), item.getSearchQuery());
    }

    public static int hashCodeAny(MediaItem item) {
        if (item == null) {
            return -1;
        }

        return Helpers.hashCodeAny(item.getVideoId(), item.getPlaylistId(), item.getReloadPageKey(), item.getParams(), item.getChannelId());
    }

    /**
     * Data: https://www.youtube.com/channel/UCtDjOV5nk982w35AIdVDuNw
     */
    public static String extractChannelId(Uri url) {
        if (url == null) {
            return null;
        }

        // https://youtube.com/channel/BLABLA/video
        // Don't Uri directly or you might get UnsupportedOperationException on some urls.
        UrlQueryString parser = UrlQueryStringFactory.parse(url);

        // https://youtube.com/channel/UCIy_mMwdwbC6GkRSm6gqo6Q
        String channelId = parser.get(CHANNEL_KEY);

        if (channelId == null) {
            // https://www.youtube.com/c/IngaMezerya
            channelId = parser.get(CHANNEL_ALT_KEY);

            if (channelId != null) {
                channelId = "@" + channelId; // add the prefix to quickly distinguish later
            }
        }

        if (channelId == null) {
            // https://www.youtube.com/@IngaMezerya
            String lastPathSegment = url.getLastPathSegment();

            if (Helpers.startsWith(lastPathSegment, "@")) {
                channelId = lastPathSegment; // already contains the prefix
            }
        }

        // GrayJay channel: lbry://@elissaclips#f396490429364e98d5070588aabfd039d0fc93b5
        if (Helpers.equals(url.getScheme(), "lbry")) {
            channelId = url.getAuthority(); // @elissaclips
        }

        return channelId;
    }

    /**
     * Fix truncated name after '-' sign (exo formats)
     */
    public static String exoNameFix(String lang) {
        if (lang == null) {
            return null;
        }

        return lang.replace("-", HYPHEN_SIGN);
    }

    public static boolean isGridChannel(String channelId) {
        //return Helpers.equalsAny(channelId, LIKED_MUSIC_BROWSE_ID, SUBSCRIBED_MUSIC_BROWSE_ID, PLAYED_MUSIC_BROWSE_ID);
        // NOTE: user channel starts with 'UC'
        return channelId != null && channelId.startsWith("FE");
    }

    /**
     * Try to generate a {@code t} parameter, sent by mobile clients as a query of the player
     * request.
     *
     * <p>
     * Some researches needs to be done to know how this parameter, unique at each request, is
     * generated.
     * </p>
     *
     * @return a 12 characters string to try to reproduce the {@code} parameter
     */
    @NonNull
    public static String generateTParameter() {
        return RandomStringFromAlphabetGenerator.generate(12);
    }

    /**
     * NOTE: Unique per video info instance<br/>
     * A nonce is a unique value chosen by an entity in a protocol, and it is used to protect that entity against attacks which fall under the very large umbrella of "replay".
     */
    @NonNull
    public static String generateCPNParameter() {
        return RandomStringFromAlphabetGenerator.generate(16);
    }

    /**
     * New YT implementation of CPN
     */
    @NonNull
    public static String generateCPNParameter2() {
        return RandomStringFromAlphabetGenerator.generate2(16);
    }

    /**
     * Converts a SABR track description to the app's internal format
     * @param audioTrackId lang/id (4 - original, 2 - descriptive aka audio description)
     * @param isAutoDubbed ai dubbed
     * @param isDefaultAudio track language match app locale
     */
    @Nullable
    public static String getSabrLanguage(String audioTrackId, boolean isAutoDubbed, boolean isDefaultAudio) {
        if (audioTrackId == null) {
            return null;
        }

        String[] langAndId = splitToLangAndId(audioTrackId);
        String lang = langAndId[0];
        boolean isOriginal = langAndId.length == 2 ? "4".equals(langAndId[1]) : isDefaultAudio;
        boolean isDescriptive = langAndId.length == 2 && "2".equals(langAndId[1]);
        // original, descriptive, dubbed, dubbed-auto, secondary
        String acont = isAutoDubbed ? "dubbed-auto" : isOriginal ? "original" : isDescriptive ? "descriptive" : "dubbed";

        return String.format("%s (%s)", exoNameFix(lang), acont);
    }

    /**
     * Splits an audio track id into its language and id parts.<br/>
     * Id: 4 - original, 2 - descriptive aka audio description
     *
     * @param audioTrackId e.g. "de-DE.10"
     * @return array of [lang, id], e.g. ["de-DE", "10"]
     */
    @NonNull
    private static String[] splitToLangAndId(@NonNull String audioTrackId) {
        return audioTrackId.split("\\."); // de-DE.10 -> ["de-DE", "10"]
    }

    /**
     * Returns the first element of {@link #splitToLangAndId(String)}
     */
    @NonNull
    public static String extractLang(@NonNull String audioTrackId) {
        return splitToLangAndId(audioTrackId)[0];
    }

    /**
     * The language of a video's original audio track, e.g. "ru" of "ru.4" (see {@link #getSabrLanguage}). Null for a dub's, an audio
     * description's, or an id without its kind.
     */
    @Nullable
    public static String getOriginalAudioLang(@Nullable String audioTrackId) {
        if (audioTrackId == null) {
            return null;
        }

        String[] langAndId = splitToLangAndId(audioTrackId);

        return langAndId.length == 2 && "4".equals(langAndId[1]) ? langAndId[0] : null;
    }

    /**
     * Whether two language codes are of one language, whatever their regions or scripts: "en" and "en-GB", "pt-BR" and "pt"
     */
    public static boolean isSameLanguage(@Nullable String languageCode1, @Nullable String languageCode2) {
        if (languageCode1 == null || languageCode2 == null) {
            return false;
        }

        return toPrimaryLanguage(languageCode1).equalsIgnoreCase(toPrimaryLanguage(languageCode2));
    }

    /**
     * "en" of "en-GB" or "en_GB"
     */
    @NonNull
    private static String toPrimaryLanguage(@NonNull String languageCode) {
        return languageCode.split("[-_]")[0];
    }
}
