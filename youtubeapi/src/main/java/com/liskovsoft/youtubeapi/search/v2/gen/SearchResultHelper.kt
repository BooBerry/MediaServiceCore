package com.liskovsoft.youtubeapi.search.v2.gen

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.youtubeapi.common.models.gen.ItemWrapper
import com.liskovsoft.youtubeapi.common.models.gen.getChannelName
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.next.v2.gen.getContinuationToken
import com.liskovsoft.youtubeapi.next.v2.gen.getItemWrappers
import com.liskovsoft.youtubeapi.next.v2.gen.getTitle

internal fun SearchResult.getNextPageKey() = getContents()?.firstOrNull()?.shelfRenderer?.getContinuationToken()
internal fun SearchResult.getItemWrappers(): List<ItemWrapper?>? = getContents()?.firstOrNull()?.shelfRenderer?.getItemWrappers()
internal fun SearchResult.getSections(): List<SearchSection?>? = getContents()?.mapNotNull {
    SearchSection(
        it?.shelfRenderer?.getTitle(),
        it?.shelfRenderer?.getContinuationToken(),
        it?.shelfRenderer?.getItemWrappers()
    )
}
/**
 * The channels found (e.g. by a channel search), whatever their item: a tile, a lockup or a channel renderer
 */
internal fun SearchResult.getChannels(): List<MediaItem> = getSections()?.flatMap { it?.itemWrappers ?: emptyList() }
    ?.mapNotNull { item -> item?.takeIf { it.getChannelName() != null }?.let { WrapperMediaItem(it) } } ?: emptyList()
private fun SearchResult.getContents() = contents?.sectionListRenderer?.contents