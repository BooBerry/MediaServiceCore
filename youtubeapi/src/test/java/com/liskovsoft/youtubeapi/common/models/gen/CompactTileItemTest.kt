package com.liskovsoft.youtubeapi.common.models.gen

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Since Dec 2026 a TV card has one line, its parts between blank items, with the words only in the labels: "FORMULA 1", the views'
 * icon, "182K" ("182 thousand views"), "6h ago" ("6 hours ago"). The card's second title puts them back as they were before, between
 * bullets: the app reads the channel, the age and "Streamed" from it.
 */
@RunWith(RobolectricTestRunner::class)
class CompactTileItemTest {
    @Test
    fun videoHasItsViewsAndAgeInWords() {
        assertEquals("FORMULA 1 • 182K views • 6 hours ago", secondTitle(VIDEO))
    }

    /**
     * "Streamed" is only in the label
     */
    @Test
    fun streamedIsBack() {
        assertEquals("Lofi Girl • 129M views • Streamed 4 years ago", secondTitle(STREAMED))
    }

    @Test
    fun viewersKeepTheirText() {
        assertEquals("Lofi Girl • 7.2K watching", secondTitle(LIVE))
    }

    @Test
    fun playlistKeepsItsText() {
        assertEquals("FORMULA 1 • 96K views", secondTitle(PLAYLIST))
    }

    /**
     * A suggestion under the player: its "New" badge is on a line of its own
     */
    @Test
    fun suggestionLeavesItsBadgeOut() {
        assertEquals("FORMULA 1 • 515K views • 1 day ago", secondTitle(SUGGESTION))
    }

    /**
     * Before Dec 2026: the channel's line, then the views and the age between a bullet, after the "4K" badge
     */
    @Test
    fun oldLinesStayAsTheyWere() {
        assertEquals("Progress - Science Documentaries • 286K views • 6 months ago", secondTitle(OLD_VIDEO))
    }

    /**
     * Not in the compact line: the text stays, its label doesn't replace it
     */
    @Test
    fun channelKeepsItsSubscribers() {
        assertEquals("@Lofigirl-Synthwave • 36.8K subscribers", secondTitle(CHANNEL))
    }

    @Test
    fun viewsWordComesFromTheTranslatedLabel() {
        val json = readItems()[VIDEO].toString()
            .replace("\"182K\"", "\"182 тыс.\"")
            .replace("\"182 thousand views\"", "\"182 тысячи просмотров\"")

        assertEquals("FORMULA 1 • 182 тыс. просмотров • 6 hours ago", secondTitle(json))
    }

    /**
     * The word is before the number, or isn't apart from it: the label as it is
     */
    @Test
    fun labelWithoutAWordAfterTheNumberIsTaken() {
        val korean = readItems()[VIDEO].toString()
            .replace("\"182K\"", "\"18만회\"")
            .replace("\"182 thousand views\"", "\"조회수 18만회\"")
        val chinese = readItems()[VIDEO].toString()
            .replace("\"182K\"", "\"18万\"")
            .replace("\"182 thousand views\"", "\"18万次观看\"")

        assertEquals("FORMULA 1 • 조회수 18만회 • 6 hours ago", secondTitle(korean))
        assertEquals("FORMULA 1 • 18万次观看 • 6 hours ago", secondTitle(chinese))
    }

    @Test
    fun viewsWithoutALabelKeepTheirText() {
        val json = readItems()[VIDEO].toString().replace("\"182 thousand views\"", "\"182K\"")

        assertEquals("FORMULA 1 • 182K • 6 hours ago", secondTitle(json))
    }

    private fun secondTitle(index: Int) = secondTitle(readItems()[index].toString())

    private fun secondTitle(json: String) =
        WrapperMediaItem(Gson().fromJson(json, ItemWrapper::class.java)).getSecondTitle()?.toString()

    private fun readItems() = Gson().fromJson(TestHelpers.readResource(ITEMS), JsonArray::class.java)

    private companion object {
        // Signed out, Dec 9 2026: TV tiles of the FORMULA 1 and Lofi Girl channels and of a suggestion, and a TV suggestion of Oct 5
        const val ITEMS = "browse/tv/2026.12.09_compact_tiles.json"
        const val VIDEO = 0
        const val STREAMED = 1
        const val LIVE = 2
        const val PLAYLIST = 3
        const val SUGGESTION = 4
        const val OLD_VIDEO = 5
        const val CHANNEL = 6
    }
}
