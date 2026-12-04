package com.liskovsoft.youtubeapi.common.models.gen

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The tiles of the tabs at the end of a channel's page are typed by their icon, which isn't translated
 */
@RunWith(RobolectricTestRunner::class)
class ChannelTabItemTest {
    @Test
    fun everyTabIsTypedByItsIcon() {
        assertEquals(MediaItem.CHANNEL_TAB_VIDEOS, tab(VIDEOS))
        assertEquals(MediaItem.CHANNEL_TAB_SHORTS, tab(SHORTS))
        assertEquals(MediaItem.CHANNEL_TAB_LIVE, tab(LIVE))
        assertEquals(MediaItem.CHANNEL_TAB_PODCASTS, tab(PODCASTS))
        assertEquals(MediaItem.CHANNEL_TAB_COURSES, tab(COURSES))
        assertEquals(MediaItem.CHANNEL_TAB_RELEASES, tab(RELEASES))
        assertEquals(MediaItem.CHANNEL_TAB_PLAYLISTS, tab(PLAYLISTS))
    }

    @Test
    fun tabWithAnotherIconIsOther() {
        val json = readItems()[RELEASES].toString().replace("\"ALBUM\"", "\"STOREFRONT\"")

        assertEquals(MediaItem.CHANNEL_TAB_OTHER, WrapperMediaItem(Gson().fromJson(json, ItemWrapper::class.java)).channelTab)
    }

    private fun tab(index: Int) = WrapperMediaItem(Gson().fromJson(readItems()[index], ItemWrapper::class.java)).channelTab

    private fun readItems() = Gson().fromJson(TestHelpers.readResource(ITEMS), JsonArray::class.java)

    private companion object {
        // Signed out TV responses: the tab tiles at the end of the Home tab of channels, without their tracking data
        const val ITEMS = "browse/tv/2026.12.04_channel_tab_items.json"
        const val VIDEOS = 0
        const val SHORTS = 1
        const val LIVE = 2
        const val PODCASTS = 3
        const val COURSES = 4
        const val RELEASES = 5
        const val PLAYLISTS = 6
    }
}
