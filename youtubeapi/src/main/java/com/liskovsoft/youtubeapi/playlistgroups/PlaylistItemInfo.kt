package com.liskovsoft.youtubeapi.playlistgroups

import android.icu.text.CompactDecimalFormat
import android.icu.text.RelativeDateTimeFormatter
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup
import com.liskovsoft.mediaserviceinterfaces.data.ItemGroup.Item
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.R
import com.liskovsoft.youtubeapi.channelgroups.models.ItemGroupImpl
import com.liskovsoft.youtubeapi.channelgroups.models.ItemImpl
import com.liskovsoft.youtubeapi.videocategory.VideoCardDetails
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryService
import java.util.Collections
import java.util.Locale

/**
 * The second line of the cards of the videos of a playlist kept on this device: the channel, the view count and the age, as they
 * are now. A video was saved with the text of its card then (e.g. "260 views • 2 minutes ago"), which never changed: its publish
 * date is kept with it now (see [withPublishDate]), and the age comes from it. The ones saved before are looked up when the
 * playlist is opened (see [refresh]), and their date is kept with them too.
 */
internal object PlaylistItemInfo {
    private val TAG = PlaylistItemInfo::class.java.simpleName
    private const val SECOND_MS = 1_000L
    private const val MINUTE_MS = 60 * SECOND_MS
    private const val HOUR_MS = 60 * MINUTE_MS
    private const val DAY_MS = 24 * HOUR_MS
    private const val WEEK_MS = 7 * DAY_MS
    // As the ages on YouTube's cards read them (see RelativeDate): a month is 30 days
    private const val MONTH_MS = 30 * DAY_MS
    private const val YEAR_MS = 365 * DAY_MS
    // One player request per video: the ones past it wait for the next time the playlist is opened, so it opens in a few seconds
    private const val MAX_PLAYER_LOOKUPS = 50
    /**
     * Video ids, the ones of them the player may look up -> what's found
     */
    private var mLookup: (List<String>, Collection<String>) -> Map<String, VideoCardDetails> = VideoCategoryService::getVideoCardDetails
    /**
     * The videos looked up that have no date (e.g. deleted, private): not looked up again till the app starts again, else each
     * opening of the playlist would wait for them. A failed lookup isn't one: it's done again.
     */
    private val mUndatable: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /**
     * Looks the videos of the playlist up as they are now: the Data API with the user's own key for all of them (the view counts
     * change), the player only for the ones whose date isn't known yet. The date and the channel found are kept with each video, so
     * the player looks a video up once. On the caller's thread: it waits for the requests.
     * @return video id -> what's found
     */
    fun refresh(group: ItemGroup): Map<String, VideoCardDetails> {
        val items = group.items.toList()
        val videoIds = items.mapNotNull { it.videoId }.distinct()

        if (videoIds.isEmpty()) {
            return emptyMap()
        }

        val undated = items.filter { getPublishedMs(it) == null }.mapNotNull { it.videoId }.distinct()
            .filterNot { mUndatable.contains(it) }.take(MAX_PLAYER_LOOKUPS)
        val result = lookUp(videoIds, undated)

        undated.filter { result[it]?.let { details -> details.publishedMs == null } == true }.forEach { mUndatable.add(it) }

        Log.d(TAG, "Playlist %s: %s of %s videos looked up, %s of them without a date before", group.title, result.size, videoIds.size,
            undated.size)

        (group as? ItemGroupImpl)?.update { item -> withDetails(item, item.videoId?.let { result[it] }) }

        return result
    }

    /**
     * The item of a video being saved to a playlist kept here, with the publish date and the channel looked up (the Data API with
     * the user's own key, else the player). When the lookup fails, it's done again when the playlist is opened (see [refresh]).
     * On the caller's thread: it waits for the request.
     */
    @JvmStatic
    fun withPublishDate(item: Item): Item {
        val videoId = item.videoId ?: return item
        val details = lookUp(listOf(videoId), listOf(videoId))[videoId]

        return withDetails(item, details) ?: item
    }

