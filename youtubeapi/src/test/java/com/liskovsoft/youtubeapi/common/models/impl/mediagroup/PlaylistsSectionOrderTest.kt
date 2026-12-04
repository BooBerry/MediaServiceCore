package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.browse.v2.gen.Shelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The Playlists section by title, so that they don't move around (the default), or as YouTube gives it, the latest edited first
 * (Sort options, issue #121). Its next pages keep the order (see BrowseService2.continueGroupTV).
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistsSectionOrderTest {
    @Before
    fun setUp() {
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
    }

    @Test
    fun byTitleByDefault() {
        val section = section(MediaGroupOptions.create(MediaGroup.TYPE_USER_PLAYLISTS))

        assertEquals(listOf(RANKING, RED_BUS, CLIMATE, TRYING), section.mediaItems!!.map { it?.title })
        assertTrue(section.playlistsByTitle)
    }

    @Test
    fun lastEditedAsYouTubeGivesIt() {
        val section = section(MediaGroupOptions.create(MediaGroup.TYPE_USER_PLAYLISTS, playlistsByTitle = false))

        assertEquals(listOf(TRYING, RANKING, CLIMATE, RED_BUS), section.mediaItems!!.map { it?.title })
        assertFalse(section.playlistsByTitle)
    }

    /**
     * Four lockups, as the cards of the section: not by title as YouTube gives them
     */
    private fun section(options: MediaGroupOptions): ShelfSectionMediaGroup {
        val lockups = Gson().fromJson(TestHelpers.readResource(LOCKUPS), JsonArray::class.java)
        val shelf = JsonObject().apply {
            add("shelfRenderer", JsonObject().apply {
                add("content", JsonObject().apply {
                    add("horizontalListRenderer", JsonObject().apply { add("items", lockups) })
                })
            })
        }

        return ShelfSectionMediaGroup(Gson().fromJson(shelf, Shelf::class.java), options)
    }

    private companion object {
        const val LOCKUPS = "browse/tv/2026.11.05_shorts_lockups.json"
        const val TRYING = "TRYING 3 BRITISH MYSTERY DRINKS"
        const val RANKING = "Ranking TOP British Drinks 🥤"
        const val CLIMATE = "The Climate Disaster We Were Warned About Has Begun"
        const val RED_BUS = "Red Bus Russ"
    }
}
