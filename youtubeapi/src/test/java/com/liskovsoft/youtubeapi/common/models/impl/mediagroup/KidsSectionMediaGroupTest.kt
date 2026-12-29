package com.liskovsoft.youtubeapi.common.models.impl.mediagroup

import com.google.gson.Gson
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.youtubeapi.browse.v2.gen.BrowseResultKids
import com.liskovsoft.youtubeapi.browse.v2.gen.getSections
import com.liskovsoft.youtubeapi.panel.PanelApiHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The tiles of Kids have no feedback. YouTube takes a video marked "Not interested" with the Home one out of Recommended, but not
 * out of the other sections (SmartTube #4459), so only Recommended's videos have it.
 */
@RunWith(RobolectricTestRunner::class)
class KidsSectionMediaGroupTest {
    @Test
    fun recommendedVideosHaveTheHomeFeedback() {
        val items = section(RECOMMENDED).mediaItems!!

        assertEquals(listOf(MARS_ID, EXOPLANETS_ID), items.map { it?.videoId })

        for (item in items) {
            val endpoint = item!!.feedbackEndpoint

            assertNotNull(item.videoId, endpoint)
            assertEquals(PanelApiHelper.CONTEXT_MENU_PANEL_ID, endpoint.panelId)
            assertEquals(PanelApiHelper.getHomeContextMenuParams(item.videoId), endpoint.params)
        }
    }

    @Test
    fun otherSectionsHaveNoFeedback() {
        val items = section(MUSIC).mediaItems!!

        assertEquals(listOf(MEOW_ID), items.map { it?.videoId })
        assertNull(items[0]!!.feedbackEndpoint)
        assertNull(items[0]!!.feedbackToken)
    }

    private fun section(index: Int) = KidsSectionMediaGroup(
        Gson().fromJson(TestHelpers.readResource(KIDS_HOME), BrowseResultKids::class.java).getSections()!![index]!!,
        MediaGroupOptions.create(MediaGroup.TYPE_KIDS_HOME))

    private companion object {
        // Trimmed to the shape of the 2026-12-13 answers: Recommended (its params kgQCCAE%3D) and Music (kgQCCAM%3D), two videos and one
        const val KIDS_HOME = "browse/kids/kids_recommended_2026.12.13.json"
        const val RECOMMENDED = 0
        const val MUSIC = 1
        const val MARS_ID = "b7mjp7MDx_w"
        const val EXOPLANETS_ID = "NEHssvf9goQ"
        const val MEOW_ID = "r7WI4A8N8dA"
    }
}
