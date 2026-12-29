package com.liskovsoft.youtubeapi.common.models.gen

import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.helpers.DateHelper
import com.liskovsoft.youtubeapi.browse.v2.gen.getContinuationToken
import com.liskovsoft.youtubeapi.browse.v2.gen.getThumbnails
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.youtubeapi.browse.v2.gen.getFeedbackToken
import com.liskovsoft.youtubeapi.browse.v2.gen.getFeedbackTokens
import com.liskovsoft.youtubeapi.browse.v2.gen.getItems
import com.liskovsoft.youtubeapi.common.helpers.ProtoReader
import com.liskovsoft.youtubeapi.common.models.V2.MetadataBadge
import com.liskovsoft.youtubeapi.next.v2.gen.getContinuationToken

// A badge before the image
private const val BADGE_STYLE_LIVE = "LIVE"
private const val BADGE_STYLE_UPCOMING = "UPCOMING"
private const val BADGE_STYLE_SHORTS = "SHORTS"
private const val BADGE_STYLE_DEFAULT = "DEFAULT"
// A badge before the subtitle
private const val STATUS_STYLE_MOVIE = "BADGE_STYLE_TYPE_YPC" // This mark sometimes presents on regular videos (e.g. fundraiser mark)
private const val STATUS_STYLE_QUALITY = "BADGE_STYLE_TYPE_SIMPLE"
private const val STATUS_STYLE_LIVE = "BADGE_STYLE_TYPE_LIVE_NOW"
// A video only the channel's members watch, now or before everyone else: the label tells them apart ("Members only", "Members first",
// translated), the style is the same and isn't translated (see MediaItem#getMembersLabel)
private const val STATUS_STYLE_MEMBERS = MetadataBadge.STYLE_MEMBERS
private const val LOCKUP_BADGE_STYLE_MEMBERS = "BADGE_MEMBERS_ONLY"
// A grey badge before the info, e.g. "4K", "New" (see STATUS_STYLE_QUALITY)
private const val LOCKUP_BADGE_STYLE_DEFAULT = "BADGE_DEFAULT"

///////////

internal fun TextItem.getText() = runs?.joinToString("") { it?.text ?: it?.emoji?.getText() ?: "" } ?: simpleText ?: content
internal fun TextItem.getAccessibilityLabel() = accessibility?.accessibilityData?.label

/**
 * Use shortcut name as workaround to display custom emoji. Custom emoji are images.
 */
//fun LiveChatEmoji.getText() = if (isCustomEmoji == true) shortcuts?.getOrElse(0) { "" } else emojiId
/**
 * Use empty string as workaround to display custom emoji. Custom emoji are images.
 */
internal fun LiveChatEmoji.getText() = if (isCustomEmoji == true) "" else emojiId

/**
 * Find optimal thumbnail for tv screen
 */
internal fun ThumbnailItem.getOptimalResThumbnailUrl() = (thumbnails ?: sources)?.getOrElse(YouTubeHelper.OPTIMAL_RES_THUMBNAIL_INDEX) { (thumbnails ?: sources)?.lastOrNull() } ?.getUrl()
internal fun ThumbnailItem.getHighResThumbnailUrl() = (thumbnails ?: sources)?.lastOrNull()?.getUrl()
/**
 * Taller than wide, as the thumbnails of shorts are (e.g. 405x720): the first thumbnail with its size. Null when none has it.<br/>
 * For Java counterpart see: YouTubeHelper.isPortrait
 */
internal fun ThumbnailItem.isPortrait(): Boolean? = (thumbnails ?: sources)?.firstNotNullOfOrNull { thumbnail ->
    val width = thumbnail?.width?.toIntOrNull() ?: 0
    val height = thumbnail?.height?.toIntOrNull() ?: 0

    if (width > 0 && height > 0) height > width else null
}
internal fun ThumbnailItem.Thumbnail.getUrl(): String? {
    var newUrl = if (url?.startsWith("//") == true) "https:$url" else url

    newUrl = YouTubeHelper.avatarBlockFix(newUrl)

    return newUrl
}

////////

// A show (podcast). Unlike its "N episodes" badge, these aren't translated.
private const val GHOST_STATE_SHOW_PAGE = "GHOST_STATE_EPISODIC_SHOW_PAGE" // the show page it opens
private const val BADGE_ICON_SHOW = "BROADCAST" // the icon of the episode count of some (a playlist has PLAYLISTS, a live LIVE)
// A mix (a playlist YouTube makes from a video or an artist), whose badge is the translated "Mix"
private const val BADGE_ICON_MIX = "MIX"
// A playlist opened as a channel: "VL" + the playlist's id
private const val PLAYLIST_BROWSE_PREFIX = "VL"

internal fun BrowseEndpoint.isShowPage() = pageAnimation?.preloadPageConfig?.ghostState == GHOST_STATE_SHOW_PAGE

internal fun NavigationEndpointItem.getBrowseId() = browseEndpoint?.browseId
internal fun NavigationEndpointItem.getChannelHandle() = browseEndpoint?.canonicalBaseUrl?.let { ServiceHelper.extractChannelHandle(it) }
internal fun NavigationEndpointItem.getParams() = browseEndpoint?.getParams() ?: watchEndpoint?.params
/**
 * Without them for a playlist shown as a show (e.g. one its channel orders from the oldest, or a podcast): opened with them, its page
 * has only the "Top episodes for you" shelf, not the playlist's videos
 */
private fun BrowseEndpoint.getParams() = if (browseId?.startsWith(PLAYLIST_BROWSE_PREFIX) == true && isShowPage()) null else params
internal fun NavigationEndpointItem.getOverlayToggleButton() = getOverlayItems()?.firstNotNullOfOrNull { it?.toggleButtonRenderer }
internal fun NavigationEndpointItem.getOverlaySubscribeButton() = getOverlayItems()?.firstNotNullOfOrNull { it?.subscribeButtonRenderer }
internal fun NavigationEndpointItem.isSubscribed() = getOverlaySubscribeButton()?.subscribed
internal fun NavigationEndpointItem.getContinuations() = getOverlayContent()?.itemSectionRenderer?.continuations
    ?: getEngagementContents()?.firstOrNull()?.itemSectionRenderer?.continuations
internal fun NavigationEndpointItem.getTitle() = getOverlayHeader()?.title?.getText()
internal fun NavigationEndpointItem.getSubtitle() = getOverlayHeader()?.subtitle?.getText()
internal fun NavigationEndpointItem.getStartTimeSeconds() = watchEndpoint?.startTimeSeconds
internal fun NavigationEndpointItem.getVideoId() = watchEndpoint?.videoId ?: reelWatchEndpoint?.videoId
internal fun NavigationEndpointItem.getPlaylistId() = watchEndpoint?.playlistId ?: watchPlaylistEndpoint?.playlistId
internal fun NavigationEndpointItem.getIndex() = watchEndpoint?.index
internal fun NavigationEndpointItem.getFeedbackToken() =
    getOverlayItems()?.firstNotNullOfOrNull {
        it?.compactLinkRenderer?.serviceEndpoint?.commandExecutorCommand?.getFeedbackToken()
    }
private fun NavigationEndpointItem.getOverlayPanel() = openPopupAction?.popup?.overlaySectionRenderer?.overlay
    ?.overlayTwoPanelRenderer?.actionPanel?.overlayPanelRenderer
