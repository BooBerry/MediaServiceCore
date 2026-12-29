package com.liskovsoft.youtubeapi.browse.v2

import com.google.gson.Gson
import com.liskovsoft.sharedutils.TestHelpers
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.browse.v2.gen.BrowseResultTV
import com.liskovsoft.youtubeapi.next.v2.mock.MockUtils
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import retrofit2.Call
import retrofit2.Response

/**
 * electriceel #271: a home screen row is emptied when its playlist has no videos, and left as it is when the playlist can't be read
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistFirstPageTest {
    private val mApi = PlaylistApi()
    private lateinit var mService: BrowseService2

    @Before
    fun setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        mService = BrowseService2().apply { setBrowseApi(mApi) }
    }

    @Test
    fun aPlaylistHasItsVideos() {
        mApi.json = TestHelpers.readResource("browse/tv/2026.12.16_channel_shorts_playlist.json")

        val group = mService.getPlaylist("PLfirst")

        assertFalse(group!!.mediaItems.isNullOrEmpty())
        assertTrue(mApi.queries.single(), mApi.queries.single().contains("\"browseId\":\"VLPLfirst\""))
    }

    @Test
    fun aPlaylistWithNoVideosIsEmpty() {
        mApi.json = "{\"contents\":{}}"

        val group = mService.getPlaylist("PLfirst")

        assertNotNull(group)
        assertTrue(group!!.mediaItems.isNullOrEmpty())
        assertNull(group.nextPageKey)
    }

    /**
     * E.g. 404. Not asked for as a web page then: signed out, that one has no videos of a private playlist.
     */
    @Test
    fun aPlaylistThatCantBeReadIsNotEmpty() {
        assertNull(mService.getPlaylist("PLfirst"))
        assertEquals(1, mApi.queries.size)
    }

    private class PlaylistApi: BrowseApi by MockUtils.mockWithGson(InstantSubscriptionsApiMock::class.java) {
        /**
         * Null: 404
         */
        var json: String? = null
        val queries = mutableListOf<String>()

        override fun getBrowseResultTV(browseQuery: String?): Call<BrowseResultTV?> {
            queries.add(browseQuery!!)

            return json?.let { FixedCall(Gson().fromJson(it, BrowseResultTV::class.java)) } ?: NotFoundCall()
        }
    }

    private class NotFoundCall<T>(private val call: Call<T?> = FixedCall(null)): Call<T?> by call {
        override fun execute(): Response<T?> = Response.error(404, "{\"error\":{\"code\":404}}".toResponseBody())
    }
}
