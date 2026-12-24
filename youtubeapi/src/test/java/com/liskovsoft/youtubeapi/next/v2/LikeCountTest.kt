package com.liskovsoft.youtubeapi.next.v2

import androidx.test.platform.app.InstrumentationRegistry
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.aislist.SingleOwnerWatchNextApiMock
import com.liskovsoft.youtubeapi.next.v2.impl.MediaItemMetadataImpl
import com.liskovsoft.youtubeapi.next.v2.mock.MockUtils
import com.liskovsoft.youtubeapi.next.v2.mock.WatchNextApiMock
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

/**
 * The likes, from the watch-next result (no request: the results are recorded ones). The metadata has no dislike count: YouTube
 * doesn't tell it, Return YouTube Dislike does (see WatchNextService.getDislikeData).
 */
@RunWith(RobolectricTestRunner::class)
class LikeCountTest {
    @Before
    fun setUp() {
        ShadowLog.stream = System.out // catch Log class output
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
    }

    /**
     * The like button of the video's metadata has the number: 167555
     */
    @Test
    fun testThatLikesComeFromTheLikeButton() {
        assertEquals("167.6K", likeButton().likeCount)
    }

    /**
     * No like button there: the likes are the description's, as YouTube words them
     */
    @Test
    fun testThatLikesComeFromTheDescriptionWithoutLikeButton() {
        assertEquals("2.9K", singleOwner().likeCount)
    }

    private fun likeButton(): MediaItemMetadata =
        MediaItemMetadataImpl(MockUtils.mockWithGson(WatchNextApiMock::class.java).getWatchNextResult("").execute().body()!!)

    private fun singleOwner(): MediaItemMetadata =
        MediaItemMetadataImpl(MockUtils.mockWithGson(SingleOwnerWatchNextApiMock::class.java).getWatchNextResult("").execute().body()!!)
}