private fun NavigationEndpointItem.getEngagementPanel() = showEngagementPanelEndpoint?.engagementPanel?.engagementPanelSectionListRenderer
private fun NavigationEndpointItem.getOverlayContent() = getOverlayPanel()?.content
private fun NavigationEndpointItem.getOverlayHeader() = getOverlayPanel()?.header?.overlayPanelHeaderRenderer
private fun NavigationEndpointItem.getOverlayItems() = getOverlayContent()?.overlayPanelItemListRenderer?.items
private fun NavigationEndpointItem.getEngagementContents() = getEngagementPanel()?.content?.sectionListRenderer?.contents
private fun NavigationEndpointItem.getQuery() = searchEndpoint?.query

////////

private const val MENU_ICON_TYPE_NOT_INTERESTED = "NOT_INTERESTED"
private const val MENU_ICON_TYPE_REMOVE = "REMOVE"

internal fun MenuWrapper.getBrowseId() = menuRenderer?.items?.firstNotNullOfOrNull { it?.getBrowseId() }
internal fun MenuWrapper.getPlaylistId() = menuRenderer?.items?.firstNotNullOfOrNull { it?.getPlaylistId() }
internal fun MenuWrapper.getVideoId() = menuRenderer?.items?.firstNotNullOfOrNull { it?.getVideoId() }
internal fun MenuWrapper.getNotificationToken() = menuRenderer?.items?.firstNotNullOfOrNull { it?.getNotificationToken() }
internal fun MenuWrapper.getFeedbackTokens(): List<String?>? = menuRenderer?.items?.mapNotNull { it?.getFeedbackToken() }
// Filter by icon not robust. Icon item not always present.
internal fun MenuWrapper.getVideoToken() = menuRenderer?.items?.firstOrNull {
        it?.getIconType() == MENU_ICON_TYPE_NOT_INTERESTED
    }?.getFeedbackToken()
// Filter by icon not robust. Icon item not always present.
internal fun MenuWrapper.getChannelToken() = menuRenderer?.items?.firstOrNull {
        it?.getIconType() == MENU_ICON_TYPE_REMOVE
    }?.getFeedbackToken()

//////////

// gridVideoRenderer
internal fun VideoItem.getTitle() = title?.getText() ?: headline?.getText()
internal fun VideoItem.getVideoId() = videoId
internal fun VideoItem.getThumbnails() = thumbnail
internal fun VideoItem.getMovingThumbnails() = richThumbnail?.movingThumbnailRenderer?.movingThumbnailDetails
// Not the members' badge: the card has its own label for it (see getMembersLabel)
internal fun VideoItem.getSubTitle() = badges?.firstOrNull { it?.metadataBadgeRenderer?.style != STATUS_STYLE_MEMBERS }?.metadataBadgeRenderer?.label
internal fun VideoItem.getMembersLabel() = badges?.firstNotNullOfOrNull { it?.metadataBadgeRenderer?.getMembersLabel() }
// The grey badges before the info, in their order (see MediaItem#getDescBadges)
internal fun VideoItem.getDescBadges() = badges?.mapNotNull { it?.metadataBadgeRenderer?.takeIf { it.style == STATUS_STYLE_QUALITY }?.label }
internal fun VideoItem.getLengthText() = lengthText?.getText()
internal fun VideoItem.getPercentWatched() = thumbnailOverlays?.firstNotNullOfOrNull { it?.thumbnailOverlayResumePlaybackRenderer?.percentDurationWatched }
internal fun VideoItem.getStartTimeSeconds() = navigationEndpoint?.getStartTimeSeconds()
internal fun VideoItem.getClickTrackingParams() = navigationEndpoint?.clickTrackingParams
internal fun VideoItem.getBadgeText() = thumbnailOverlays?.firstNotNullOfOrNull { it?.thumbnailOverlayTimeStatusRenderer?.text?.getText() } ?:
    badges?.firstNotNullOfOrNull { it?.liveBadge?.label?.getText() ?: it?.upcomingEventBadge?.label?.getText() }
internal fun VideoItem.getUserName() = shortBylineText?.getText() ?: longBylineText?.getText()
internal fun VideoItem.getPublishedTimeText() = publishedTimeText?.getText()
internal fun VideoItem.getViewCount() = shortViewCountText?.getText() ?: viewCountText?.getText() ?: videoInfo?.getText()
// No real date, just placeholder. We should do this themselves.
internal fun VideoItem.getUpcomingEventText() = upcomingEventData?.upcomingEventText?.getText()
    ?.replace("DATE_PLACEHOLDER", DateHelper.toShortDate(upcomingEventData.getStartTimeMs(), true, true, true))
internal fun VideoItem.getChannelId() =
    shortBylineText?.runs?.firstNotNullOfOrNull { it?.navigationEndpoint?.getBrowseId() } ?:
    longBylineText?.runs?.firstNotNullOfOrNull { it?.navigationEndpoint?.getBrowseId() } ?:
    menu?.getBrowseId()
internal fun VideoItem.getChannelHandle() =
    shortBylineText?.runs?.firstNotNullOfOrNull { it?.navigationEndpoint?.getChannelHandle() } ?:
    longBylineText?.runs?.firstNotNullOfOrNull { it?.navigationEndpoint?.getChannelHandle() }
internal fun VideoItem.getPlaylistId() = navigationEndpoint?.getPlaylistId()
internal fun VideoItem.getPlaylistIndex() = navigationEndpoint?.getIndex()
internal fun VideoItem.isLive(): Boolean = STATUS_STYLE_LIVE == getStatusStyle() || BADGE_STYLE_LIVE == getBadgeStyle()
internal fun VideoItem.isUpcoming() = BADGE_STYLE_UPCOMING == getBadgeStyle()
internal fun VideoItem.isShorts() = BADGE_STYLE_SHORTS == getBadgeStyle()
internal fun VideoItem.isMovie() = STATUS_STYLE_MOVIE == getStatusStyle() && getVideoId() == null
internal fun VideoItem.getFeedbackTokens() = menu?.getFeedbackTokens()
private fun VideoItem.getStatusStyle() = badges?.firstNotNullOfOrNull { it?.metadataBadgeRenderer?.style }
// Empty when the members' badge has no label, null for another badge (see MediaItem#getMembersLabel)
private fun VideoItem.BadgeItem.MetadataBadgeRenderer.getMembersLabel() = takeIf { it.style == STATUS_STYLE_MEMBERS }?.let { it.label ?: "" }
private fun TileMetadataRenderer.Line.LineRenderer.Item.LineItemRenderer.Badge.MetadataBadgeRenderer.getMembersLabel() =
    takeIf { it.style == STATUS_STYLE_MEMBERS }?.let { it.label ?: "" }
private fun VideoItem.getBadgeStyle() = thumbnailOverlays?.firstNotNullOfOrNull { it?.thumbnailOverlayTimeStatusRenderer?.style }

////////////

