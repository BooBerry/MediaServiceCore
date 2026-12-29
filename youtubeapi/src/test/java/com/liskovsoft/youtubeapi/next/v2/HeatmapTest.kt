package com.liskovsoft.youtubeapi.next.v2

import androidx.test.platform.app.InstrumentationRegistry
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.aislist.CollaborationWatchNextApiMock
import com.liskovsoft.youtubeapi.aislist.SingleOwnerWatchNextApiMock
import com.liskovsoft.youtubeapi.next.v2.impl.MediaItemMetadataImpl
import com.liskovsoft.youtubeapi.next.v2.mock.MockUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

/**
 * The most replayed graph, from the watch-next result (no request: the results are recorded ones, of the TV client)
 */
@RunWith(RobolectricTestRunner::class)
class HeatmapTest {
    @Before
    fun setUp() {
        ShadowLog.stream = System.out // catch Log class output
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
    }

    /**
     * mY8W8kTtIuU: 100 parts of 12.27 s end to end, the most replayed at 6:32.6 (where YouTube puts its "Most replayed" label), drawn
     * between 4 and 28 dp
     */
    @Test
    fun testThatHeatmapHasEveryPart() {
        val heatmap = singleOwner().heatmap

        assertNotNull(heatmap)
        val parts = heatmap!!.parts
        assertEquals(100, parts.size)
        assertEquals(0L, parts[0].startMs)
        assertEquals(12_270L, parts[0].durationMs)
        assertEquals(1_214_730L, parts[99].startMs)
        parts.zipWithNext().forEach { (part, next) -> assertEquals(part.startMs + part.durationMs, next.startMs) }
        assertEquals(392_640L, parts[32].startMs)
        assertEquals(1f, parts[32].score, 0f)
        assertEquals(0f, parts[97].score, 0f)
        assertEquals(0.2934518f, parts[0].score, 0.000001f)
        assertEquals(4f / 28, heatmap.minHeight, 0.0001f)
    }

    @Test
    fun testThatScoresSpanZeroToOne() {
        val parts = collaboration().heatmap!!.parts

        assertEquals(100, parts.size)
        assertEquals(0f, parts.minOf { it.score }, 0f)
        assertEquals(1f, parts.maxOf { it.score }, 0f)
    }

    private fun collaboration(): MediaItemMetadata =
        MediaItemMetadataImpl(MockUtils.mockWithGson(CollaborationWatchNextApiMock::class.java).getWatchNextResult("").execute().body()!!)

    private fun singleOwner(): MediaItemMetadata =
        MediaItemMetadataImpl(MockUtils.mockWithGson(SingleOwnerWatchNextApiMock::class.java).getWatchNextResult("").execute().body()!!)
}
