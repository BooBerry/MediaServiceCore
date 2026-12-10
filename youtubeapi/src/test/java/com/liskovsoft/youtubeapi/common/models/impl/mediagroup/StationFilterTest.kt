package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.youtubeapi.browse.v2.gen.BrowseResultTV
import com.liskovsoft.youtubeapi.browse.v2.gen.Shelf
import com.liskovsoft.youtubeapi.browse.v2.gen.getShelves
import com.liskovsoft.youtubeapi.common.models.gen.ItemWrapper
import com.liskovsoft.youtubeapi.common.models.gen.isLive
import com.liskovsoft.youtubeapi.common.models.gen.isStation
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Hide Stations removes the live streams YouTube marks "STATION" (e.g. "Station SC", an artist's), in every section as the mixes.
 * A tile is one by its live badge on a stack of thumbnails, a lockup of TV search by its type: neither is translated.
 */
@RunWith(RobolectricTestRunner::class)
class StationFilterTest {
    @After
    fun tearDown() {
        MediaServiceData.instance().setContentHidden(MediaServiceData.CONTENT_STATIONS, false)
    }

    /**
     * Home's plays it with a list of commands rather than a watch command: it's told by its badge and its stack alone
     */
    @Test
    fun stationTileOfHomeIsStation() {
        assertTrue(item(STATION_TILE).isStation())
    }

    @Test
    fun stationLockupOfSearchIsStation() {
        assertTrue(item(STATION_LOCKUP).isStation())
    }

    @Test
    fun liveStreamIsNotStation() {
        assertTrue(item(LIVE_TILE).isLive())
        assertFalse(item(LIVE_TILE).isStation())
    }

    @Test
    fun videoIsNotStation() {
        assertFalse(item(VIDEO_TILE).isStation())
        assertFalse(item(VIDEO_LOCKUP).isStation())
    }

    /**
     * A channel's live streams, two of them stations: these play with a plain watch command
     */
    @Test
    fun stationsOfChannelLiveStreamsAreStations() {
        val tiles = tilesOf(TestHelpers.readResource(CHANNEL_LIVE))
        val live = tiles.filter { it.isLive() }

        assertTrue(live.size > CHANNEL_LIVE_STATIONS.size)
        assertEquals(CHANNEL_LIVE_STATIONS, tiles.filter { it.isStation() }.map { it.tileRenderer?.contentId })
    }

    @Test
    fun stationsAreHiddenFromHome() {
        MediaServiceData.instance().setContentHidden(MediaServiceData.CONTENT_STATIONS, true)

        val row = row(MediaGroup.TYPE_HOME, VIDEO_TILE, STATION_TILE, LIVE_TILE)

        assertEquals(listOf(VIDEO_TILE_ID, LIVE_TILE_ID), row.mediaItems!!.map { it?.videoId })
    }

    @Test
    fun stationsAreHiddenFromSearch() {
        MediaServiceData.instance().setContentHidden(MediaServiceData.CONTENT_STATIONS, true)

        val row = row(MediaGroup.TYPE_SEARCH, STATION_LOCKUP, VIDEO_LOCKUP)

        assertEquals(listOf(VIDEO_LOCKUP_ID), row.mediaItems!!.map { it?.videoId })
        // The lockup has its video id, so it counts as a video left out
        assertEquals(1, row.filteredVideoCount)
    }

    @Test
    fun stationsAreShownWhenNotHidden() {
        assertEquals(3, row(MediaGroup.TYPE_HOME, VIDEO_TILE, STATION_TILE, LIVE_TILE).mediaItems!!.size)
        assertEquals(listOf(STATION_ID, VIDEO_LOCKUP_ID), row(MediaGroup.TYPE_SEARCH, STATION_LOCKUP, VIDEO_LOCKUP).mediaItems!!.map { it?.videoId })
    }

    /**
     * Only the stations go: the mixes, playlists and shows of Home have a stack too, without the live badge
     */
    @Test
    fun rowsWithoutStationsKeepTheirTiles() {
        val shown = homeRows().map { row -> row.mediaItems?.map { it?.title } }
        assertTrue(shown.any { !it.isNullOrEmpty() })

        MediaServiceData.instance().setContentHidden(MediaServiceData.CONTENT_STATIONS, true)

        assertEquals(shown, homeRows().map { row -> row.mediaItems?.map { it?.title } })
    }

    private fun item(index: Int) = Gson().fromJson(items()[index], ItemWrapper::class.java)

    private fun row(groupType: Int, vararg indexes: Int): ShelfSectionMediaGroup {
        val all = items()
        val picked = JsonArray().apply { indexes.forEach { add(all[it]) } }
        val shelf = JsonObject().apply {
            add("shelfRenderer", JsonObject().apply {
                add("content", JsonObject().apply {
                    add("horizontalListRenderer", JsonObject().apply { add("items", picked) })
                })
            })
        }

        return ShelfSectionMediaGroup(Gson().fromJson(shelf, Shelf::class.java), MediaGroupOptions.create(groupType))
    }

    private fun items() = Gson().fromJson(TestHelpers.readResource(ITEMS), JsonArray::class.java)

    private fun homeRows() = Gson().fromJson(TestHelpers.readResource(HOME_ROWS), BrowseResultTV::class.java).getShelves()!!
        .filterNotNull().map { ShelfSectionMediaGroup(it, MediaGroupOptions.create(MediaGroup.TYPE_HOME)) }

    /**
     * Every tile of a response, wherever it is
     */
    private fun tilesOf(json: String): List<ItemWrapper> {
        val tiles = mutableListOf<ItemWrapper>()

        fun collect(element: JsonElement) {
            when {
                element.isJsonArray -> element.asJsonArray.forEach { collect(it) }
                element.isJsonObject -> {
                    val obj = element.asJsonObject

                    if (obj.has("tileRenderer")) {
                        tiles.add(Gson().fromJson(obj, ItemWrapper::class.java))
                    } else {
                        obj.entrySet().forEach { collect(it.value) }
                    }
                }
            }
        }

        collect(Gson().fromJson(json, JsonElement::class.java))

        return tiles
    }

    private companion object {
        // A video and a live stream of TV's Live section around the station of Home TV (signed in), then the station and a video
        // of TV search. Without their tracking params, and their menus have only Play and Go to channel.
        const val ITEMS = "browse/tv/2026.12.10_station_items.json"
        const val VIDEO_TILE = 0
        const val STATION_TILE = 1
        const val LIVE_TILE = 2
        const val STATION_LOCKUP = 3
        const val VIDEO_LOCKUP = 4
        const val VIDEO_TILE_ID = "6DiAjfL3AXY"
        const val LIVE_TILE_ID = "Dxi1CRQMQZo"
        const val STATION_ID = "GTMq2uK9pjA"
        const val VIDEO_LOCKUP_ID = "VJPhmau5Vgk"
        // The live streams playlist of a channel: its two tiles with the "STATION" badge, in its order
        const val CHANNEL_LIVE = "browse/tv/2026.11.01_channel_live.json"
        val CHANNEL_LIVE_STATIONS = listOf("SzXRVyrazYs", "56llPN9tS88")
        // Signed in TV responses: the rows of Home, some of mixes and playlists, none with a station
        const val HOME_ROWS = "browse/tv/2026.10.12_home_rows.json"
    }
}