internal fun MusicItem.getTitle() = primaryText?.getText()
internal fun MusicItem.getUserName() = secondaryText?.getText()
internal fun MusicItem.getThumbnails() = thumbnail
internal fun MusicItem.getVideoId() = navigationEndpoint?.getVideoId()
internal fun MusicItem.getPlaylistId() = navigationEndpoint?.getPlaylistId()
internal fun MusicItem.getBadgeText() = lengthText?.getText()
internal fun MusicItem.getLengthText() = lengthText?.getText()
internal fun MusicItem.getViewsAndPublished() = tertiaryText?.getText()
internal fun MusicItem.getChannelId() = menu?.getBrowseId()
internal fun MusicItem.getPlaylistIndex() = navigationEndpoint?.getIndex()
internal fun MusicItem.getClickTrackingParams() = navigationEndpoint?.clickTrackingParams
internal fun MusicItem.getSubTitle() = null
internal fun MusicItem.getViewsCountText() = null
internal fun MusicItem.getUpcomingEventText() = null
internal fun MusicItem.isLive() = false
internal fun MusicItem.isUpcoming() = false

////////////

internal fun RadioItem.getTitle() = title?.getText()
internal fun RadioItem.getUserName() = subtitle?.getText()
internal fun RadioItem.getThumbnails() = thumbnail ?: thumbnailRenderer?.musicThumbnailRenderer?.thumbnail
internal fun RadioItem.getVideoId() = navigationEndpoint?.getVideoId() ?: menu?.getVideoId()
internal fun RadioItem.getPlaylistId() = navigationEndpoint?.getPlaylistId() ?: menu?.getPlaylistId()
internal fun RadioItem.getBadgeText() = null
internal fun RadioItem.getLengthText() = null
internal fun RadioItem.getViewsAndPublished() = null
//internal fun RadioItem.getChannelId() = navigationEndpoint?.getBrowseId() ?: menu?.getBrowseId()
internal fun RadioItem.getChannelId() = menu?.getBrowseId()
internal fun RadioItem.getPlaylistIndex() = navigationEndpoint?.getIndex()
internal fun RadioItem.getSubTitle() = null
internal fun RadioItem.getViewsCountText() = null
internal fun RadioItem.getUpcomingEventText() = null
internal fun RadioItem.isLive() = false
internal fun RadioItem.isUpcoming() = false

///////////

// 'tileRenderer.style' values:
private const val TILE_CONTENT_TYPE_UNDEFINED = "UNDEFINED"
private const val TILE_CONTENT_TYPE_CHANNEL = "TILE_CONTENT_TYPE_CHANNEL"
private const val TILE_CONTENT_TYPE_PLAYLIST = "TILE_CONTENT_TYPE_PLAYLIST"
private const val TILE_CONTENT_TYPE_VIDEO = "TILE_CONTENT_TYPE_VIDEO"
private const val TILE_CONTENT_TYPE_EDU = "TILE_CONTENT_TYPE_EDU" // a search query tile in Home section

// The fields of the click tracking params of a tile (see getSourceId)
private const val TRACKING_FIELD_SOURCE = 19 // a message
private const val TRACKING_FIELD_SOURCE_ID = 3 // a number in it

// 'tileRenderer.contentType' values:
private const val TILE_STYLE_DEFAULT = "TILE_STYLE_YTLR_DEFAULT"
private const val TILE_STYLE_SHORTS = "TILE_STYLE_YTLR_SHORTS"
private const val TILE_STYLE_QUERY = "TILE_STYLE_YTLR_EDU" // a search query tile in Home section
private const val TILE_STYLE_ROUND = "TILE_STYLE_YTLR_ROUND" // the avatar of a channel (the box art of a game is TILE_STYLE_YTLR_GAME)
private const val TILE_STYLE_WORMHOLE = "TILE_STYLE_YTLR_WORMHOLE_RECTANGULAR" // a tab of a channel's page: its icon and its name

// The icons of the tabs of a channel's page (see getChannelTab)
private const val TAB_ICON_VIDEOS = "MY_VIDEOS"
private const val TAB_ICON_SHORTS = "YOUTUBE_SHORTS_FILL_24"
private const val TAB_ICON_LIVE = "LIVE"
private const val TAB_ICON_PODCASTS = "BROADCAST"
private const val TAB_ICON_PLAYLISTS = "PLAYLISTS"
private const val TAB_ICON_RELEASES = "ALBUM"
private const val TAB_ICON_COURSES = "COURSE"

// The icon before a card's views or viewers ("182K", "7.2K watching"), since Dec 2026 (see getViewCountText)
private const val ICON_VIEWS = "PLAY_ARROW_OUTLINED"
// An item between the parts of a card's line before Dec 2026. Since then it's a blank one.
private const val LINE_BULLET = "•"
private val WHITESPACE = Regex("[\\s\\u00A0]+")

internal fun TileItem.getTitle() = metadata?.tileMetadataRenderer?.title?.getText()
    ?: header?.tileHeaderRenderer?.thumbnailOverlays?.firstNotNullOfOrNull { it?.tileMetadataRenderer?.title?.getText() }
    ?: header?.trackTileHeaderRenderer?.title?.getText()
    ?: getShowMenuCommand()?.title?.getText()
internal fun TileItem.getSubTitle() = metadata?.tileMetadataRenderer?.lines
    ?.map { it?.lineRenderer?.items?.getOrNull(0)?.lineItemRenderer?.badge?.metadataBadgeRenderer?.takeIf { it.style != STATUS_STYLE_MEMBERS }?.label }
    ?.firstOrNull()
    ?: getShowMenuCommand()?.subtitle?.getText()
internal fun TileItem.getBadgeText() = header?.tileHeaderRenderer?.thumbnailOverlays
    ?.firstNotNullOfOrNull { it?.thumbnailOverlayTimeStatusRenderer?.text?.getText() }
    ?: header?.trackTileHeaderRenderer?.duration?.getText()
/**
 * Of any item of any line: the members' badge may follow another (e.g. "New")
 */
internal fun TileItem.getMembersLabel() = metadata?.tileMetadataRenderer?.lines?.firstNotNullOfOrNull { line ->
    line?.lineRenderer?.items?.firstNotNullOfOrNull { it?.lineItemRenderer?.badge?.metadataBadgeRenderer?.getMembersLabel() }
}
/**
 * Of any item of any line: "4K" may follow "New" (see MediaItem#getDescBadges)
 */
internal fun TileItem.getDescBadges() = metadata?.tileMetadataRenderer?.lines?.flatMap { line ->
    line?.lineRenderer?.items?.mapNotNull { it?.lineItemRenderer?.badge?.metadataBadgeRenderer?.takeIf { it.style == STATUS_STYLE_QUALITY }?.label }
        ?: emptyList()
}
internal fun TileItem.getVideoId() = onSelectCommand?.getVideoId()
internal fun TileItem.getPlaylistId() = onSelectCommand?.getPlaylistId() ?: getMenu()?.getPlaylistId()
internal fun TileItem.getPlaylistIndex() = 0
internal fun TileItem.getPercentWatched() = header?.tileHeaderRenderer?.thumbnailOverlays?.firstNotNullOfOrNull { it?.thumbnailOverlayResumePlaybackRenderer?.percentDurationWatched }
internal fun TileItem.getStartTimeSeconds() = onSelectCommand?.getStartTimeSeconds()
internal fun TileItem.getClickTrackingParams() = onSelectCommand?.clickTrackingParams
internal fun TileItem.getUserName() = null
internal fun TileItem.getPublishedTime() = null
/**
 * The parts of the card's lines between bullets, as YouTube had them until Dec 2026: "FORMULA 1 • 182K views • 6 hours ago".<br/>
 * Now a card has one line, its parts between blank items, and the words are only in the labels: "FORMULA 1", the views' icon,
 * "182K" ("182 thousand views"), "6h ago" ("6 hours ago"; "4y ago" is "Streamed 4 years ago"). The app reads the parts (the
 * channel before the first bullet, the age for the Hide content setting, "Streamed"), so the words come back from the labels.
 * The lines before it (the channel, then "286K views", "•", "6 months ago") stay as they are.
 */
