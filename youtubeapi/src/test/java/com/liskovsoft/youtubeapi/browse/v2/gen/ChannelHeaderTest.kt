package com.liskovsoft.youtubeapi.browse.v2.gen

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.liskovsoft.sharedutils.TestHelpers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The header of a channel's TV page, as YouTube's: its avatar, the line of its handle, its description shortened and whole
 */
@RunWith(RobolectricTestRunner::class)
class ChannelHeaderTest {
    @Test
    fun theHeaderOfAChannelsPage() {
        val header = readPage(readJson()).getChannelHeaderInfo()

        assertNotNull(header)
        assertEquals("Adam de Leon", header!!.title)
        // Of the host that isn't blocked (see YouTubeHelper)
        assertTrue(header.avatarUrl, header.avatarUrl!!.startsWith("https://yt4.ggpht.com/"))
        assertEquals("@adam.deleon • 8.66K subscribers", header.subtitle)
        assertEquals("An average climber with above average content ...more", header.description)
        assertEquals("Description", header.descriptionTitle)
        assertEquals("An average climber with above average content", header.fullDescription)
        assertEquals(listOf("Australia", "Joined Jun 24, 2019", "8.66K subscribers", "230 videos", "15,598,367 views"), header.info)
    }

    @Test
    fun aHiddenCountIsJustTheHandle() {
        val json = readJson()
        val items = header(json).getAsJsonObject("subtitle").getAsJsonObject("lineRenderer").getAsJsonArray("items")
        items.remove(2)
        items.remove(1)

        assertEquals("@adam.deleon", readPage(json).getChannelHeaderInfo()?.subtitle)
    }

    @Test
    fun aChannelWithoutADescription() {
        val json = readJson()
        header(json).remove("selectableDescription")
        val header = readPage(json).getChannelHeaderInfo()

        assertEquals("Adam de Leon", header?.title)
        assertNull(header?.description)
        assertNull(header?.fullDescription)
        assertNull(header?.info)
    }

    /**
     * Without the panel: the shortened one in it, without its " ...more"
     */
    @Test
    fun aDescriptionWithoutItsPanel() {
        val json = readJson()
        header(json).getAsJsonObject("selectableDescription").getAsJsonObject("selectableTextRenderer").remove("onSelectCommand")
        val header = readPage(json).getChannelHeaderInfo()

        assertEquals("An average climber with above average content ...more", header?.description)
        assertEquals("An average climber with above average content", header?.fullDescription)
        assertNull(header?.descriptionTitle)
        assertNull(header?.info)
    }

    /**
     * Without the panel: only a prompt of its own is taken off, in any language, not the description's words after dots
     */
    @Test
    fun onlyThePromptIsTakenOff() {
        assertEquals("We film wildlife", withoutPanel("We film wildlife", " ...mehr"))
        assertEquals("We film wildlife", withoutPanel("We film wildlife", "\u2026もっと見る"))
        assertEquals("We film wildlife", withoutPanel("We film wildlife", " ...Tampilkan lainnya"))
        assertEquals("We film wildlife \u2026and restore habitats", withoutPanel("We film wildlife", " \u2026and restore habitats"))
        assertEquals("Wildlife ...more", withoutPanel("Wildlife ...more"))
    }

    private fun withoutPanel(vararg texts: String): String? {
        val json = readJson()
        val renderer = header(json).getAsJsonObject("selectableDescription").getAsJsonObject("selectableTextRenderer")
        renderer.remove("onSelectCommand")
        renderer.add("compactDescription", JsonObject().apply {
            add("runs", JsonArray().apply { texts.forEach { add(JsonObject().apply { addProperty("text", it) }) } })
        })

        return readPage(json).getChannelHeaderInfo()?.fullDescription
    }

    /**
     * Info rows in another shape: none, the page isn't lost
     */
    @Test
    fun infoRowsInAnotherShapeAreNone() {
        val json = readJson()
        about(json).add("infoRows", JsonObject())
        val header = readPage(json).getChannelHeaderInfo()

        assertNull(header?.info)
        assertEquals("An average climber with above average content", header?.fullDescription)
    }

    /**
     * Plain strings in the panel: one that comes as an object of other view models is read too, the page isn't lost
     */
    @Test
    fun aStringAsAnObjectIsReadToo() {
        val json = readJson()
        val about = about(json)
        about.add("description", JsonObject().apply { addProperty("content", "Whole") })
        about.getAsJsonArray("infoRows")[0].asJsonObject.add("label", JsonObject().apply { addProperty("content", "Australia") })
        val page = readPage(json)

        assertEquals("Whole", page.getChannelHeaderInfo()?.fullDescription)
        assertEquals("Australia", page.getChannelHeaderInfo()?.info?.get(0))
        assertNotNull(page.getChannelBannerUrl())
    }

    @Test
    fun aPageWithoutHeaderHasNone() {
        assertNull(Gson().fromJson("{\"contents\":{\"tvBrowseRenderer\":{\"content\":{}}}}", BrowseResultTV::class.java)
            .getChannelHeaderInfo())
    }

    private fun readJson() = JsonParser.parseString(TestHelpers.readResource(CHANNEL_PAGE)).asJsonObject

    private fun readPage(json: JsonObject) = Gson().fromJson(json, BrowseResultTV::class.java)

    private fun header(json: JsonObject) = json.getAsJsonObject("contents").getAsJsonObject("tvBrowseRenderer").getAsJsonObject("content")
        .getAsJsonObject("tvSurfaceContentRenderer").getAsJsonObject("header").getAsJsonObject("channelHeaderRenderer")

    private fun about(json: JsonObject) = header(json).getAsJsonObject("selectableDescription").getAsJsonObject("selectableTextRenderer")
        .getAsJsonObject("onSelectCommand").getAsJsonObject("showEngagementPanelEndpoint").getAsJsonObject("engagementPanel")
        .getAsJsonObject("engagementPanelSectionListRenderer").getAsJsonObject("content").getAsJsonObject("aboutChannelViewModel")

    private companion object {
        // Signed in: a channel's TV page
        const val CHANNEL_PAGE = "browse/tv/2026.10.10_channel_bell.json"
    }
}