    /**
     * The second line of the card of the video: the channel, the view count (when it was just looked up) and the age, from the
     * date found or the one kept. Without a date or a channel, the text it was saved with.
     */
    fun getSecondTitle(item: Item, details: VideoCardDetails?, nowMs: Long): CharSequence? {
        val publishedMs = details?.publishedMs ?: getPublishedMs(item)
        val author = getAuthor(item, details)

        if (publishedMs == null || author == null) {
            return item.subtitle
        }

        return ServiceHelper.createInfo(author, details?.viewCount?.let { formatViews(it) }, formatAge(publishedMs, nowMs))
    }

    /**
     * The channel of the video: the one looked up, else the one kept with it. Null when neither is known, e.g. a video saved before the
     * channel was kept and not looked up yet: the text it was saved with may still name it.
     */
    fun getAuthor(item: Item, details: VideoCardDetails?): String? {
        return details?.channelName ?: (item as? ItemImpl)?.author
    }

    /**
     * As YouTube's cards tell it, e.g. "3 days ago", "2 months ago", in the language of the app
     */
    fun formatAge(publishedMs: Long, nowMs: Long): String {
        val ageMs = (nowMs - publishedMs).coerceAtLeast(0)
        val (count, unit) = when {
            ageMs < MINUTE_MS -> (ageMs / SECOND_MS).coerceAtLeast(1) to RelativeDateTimeFormatter.RelativeUnit.SECONDS
            ageMs < HOUR_MS -> ageMs / MINUTE_MS to RelativeDateTimeFormatter.RelativeUnit.MINUTES
            ageMs < DAY_MS -> ageMs / HOUR_MS to RelativeDateTimeFormatter.RelativeUnit.HOURS
            ageMs < WEEK_MS -> ageMs / DAY_MS to RelativeDateTimeFormatter.RelativeUnit.DAYS
            ageMs < MONTH_MS -> ageMs / WEEK_MS to RelativeDateTimeFormatter.RelativeUnit.WEEKS
            ageMs < YEAR_MS -> ageMs / MONTH_MS to RelativeDateTimeFormatter.RelativeUnit.MONTHS
            else -> ageMs / YEAR_MS to RelativeDateTimeFormatter.RelativeUnit.YEARS
        }

        return RelativeDateTimeFormatter.getInstance(Locale.getDefault())
            .format(count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
    }

    /**
     * As YouTube's cards tell it, e.g. "1.2M views", in the language of the app
     */
    fun formatViews(count: Long): String {
        val number = CompactDecimalFormat.getInstance(Locale.getDefault(), CompactDecimalFormat.CompactStyle.SHORT).format(count)
        val context = if (GlobalPreferences.isInitialized()) GlobalPreferences.sInstance.context else null
        // Shortened (from 1,000, e.g. "1.2K"), the word goes with the thousands or millions, not with the count: ru "1 тыс.
        // просмотров" for 1,001, never "1 тыс. просмотр"
        val quantity = if (count < 1_000) count.coerceAtLeast(0).toInt() else 1_000

        return context?.resources?.getQuantityString(R.plurals.view_count, quantity, number) ?: "$number views"
    }

    /**
     * The item with the date and the channel found, null when there's nothing new to keep
     */
    private fun withDetails(item: Item, details: VideoCardDetails?): Item? {
        val impl = item as? ItemImpl ?: return null

        if (details == null) {
            return null
        }

        val publishedMs = details.publishedMs ?: return null
        val author = details.channelName ?: impl.author

        if (impl.publishedMs == publishedMs && impl.author == author) {
            return null
        }

        return impl.copy(publishedMs = publishedMs, author = author)
    }

    /**
     * Nothing found when it fails: the playlist still opens, the video is still saved
     */
    private fun lookUp(videoIds: List<String>, playerVideoIds: Collection<String>): Map<String, VideoCardDetails> {
        return try {
            mLookup(videoIds, playerVideoIds)
        } catch (e: Exception) {
            Log.e(TAG, "Can't look the videos up: %s", e.message)
            emptyMap()
        }
    }

    private fun getPublishedMs(item: Item): Long? = (item as? ItemImpl)?.publishedMs?.takeIf { it > 0 }

    /**
     * Looks up with the given one from now on
     */
    fun resetForTesting(lookup: (List<String>, Collection<String>) -> Map<String, VideoCardDetails>) {
        mLookup = lookup
        mUndatable.clear()
    }
}