internal fun TileItem.getViewCountText() =
    YouTubeHelper.createInfo(*metadata?.tileMetadataRenderer?.lines?.flatMap { it?.getParts().orEmpty() }?.toTypedArray() ?: emptyArray())

/**
 * The channel when the card's lines start with it: the first part of [getViewCountText]. Null when they don't, e.g. "4.1K views" and
 * "40 minutes ago" on the channel's own tab.<br/>
 * Told by its place, as its name may start like the views ("8K Gamer", "731 Woodworks"): it links to the channel (a suggestion under the
 * player), it has the first of the lines for itself, or it's the channel in the long-press menu of the video ("FORMULA 1 • @Formula1").
 */
internal fun TileItem.getLinesChannel(): String? {
    val lines = metadata?.tileMetadataRenderer?.lines?.mapNotNull { line -> line?.getParts()?.takeIf { it.isNotEmpty() }?.let { line to it } }
    val (line, parts) = lines?.firstOrNull() ?: return null
    val first = parts.first().toString()
    val isLinked = line.lineRenderer?.items?.firstNotNullOfOrNull { item -> item?.lineItemRenderer?.text?.takeUnless { it.getText().isNullOrBlank() } }
        ?.runs?.any { it?.navigationEndpoint != null } == true
    val hasOwnLine = parts.size == 1 && lines.size > 1

    return first.takeIf { isLinked || hasOwnLine || getContentType() == TILE_CONTENT_TYPE_VIDEO && it == getMenuChannel() }
}

private fun TileItem.getMenuChannel() = getShowMenuCommand()?.subtitle?.getText()?.substringBefore(" $LINE_BULLET @")

private fun TileMetadataRenderer.Line.getParts(): List<CharSequence> {
    val items = lineRenderer?.items?.mapNotNull { it?.lineItemRenderer } ?: return emptyList()
    // Blank items between the parts: the texts are short, the labels have the words
    val isCompact = items.any { it.text?.getText()?.let { text -> text.isNotEmpty() && text.isBlank() } == true }
    val parts = mutableListOf<CharSequence>()
    val words = mutableListOf<CharSequence>()
    var isViews = false

    fun endPart() {
        ServiceHelper.combineItems(" ", *words.toTypedArray())?.let { parts.add(it) }
        words.clear()
    }

    for (item in items) {
        item.icon?.let { isViews = it.iconType == ICON_VIEWS }
        val text = item.text ?: continue // a badge (e.g. "New") or an icon alone
        val value = text.getText()?.takeIf { it.isNotEmpty() } ?: continue // e.g. no runs

        if (value.isBlank() || value.trim() == LINE_BULLET) {
            endPart()
        } else {
            words.add(text.getFullText(isViews, isCompact))
            isViews = false
        }
    }

    endPart()

    return parts
}

/**
 * The views keep their number as shown with the word of the label ("182K" and "182 thousand views" are "182K views"). In the compact
 * line the other texts are their labels ("6h ago" is "6 hours ago").
 */
private fun TextItem.getFullText(isViews: Boolean, isCompact: Boolean): CharSequence {
    val text = getText() ?: ""
    val label = getAccessibilityLabel()?.trim()?.takeIf { it.isNotEmpty() && it != text } ?: return text

    if (!isViews) {
        return if (isCompact) label else text
    }

    val word = label.split(WHITESPACE).last()

    return when {
        word == label || word.any { it.isDigit() } -> label // no word after the number (e.g. "18万次观看", "조회수 18만회")
        text.endsWith(word) -> text // "96K views", "7.2K watching"
        else -> "$text $word"
    }
}

internal fun TileItem.getUpcomingEventText() = null
internal fun TileItem.getThumbnails() = header?.tileHeaderRenderer?.thumbnail ?: header?.trackTileHeaderRenderer?.thumbnail
internal fun TileItem.getMovingThumbnails() = header?.tileHeaderRenderer?.let { it.movingThumbnail ?: it.onFocusThumbnail }
internal fun TileItem.getMovingThumbnailUrl() = header?.tileHeaderRenderer?.movingThumbnail?.thumbnails?.getOrNull(0)?.url
// A suggestion under the player has no menu to take it from, only the channel link of its byline
internal fun TileItem.getChannelId() = onSelectCommand?.getBrowseId() ?: getMenu()?.getBrowseId() ?: metadata?.getBrowseId()
// The long-press menu subtitle has the form "Channel Name • @handle". Suggestions have a channel link in the metadata lines instead.
internal fun TileItem.getChannelHandle() = getShowMenuCommand()?.subtitle?.getText()?.let { ServiceHelper.extractChannelHandle(it) }
    ?: metadata?.tileMetadataRenderer?.lines?.firstNotNullOfOrNull { it?.lineRenderer?.items?.firstNotNullOfOrNull {
        it?.lineItemRenderer?.text?.runs?.firstNotNullOfOrNull { it?.navigationEndpoint?.getChannelHandle() } } }
internal fun TileItem.getChannelParams() = onSelectCommand?.getParams()
internal fun TileItem.getFeedbackTokens() = getMenu()?.getFeedbackTokens()
internal fun TileItem.getEngagementPanelEndpoint() = onLongPressCommand?.showEngagementPanelEndpoint
internal fun TileItem.isLive() = BADGE_STYLE_LIVE == getBadgeStyle()
internal fun TileItem.getContentType() = contentType
internal fun TileItem.getRichTextTileText() = header?.richTextTileHeaderRenderer?.textContent?.get(0)?.getText()
internal fun TileItem.getContinuationToken() = onSelectCommand?.getContinuations()?.getContinuationToken()
internal fun TileItem.isUpcoming() = BADGE_STYLE_UPCOMING == getBadgeStyle()
internal fun TileItem.isMovie() = STATUS_STYLE_MOVIE == getStatusStyle() && getVideoId() == null // a movie has browseId instead of videoId
// A short opens in the shorts player, whatever its style and badge
internal fun TileItem.isShorts() = BADGE_STYLE_SHORTS == getBadgeStyle() || TILE_STYLE_SHORTS == getTileStyle() || onSelectCommand?.reelWatchEndpoint != null
// On Home a show is a video tile (its latest episode) that opens the show page
internal fun TileItem.isShow() = onSelectCommand?.browseEndpoint?.isShowPage() == true || BADGE_ICON_SHOW == getBadgeIconType()
internal fun TileItem.isMix() = BADGE_ICON_MIX == getBadgeIconType()
/**
 * A station: a live stream that plays one video after another without end (e.g. "Station SC", an artist's, or a "24/7" radio), whose
 * badge is the translated "STATION". A live badge on a stack of thumbnails: a live stream has no stack, and a mix, a playlist or
 * a show has one without the live badge.
 */
