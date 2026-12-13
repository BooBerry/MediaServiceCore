package com.liskovsoft.youtubeapi.service.internal

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.MediaGroupOptions

/**
 * The service's Hide content filters (see the CONTENT_* of MediaServiceData) applied again to the items of a row already made, after
 * the filters changed: an item is hidden by what its row found it to be (see MediaItem.getContentFlags) and the filters on now for the
 * row's type, as the row is filtered when it's made (see MediaGroupOptions).
 */
object ContentFilter {
    /**
     * The MediaItem.CONTENT_FLAG_* bits the filters on now hide in a row of the type
     */
    @JvmStatic
    fun getHiddenFlags(groupType: Int): Int {
        return getHiddenFlags(MediaGroupOptions.create(groupType))
    }

    internal fun getHiddenFlags(options: MediaGroupOptions): Int {
        var flags = 0

        if (options.removeShorts) flags = flags or MediaItem.CONTENT_FLAG_SHORTS
        if (options.removeLive) flags = flags or MediaItem.CONTENT_FLAG_LIVE
        if (options.removeUpcoming) flags = flags or MediaItem.CONTENT_FLAG_UPCOMING
        if (options.removeWatched) flags = flags or MediaItem.CONTENT_FLAG_WATCHED
        if (options.removeMixes) flags = flags or MediaItem.CONTENT_FLAG_MIX
        if (options.removeStations) flags = flags or MediaItem.CONTENT_FLAG_STATION

        return flags
    }

    /**
     * Hidden by the filters on now in a row of the type (see getHiddenFlags)
     */
    @JvmStatic
    fun isHidden(item: MediaItem?, groupType: Int): Boolean {
        val flags = item?.contentFlags ?: 0

        return flags != 0 && (flags and getHiddenFlags(groupType)) != 0
    }
}
