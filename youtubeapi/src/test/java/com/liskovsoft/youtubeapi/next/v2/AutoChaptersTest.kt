package com.liskovsoft.youtubeapi.next.v2

import androidx.test.platform.app.InstrumentationRegistry
import co.infinum.retromock.meta.Mock
import co.infinum.retromock.meta.MockResponse
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.aislist.CollaborationWatchNextApiMock
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResult
import com.liskovsoft.youtubeapi.next.v2.impl.MediaItemMetadataImpl
import com.liskovsoft.youtubeapi.next.v2.mock.MockUtils
import com.liskovsoft.youtubeapi.next.v2.mock.WatchNextApiMock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog
import retrofit2.Call
import retrofit2.http.Body
import retrofit2.http.Headers
import retrofit2.http.POST

/**
 * Whose the chapters are, from the watch-next result (no request: the results are recorded ones, of the TV client)
 */
@RunWith(RobolectricTestRunner::class)
class AutoChaptersTest {
    @Before
    fun setUp() {
        ShadowLog.stream = System.out // catch Log class output
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
    }

    /**
     * txJiZYraM40: its description has no time codes, the 8 chapters are YouTube's
     */
    @Test
    fun testThatChaptersYouTubeMadeAreAutomatic() {
        val metadata = metadata(AutoChaptersWatchNextApiMock::class.java)

        assertTrue(metadata.isAutoChapters)
        assertEquals(8, metadata.chapters.size)
        assertEquals("Identify the leaking faucet", metadata.chapters[0].title)
        assertEquals(48_966L, metadata.chapters[1].startTimeMs)
    }

    /**
     * UCgVlHlNWpA: the 7 chapters are the creator's
     */
    @Test
    fun testThatChaptersOfTheDescriptionAreNot() {
        val metadata = metadata(CollaborationWatchNextApiMock::class.java)

        assertFalse(metadata.isAutoChapters)
        assertEquals(7, metadata.chapters.size)
    }

    @Test
    fun testThatNoChaptersAreNot() {
        val metadata = metadata(WatchNextApiMock::class.java)

        assertFalse(metadata.isAutoChapters)
        assertNull(metadata.chapters)
    }

    private fun metadata(api: Class<out WatchNextApi>): MediaItemMetadata =
        MediaItemMetadataImpl(MockUtils.mockWithGson(api).getWatchNextResult("").execute().body()!!)
}

internal interface AutoChaptersWatchNextApiMock: WatchNextApi {
    @Mock
    @MockResponse(body = "next/v2/2026.12.24_auto_chapters.json")
    @Headers("Content-Type: application/json")
    @POST("https://www.youtube.com/youtubei/v1/next")
    override fun getWatchNextResult(@Body watchNextQuery: String): Call<WatchNextResult?>
}