internal fun TileItem.isStation() = BADGE_STYLE_LIVE == getBadgeStyle()
        && header?.tileHeaderRenderer?.thumbnailOverlays?.any { it?.thumbnailOverlayStackingEffectRenderer != null } == true
/**
 * Where YouTube took the tile from: the same for each tile of a row of Home TV that's on every load (e.g. 198 for "Recently uploaded"),
 * in every language. Field 19, then 3 of the protobuf of its click tracking params.
 */
internal fun TileItem.getSourceId(): Int? = onSelectCommand?.clickTrackingParams?.let { ProtoReader.fromBase64(it) }
    ?.let { if (it.enterMessage(TRACKING_FIELD_SOURCE)) it.readNumber(TRACKING_FIELD_SOURCE_ID)?.toInt() else null }
internal fun TileItem.getQuery() = onSelectCommand?.getQuery()
private fun TileItem.Header.getBadgeStyle() = tileHeaderRenderer?.thumbnailOverlays?.firstNotNullOfOrNull { it?.thumbnailOverlayTimeStatusRenderer?.style }
private fun TileItem.getBadgeIconType() = header?.tileHeaderRenderer?.thumbnailOverlays
    ?.firstNotNullOfOrNull { it?.thumbnailOverlayTimeStatusRenderer?.icon?.iconType }
private fun TileItem.Metadata.getStatusStyle() = tileMetadataRenderer?.lines?.firstNotNullOfOrNull { it?.lineRenderer?.items?.firstNotNullOfOrNull { it?.lineItemRenderer?.badge?.metadataBadgeRenderer?.style } }
// The byline's channel link. A collaboration's opens the list of its channels instead, so it has none.
private fun TileItem.Metadata.getBrowseId() = tileMetadataRenderer?.lines?.firstNotNullOfOrNull { it?.lineRenderer?.items?.firstNotNullOfOrNull {
    it?.lineItemRenderer?.text?.runs?.firstNotNullOfOrNull { it?.navigationEndpoint?.getBrowseId() } } }
private fun TileItem.getMenu() = menu ?: getShowMenuCommand()?.menu
private fun TileItem.getTileStyle() = style
private fun TileItem.getBadgeStyle() = header?.getBadgeStyle()
private fun TileItem.getStatusStyle() = metadata?.getStatusStyle()
private fun TileItem.getShowMenuCommand() = onLongPressCommand?.showMenuCommand

////////////

internal fun PlaylistItem.getTitle() = title?.getText()
internal fun PlaylistItem.getPlaylistId() = playlistId
internal fun PlaylistItem.getThumbnails() = thumbnail ?: thumbnails?.getOrNull(0)
internal fun PlaylistItem.getBadgeText() = videoCountText?.getText()

////////////

internal fun ChannelItem.getTitle() = title?.getText()
internal fun ChannelItem.getThumbnails() = thumbnail
internal fun ChannelItem.getChannelId() = channelId
internal fun ChannelItem.getBadgeText() = videoCountText?.getText()
internal fun ChannelItem.getSubTitle() = subscriberCountText?.getText()

////////////

internal fun ShortsItem.getTitle() = overlayMetadata?.primaryText?.getText()
internal fun ShortsItem.getSubTitle() = overlayMetadata?.secondaryText?.getText()
internal fun ShortsItem.getVideoId() = onTap?.innertubeCommand?.getVideoId()
internal fun ShortsItem.getThumbnails() = onTap?.innertubeCommand?.getThumbnails()

////////////

internal const val LOCKUP_BADGE_STYLE_LIVE = "THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE"
private const val LOCKUP_CONTENT_TYPE_CHANNEL = "LOCKUP_CONTENT_TYPE_CHANNEL"
private const val LOCKUP_CONTENT_TYPE_PODCAST = "LOCKUP_CONTENT_TYPE_PODCAST"
private const val LOCKUP_CONTENT_TYPE_SHORT = "LOCKUP_CONTENT_TYPE_SHORT"
private const val LOCKUP_CONTENT_TYPE_STATION = "LOCKUP_CONTENT_TYPE_STATION"

internal fun LockupItem.getTitle() = metadata?.lockupMetadataViewModel?.title?.getText()
internal fun LockupItem.getSubTitle() = YouTubeHelper.createInfo(
    *getMetadataRows()?.mapNotNull {
        it?.metadataParts?.mapNotNull { it?.text?.getText() } }?.flatten()?.toTypedArray() ?: emptyArray<String>()
)
/**
 * The channel when the rows start with it, told by its place (see TileItem.getLinesChannel): it has the first of the rows for itself, or
 * it's the subtitle of the long-press menu
 */
internal fun LockupItem.getLinesChannel(): String? {
    val rows = getMetadataRows()?.mapNotNull { row -> row?.metadataParts?.mapNotNull { it?.text?.getText() }?.takeIf { it.isNotEmpty() } }
    val firstRow = rows?.firstOrNull() ?: return null
    val hasOwnRow = firstRow.size == 1 && rows.size > 1

    return firstRow.first().takeIf { hasOwnRow || it == rendererContext?.getShowMenuCommand()?.subtitle?.getText() }
}
internal fun LockupItem.getVideoId() = rendererContext?.getVideoId()
internal fun LockupItem.getPlaylistId() = rendererContext?.getPlaylistId()
internal fun LockupItem.getThumbnails() = getThumbnailView()?.image
internal fun LockupItem.getBadgeText() = getBadge()?.text
internal fun LockupItem.isLive() = Helpers.equalsAny(getBadge()?.badgeStyle, BADGE_STYLE_LIVE, LOCKUP_BADGE_STYLE_LIVE)
internal fun LockupItem.getPercentWatched() = getOverlays()?.firstNotNullOfOrNull {
    it?.thumbnailBottomOverlayViewModel?.progressBar?.thumbnailOverlayProgressBarViewModel?.startPercent }
// The video without a badge, probably Watch again
internal fun LockupItem.isEmpty() = getPercentWatched() == 100 && getBadgeText() == null
internal fun LockupItem.getFeedbackTokens() =
    metadata?.lockupMetadataViewModel?.menuButton?.buttonViewModel?.onTap?.innertubeCommand?.getFeedbackTokens()
/**
 * A channel's opens it. A video's (e.g. of TV search) is only in "Go to channel" of its long-press menu.
 */
internal fun LockupItem.getChannelId() = rendererContext?.getBrowseId() ?: rendererContext?.getShowMenuCommand()?.menu?.getBrowseId()
internal fun LockupItem.isChannel() = contentType == LOCKUP_CONTENT_TYPE_CHANNEL
/**
 * A channel's handle, from its long-press menu subtitle "@handle". A video's has only the channel name.
 */
internal fun LockupItem.getChannelHandle() = takeIf { it.isChannel() }?.rendererContext?.getShowMenuCommand()
    ?.subtitle?.getText()?.let { ServiceHelper.extractChannelHandle(it) }
/**
 * A short of a row of videos (e.g. on Home TV) has a landscape thumbnail and no duration, so only its type or the shorts player it opens tells.
 */
