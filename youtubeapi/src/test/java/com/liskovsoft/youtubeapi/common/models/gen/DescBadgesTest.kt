package com.liskovsoft.youtubeapi.common.models.gen

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.youtubeapi.common.models.V2.TileItem as LegacyTileItem
import com.liskovsoft.youtubeapi.common.models.items.VideoItem as LegacyVideoItem
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream

/**
 * The grey badges before a card's info ("New", "4K"), in their order, of any line, whatever the shape of the card
 */
@RunWith(RobolectricTestRunner::class)
class DescBadgesTest {
    @Test
    fun newAnd4KOfATileInTheirOrder() {
        assertEquals(listOf("New", "4K"), item(TILE_NEW_4K).getDescBadges())
    }

    /**
     * Of Subscriptions: no views yet, the badge before the date
     */
    @Test
    fun the4KOfATileWithoutViews() {
        assertEquals(listOf("4K"), item(TILE_4K).getDescBadges())
    }

    @Test
    fun the4KOfAWebVideo() {
        assertEquals(listOf("4K"), item(VIDEO_4K).getDescBadges())
    }

    @Test
    fun the4KOfALockup() {
        assertEquals(listOf("4K"), item(LOCKUP_4K).getDescBadges())
    }

    @Test
    fun otherVideosHaveNone() {
        assertTrue(item(TILE_PLAIN).getDescBadges().isNullOrEmpty())
        assertTrue(item(LOCKUP_PLAIN).getDescBadges().isNullOrEmpty())
    }

    /**
     * The card has its own label for it
     */
    @Test
    fun theMembersBadgeIsNotOne() {
        val members = Gson().fromJson(TestHelpers.readResource(MEMBERS_ITEMS), JsonArray::class.java)[MEMBERS_TILE_AFTER_NEW]

        assertEquals(listOf("New"), WrapperMediaItem(Gson().fromJson(members, ItemWrapper::class.java)).getDescBadges())
        assertEquals(listOf("New"), legacyTile(members).getDescBadges())
    }

    @Test
    fun legacyItemsHaveThem() {
        assertEquals(listOf("New", "4K"), legacyTile(readItems()[TILE_NEW_4K]).getDescBadges())
        assertEquals(listOf("4K"), legacyTile(readItems()[TILE_4K]).getDescBadges())
        assertTrue(legacyTile(readItems()[TILE_PLAIN]).getDescBadges().isNullOrEmpty())

        val video = readItems()[VIDEO_4K].asJsonObject.get("gridVideoRenderer").toString()

        assertEquals(listOf("4K"), YouTubeMediaItem.from(adapt<LegacyVideoItem>(LegacyVideoItem::class.java, video)).getDescBadges())
    }

    private fun item(index: Int) = WrapperMediaItem(Gson().fromJson(readItems()[index], ItemWrapper::class.java))

    private fun legacyTile(item: JsonElement) =
        YouTubeMediaItem.from(adapt<LegacyTileItem>(LegacyTileItem::class.java, item.asJsonObject.get("tileRenderer").toString()))

    // The adapter skips the first line, the )]}' of a response
    private fun <T> adapt(clazz: Class<T>, json: String): T =
        RetrofitHelper.adaptJsonPathSkip<T>(clazz).read(ByteArrayInputStream(")]}'\n$json".toByteArray()))

    private fun readItems() = Gson().fromJson(TestHelpers.readResource(ITEMS), JsonArray::class.java)

    private companion object {
        // A TV suggestion ("New" before "4K"), a TV tile of Subscriptions and a plain one, a web video of a channel, a TV search lockup
        // and a channel's plain lockup
        const val ITEMS = "browse/tv/2026.12.09_badge_items.json"
        const val TILE_NEW_4K = 0
        const val TILE_4K = 1
        const val TILE_PLAIN = 2
        const val VIDEO_4K = 3
        const val LOCKUP_4K = 4
        const val LOCKUP_PLAIN = 5
        const val MEMBERS_ITEMS = "browse/tv/2026.11.14_members_items.json"
        const val MEMBERS_TILE_AFTER_NEW = 1
    }
}