internal fun LockupItem.isShorts() = contentType == LOCKUP_CONTENT_TYPE_SHORT || rendererContext?.getOnTapCommand()?.reelWatchEndpoint != null
internal fun LockupItem.isDateMissing() = getMetadataRows().isNullOrEmpty()
internal fun LockupItem.getMembersLabel() = getMetadataRows()?.firstNotNullOfOrNull { row ->
    row?.badges?.firstNotNullOfOrNull { it?.badgeViewModel?.takeIf { it.badgeStyle == LOCKUP_BADGE_STYLE_MEMBERS }?.let { it.badgeText ?: "" } }
}
// See MediaItem#getDescBadges
internal fun LockupItem.getDescBadges() = getMetadataRows()?.flatMap { row ->
    row?.badges?.mapNotNull { it?.badgeViewModel?.takeIf { it.badgeStyle == LOCKUP_BADGE_STYLE_DEFAULT }?.badgeText } ?: emptyList()
}
internal fun LockupItem.isShow() = contentType == LOCKUP_CONTENT_TYPE_PODCAST || rendererContext?.getOnTapCommand()?.browseEndpoint?.isShowPage() == true
// TV search gives mixes as lockups, with the same icon as the tiles of Home
internal fun LockupItem.isMix() = BADGE_ICON_MIX == getBadge()?.icon?.sources?.firstNotNullOfOrNull { it?.clientResource?.imageName }
// TV search gives stations as lockups of a type of their own (see TileItem.isStation)
internal fun LockupItem.isStation() = contentType == LOCKUP_CONTENT_TYPE_STATION
private fun LockupItem.getBadge() = getOverlays()?.firstNotNullOfOrNull { it?.thumbnailOverlayBadgeViewModel?.thumbnailBadges
    ?: it?.thumbnailBottomOverlayViewModel?.badges }?.firstNotNullOfOrNull { it?.thumbnailBadgeViewModel }
private fun LockupItem.getOverlays() = getThumbnailView()?.overlays
private fun LockupItem.getMetadataRows() = metadata?.lockupMetadataViewModel?.metadata?.contentMetadataViewModel?.metadataRows
private fun LockupItem.getThumbnailView() = contentImage?.thumbnailViewModel ?: contentImage?.collectionThumbnailViewModel?.primaryThumbnail?.thumbnailViewModel

////////////

private fun ItemWrapper.getVideoItem() = gridVideoRenderer ?: videoRenderer ?: pivotVideoRenderer ?: compactVideoRenderer ?: reelItemRenderer ?: playlistVideoRenderer
private fun ItemWrapper.getMusicItem() = tvMusicVideoRenderer
private fun ItemWrapper.getChannelItem() = gridChannelRenderer ?: pivotChannelRenderer ?: compactChannelRenderer
private fun ItemWrapper.getPlaylistItem() = gridPlaylistRenderer ?: pivotPlaylistRenderer ?: compactPlaylistRenderer ?: playlistRenderer
private fun ItemWrapper.getRadioItem() = gridRadioRenderer ?: pivotRadioRenderer ?: compactRadioRenderer ?: musicTwoRowItemRenderer
private fun ItemWrapper.getTileItem() = tileRenderer
private fun ItemWrapper.getContinuationItem() = continuationItemRenderer
private fun ItemWrapper.getShortsItem() = shortsLockupViewModel
private fun ItemWrapper.getLockupItem() = lockupViewModel

internal fun ItemWrapper.getType(): Int {
    if (getChannelItem() != null)
        return MediaItem.TYPE_CHANNEL
    if (getPlaylistItem() != null)
        return MediaItem.TYPE_PLAYLIST
    if (getRadioItem() != null)
        return MediaItem.TYPE_PLAYLIST
    if (getVideoItem() != null)
        return MediaItem.TYPE_VIDEO
    if (getMusicItem() != null)
        return MediaItem.TYPE_MUSIC
    if (getTileItem() != null)
        return when (getTileItem()?.getContentType()) {
            TILE_CONTENT_TYPE_CHANNEL -> MediaItem.TYPE_CHANNEL
            TILE_CONTENT_TYPE_PLAYLIST -> MediaItem.TYPE_PLAYLIST
            TILE_CONTENT_TYPE_VIDEO -> MediaItem.TYPE_VIDEO
            else -> MediaItem.TYPE_UNDEFINED
        }

    return MediaItem.TYPE_UNDEFINED
}

/**
 * The name of a channel item (e.g. a result of a channel search) or null for the other items
 */
internal fun ItemWrapper.getChannelName() = getChannelItem()?.getTitle()
    ?: getTileItem()?.takeIf { it.getContentType() == TILE_CONTENT_TYPE_CHANNEL }?.getTitle()
    ?: getLockupItem()?.takeIf { it.isChannel() }?.getTitle()

/**
 * A channel shown as its avatar, e.g. in "Top channels you watch". Not a game of "Top live games", whose tile is a channel too.
 */
internal fun ItemWrapper.isChannelAvatar() = getTileItem()?.let { it.getContentType() == TILE_CONTENT_TYPE_CHANNEL && it.style == TILE_STYLE_ROUND } ?: false

/**
 * The tab of a channel's page a tile opens (the row of Videos, Shorts, Live, Podcasts, Courses, Releases and Playlists at the end of
 * the page), one of MediaItem.CHANNEL_TAB_*: its icon, which isn't translated, unlike its name
 */
internal fun ItemWrapper.getChannelTab(): Int = getTileItem()
    ?.takeIf { it.getContentType() == TILE_CONTENT_TYPE_CHANNEL && it.style == TILE_STYLE_WORMHOLE }
    ?.let {
        when (it.getIconType()) {
            TAB_ICON_VIDEOS -> MediaItem.CHANNEL_TAB_VIDEOS
            TAB_ICON_SHORTS -> MediaItem.CHANNEL_TAB_SHORTS
            TAB_ICON_LIVE -> MediaItem.CHANNEL_TAB_LIVE
            TAB_ICON_PODCASTS -> MediaItem.CHANNEL_TAB_PODCASTS
            TAB_ICON_PLAYLISTS -> MediaItem.CHANNEL_TAB_PLAYLISTS
            TAB_ICON_RELEASES -> MediaItem.CHANNEL_TAB_RELEASES
            TAB_ICON_COURSES -> MediaItem.CHANNEL_TAB_COURSES
            else -> MediaItem.CHANNEL_TAB_OTHER
        }
    } ?: MediaItem.CHANNEL_TAB_NONE

// The icon in the lines of a tile without an image (see getChannelTab)
private fun TileItem.getIconType() = header?.tileHeaderRenderer?.thumbnailOverlays?.firstNotNullOfOrNull { it?.tileMetadataRenderer }
    ?.lines?.firstNotNullOfOrNull { line -> line?.lineRenderer?.items?.firstNotNullOfOrNull { it?.lineItemRenderer?.icon?.iconType } }

/**
 * A topic that opens a search, e.g. in "Explore more topics". It has a thumbnail and the topic, no video.
 */
internal fun ItemWrapper.isSearchTopic() = getTileItem()?.getContentType() == TILE_CONTENT_TYPE_EDU

internal fun ItemWrapper.getVideoId() = getVideoItem()?.getVideoId() ?: getMusicItem()?.getVideoId() ?: getTileItem()?.getVideoId() ?: getRadioItem()?.getVideoId()
    ?: getShortsItem()?.getVideoId() ?: getLockupItem()?.getVideoId()
internal fun ItemWrapper.getTitle() = getVideoItem()?.getTitle() ?: getMusicItem()?.getTitle() ?: getTileItem()?.getTitle() ?: getPlaylistItem()?.getTitle()
    ?: getChannelItem()?.getTitle() ?: getRadioItem()?.getTitle() ?: getShortsItem()?.getTitle() ?: getLockupItem()?.getTitle()
internal fun ItemWrapper.getSubTitle() = getVideoItem()?.getSubTitle() ?: getMusicItem()?.getSubTitle() ?: getTileItem()?.getSubTitle()
    ?: getChannelItem()?.getSubTitle() ?: getShortsItem()?.getSubTitle() ?: getLockupItem()?.getSubTitle()
internal fun ItemWrapper.getThumbnails() = getVideoItem()?.getThumbnails() ?: getMusicItem()?.getThumbnails() ?: getTileItem()?.getThumbnails()
    ?: getPlaylistItem()?.getThumbnails() ?: getChannelItem()?.getThumbnails() ?: getRadioItem()?.getThumbnails() ?: getShortsItem()?.getThumbnails() ?: getLockupItem()?.getThumbnails()
internal fun ItemWrapper.getMovingThumbnails() = getVideoItem()?.getMovingThumbnails() ?: getTileItem()?.getMovingThumbnails()
internal fun ItemWrapper.getLengthText() = getVideoItem()?.getLengthText() ?: getMusicItem()?.getLengthText() ?: getTileItem()?.getBadgeText()
internal fun ItemWrapper.getBadgeText() = getVideoItem()?.getBadgeText() ?: getMusicItem()?.getBadgeText() ?: getTileItem()?.getBadgeText()
?: getPlaylistItem()?.getBadgeText() ?: getChannelItem()?.getBadgeText() ?: getLockupItem()?.getBadgeText()
internal fun ItemWrapper.getPercentWatched() = getVideoItem()?.getPercentWatched() ?: getTileItem()?.getPercentWatched() ?: getLockupItem()?.getPercentWatched()
internal fun ItemWrapper.getStartTimeSeconds() = getVideoItem()?.getStartTimeSeconds() ?: getTileItem()?.getStartTimeSeconds()
/**
 * What YouTube tracks a tap on the item by, sent back with the request the tap makes (see WatchNextApiHelper)
 */
internal fun ItemWrapper.getClickTrackingParams() = getVideoItem()?.getClickTrackingParams() ?: getMusicItem()?.getClickTrackingParams()
    ?: getTileItem()?.getClickTrackingParams()
internal fun ItemWrapper.getUserName() = getVideoItem()?.getUserName() ?: getMusicItem()?.getUserName() ?: getTileItem()?.getUserName()
    ?: getRadioItem()?.getUserName()
/**
 * The channel the lines of a tile or a lockup start with: they have no [getUserName], their views and age come along (see getViewCountText)
 */
internal fun ItemWrapper.getLinesChannel() = getTileItem()?.getLinesChannel() ?: getLockupItem()?.getLinesChannel()
internal fun ItemWrapper.getPublishedTime() = getVideoItem()?.getPublishedTimeText() ?: getMusicItem()?.getViewsAndPublished() ?: getTileItem()?.getPublishedTime()
internal fun ItemWrapper.getViewCountText() = getVideoItem()?.getViewCount() ?: getMusicItem()?.getViewsCountText() ?: getTileItem()?.getViewCountText()
internal fun ItemWrapper.getUpcomingEventText() = getVideoItem()?.getUpcomingEventText() ?: getMusicItem()?.getUpcomingEventText()
    ?: getTileItem()?.getUpcomingEventText()
internal fun ItemWrapper.getPlaylistId() = getVideoItem()?.getPlaylistId() ?: getMusicItem()?.getPlaylistId() ?: getTileItem()?.getPlaylistId() ?: getLockupItem()?.getPlaylistId()
    ?: getPlaylistItem()?.getPlaylistId() ?: getRadioItem()?.getPlaylistId()
internal fun ItemWrapper.getChannelId() = getVideoItem()?.getChannelId() ?: getMusicItem()?.getChannelId() ?: getTileItem()?.getChannelId()
    ?: getChannelItem()?.getChannelId() ?: getRadioItem()?.getChannelId() ?: getLockupItem()?.getChannelId()
internal fun ItemWrapper.getChannelHandle() = getVideoItem()?.getChannelHandle() ?: getTileItem()?.getChannelHandle() ?: getLockupItem()?.getChannelHandle()
internal fun ItemWrapper.getChannelParams() = getTileItem()?.getChannelParams()
internal fun ItemWrapper.getPlaylistIndex() = getVideoItem()?.getPlaylistIndex() ?: getMusicItem()?.getPlaylistIndex() ?: getTileItem()?.getPlaylistIndex()
internal fun ItemWrapper.isLive() = getVideoItem()?.isLive() ?: getMusicItem()?.isLive() ?: getTileItem()?.isLive() ?: getLockupItem()?.isLive() ?: false
internal fun ItemWrapper.isUpcoming() = getVideoItem()?.isUpcoming() ?: getMusicItem()?.isUpcoming() ?: getTileItem()?.isUpcoming() ?: false
internal fun ItemWrapper.isMovie() = getVideoItem()?.isMovie() ?: getTileItem()?.isMovie() ?: false
internal fun ItemWrapper.isShow() = getTileItem()?.isShow() ?: getLockupItem()?.isShow() ?: false
internal fun ItemWrapper.getMembersLabel() = getVideoItem()?.getMembersLabel() ?: getTileItem()?.getMembersLabel() ?: getLockupItem()?.getMembersLabel()
internal fun ItemWrapper.getDescBadges() = getVideoItem()?.getDescBadges() ?: getTileItem()?.getDescBadges() ?: getLockupItem()?.getDescBadges()
internal fun ItemWrapper.isMix() = getTileItem()?.isMix() ?: getLockupItem()?.isMix() ?: false
internal fun ItemWrapper.isStation() = getTileItem()?.isStation() ?: getLockupItem()?.isStation() ?: false
internal fun ItemWrapper.getSourceId() = getTileItem()?.getSourceId()
internal fun ItemWrapper.isShorts() = reelItemRenderer != null || shortsLockupViewModel != null || getVideoItem()?.isShorts() ?: getTileItem()?.isShorts()
    ?: getLockupItem()?.isShorts() ?: false
/**
 * No date comes with the item: a shelf of shorts gives the channel (TV tile without lines) or the views (web lockup) only,
 * or nothing at all (TV lockup without rows).
 * A short of a playlist or of a row of videos has the views and the date in its lines (TV) or its video info (web).
 */
internal fun ItemWrapper.isDateMissing() = shortsLockupViewModel != null || getVideoItem()?.let { it.getPublishedTimeText() == null && it.videoInfo == null }
    ?: getTileItem()?.let { it.metadata?.tileMetadataRenderer?.lines.isNullOrEmpty() } ?: getLockupItem()?.isDateMissing() ?: false
internal fun ItemWrapper.getDescriptionText() = getTileItem()?.getRichTextTileText()
internal fun ItemWrapper.getContinuationToken() = getTileItem()?.getContinuationToken() ?: getContinuationItem()?.getContinuationToken()
internal fun ItemWrapper.getFeedbackToken() = getFeedbackTokens()?.getOrNull(0)
internal fun ItemWrapper.getFeedbackToken2() = getFeedbackTokens()?.getOrNull(1)
internal fun ItemWrapper.getFeedbackEndpoint() = getTileItem()?.getEngagementPanelEndpoint()?.let {
    if (it.identifier?.tag != null && it.globalConfiguration?.params != null)
        it.identifier.tag to it.globalConfiguration.params
    else null
}
internal fun ItemWrapper.isEmpty() = getLockupItem()?.isEmpty() ?: false
internal fun ItemWrapper.getQuery() = getTileItem()?.getQuery()
private fun ItemWrapper.getFeedbackTokens() = getVideoItem()?.getFeedbackTokens() ?: getTileItem()?.getFeedbackTokens() ?: getLockupItem()?.getFeedbackTokens()

/////

internal fun DefaultServiceEndpoint.getChannelIds() = getSubscribeEndpoint()?.channelIds
internal fun DefaultServiceEndpoint.getParams() = getSubscribeEndpoint()?.params
private fun DefaultServiceEndpoint.getSubscribeEndpoint() = authDeterminedCommand?.authenticatedCommand?.subscribeEndpoint

/////

internal fun ToggledServiceEndpoint.getParams() = subscribeEndpoint?.params ?: unsubscribeEndpoint?.params ?: performCommentActionEndpoint?.action

/////

internal fun ToggleButtonRenderer.getParams() = defaultServiceEndpoint?.getParams() ?: toggledServiceEndpoint?.getParams()
internal fun ToggleButtonRenderer.getDefaultParams() = defaultServiceEndpoint?.getParams()
internal fun ToggleButtonRenderer.getToggleParams() = toggledServiceEndpoint?.getParams()

//////

internal fun SubscribeButtonRenderer.getParams() = serviceEndpoints?.firstNotNullOfOrNull { it?.getParams() } ?: onSubscribeEndpoints?.firstNotNullOfOrNull { it?.getParams() }

//////

internal fun VideoItem.UpcomingEvent.getStartTimeMs() = startTime?.toLong()?.let { it * 1_000 } ?: -1

//////

internal fun IconItem.getType() = iconType

//////

internal fun MenuItem.getIconType() = menuServiceItemRenderer?.icon?.getType()
internal fun MenuItem.getFeedbackToken() = menuServiceItemRenderer?.serviceEndpoint?.feedbackEndpoint?.feedbackToken
    ?: menuServiceItemRenderer?.command?.getFeedbackToken()
internal fun MenuItem.getNotificationToken() = menuServiceItemRenderer?.serviceEndpoint?.recordNotificationInteractionsEndpoint?.serializedInteractionsRequest
internal fun MenuItem.getBrowseId() = menuNavigationItemRenderer?.navigationEndpoint?.getBrowseId()
internal fun MenuItem.getPlaylistId() = menuNavigationItemRenderer?.navigationEndpoint?.getPlaylistId()
internal fun MenuItem.getVideoId() = menuNavigationItemRenderer?.navigationEndpoint?.getVideoId()

//////

internal fun NotificationPreferenceButton.getItems() = subscriptionNotificationToggleButtonRenderer?.states?.filter { it?.getStateParams() != null }
internal fun NotificationPreferenceButton.getCurrentStateId() = subscriptionNotificationToggleButtonRenderer?.currentStateId ?: -1
/**
 * Among the states of [getItems]: All, Personalized and None
 */
internal fun NotificationPreferenceButton.getCurrentStateIndex() = getItems()?.indexOfFirst { it?.getStateId() == getCurrentStateId() }?.takeIf { it != -1 }
internal fun NotificationStateItem.getTitle() = inlineMenuButton?.buttonRenderer?.text?.getText()
internal fun NotificationStateItem.getStateId() = stateId
internal fun NotificationStateItem.getStateParams() = inlineMenuButton?.buttonRenderer?.serviceEndpoint?.modifyChannelNotificationPreferenceEndpoint?.params

//////

private const val SERVICE_SUGGEST = "SUGGEST"
private const val SERVICE_GFEEDBACK = "GFEEDBACK"

private const val KEY_E = "e"
private const val KEY_LOGGED_IN = "logged_in"
private const val KEY_SUGGESTXP = "sugexp"
private const val KEY_SUGGEST_TOKEN = "suggest_token"

internal fun ResponseContext.getSuggestToken(): String? = serviceTrackingParams?.firstNotNullOfOrNull {
    if (it?.service == SERVICE_SUGGEST) {
        it.params?.firstOrNull { it?.key == KEY_SUGGEST_TOKEN }?.value
    } else null
}

/**
 * The response is a signed-in account's: not one sent without its sign-in (e.g. its token couldn't be refreshed)
 */
internal fun ResponseContext.isLoggedIn(): Boolean = serviceTrackingParams?.any {
    it?.service == SERVICE_GFEEDBACK && it.params?.any { param -> param?.key == KEY_LOGGED_IN && param.value == "1" } == true
} == true

//////

internal fun RendererContext.getVideoId() = getOnTapCommand()?.getVideoId()
internal fun RendererContext.getPlaylistId() = getOnTapCommand()?.getPlaylistId()
internal fun RendererContext.getBrowseId() = getOnTapCommand()?.getBrowseId()
internal fun RendererContext.getContinuationToken() = getOnTapCommand()?.getContinuationToken()
internal fun RendererContext.getFeedbackToken() = getOnTapCommand()?.getFeedbackToken()
private fun RendererContext.getOnTapCommand() = commandContext?.onTap?.innertubeCommand
private fun RendererContext.getShowMenuCommand() = commandContext?.onLongPress?.innertubeCommand?.showMenuCommand

///////

internal fun InnertubeCommand.getVideoId() = watchEndpoint?.videoId ?: reelWatchEndpoint?.videoId
internal fun InnertubeCommand.getPlaylistId() = watchEndpoint?.playlistId
internal fun InnertubeCommand.getBrowseId() = browseEndpoint?.browseId
internal fun InnertubeCommand.getContinuationToken() = continuationCommand?.token ?: commandExecutorCommand?.getContinuationToken()
internal fun InnertubeCommand.getThumbnails() = reelWatchEndpoint?.getThumbnails()
internal fun InnertubeCommand.getFeedbackToken() = feedbackEndpoint?.feedbackToken
    ?: openPopupAction?.getOverlayPanelRenderer()?.getCommandExecutorCommand()?.getFeedbackToken()
internal fun InnertubeCommand.getFeedbackTokens() = showSheetCommand?.getFeedbackTokens()
internal fun InnertubeCommand.getItems() = showSheetCommand?.getItems()

///////

internal fun PopupActionItem.getOverlayPanelRenderer() = popup?.overlaySectionRenderer?.overlay?.overlayTwoPanelRenderer?.actionPanel?.overlayPanelRenderer

///////

internal fun OverlayPanelRenderer.getCommandExecutorCommand() =
    content?.overlayPanelItemListRenderer?.items?.firstNotNullOfOrNull { it?.compactLinkRenderer?.serviceEndpoint?.commandExecutorCommand }
