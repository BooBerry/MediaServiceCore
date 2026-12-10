package com.liskovsoft.youtubeapi.search.v2

import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.aislist.SearchLockupsApiMock
import com.liskovsoft.youtubeapi.next.v2.mock.MockUtils
import com.liskovsoft.youtubeapi.search.v2.gen.SearchResult
import com.liskovsoft.youtubeapi.search.v2.gen.getChannels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The channels of a search (see SearchService2.getChannelsByName): the blocked channels get their ids and avatars from them
 */
@RunWith(RobolectricTestRunner::class)
class SearchChannelsTest {
    @Before
    fun setUp() {
        // fix issue: No password supplied for PKCS#12 KeyStore
        // https://github.com/robolectric/robolectric/issues/5115
        System.setProperty("javax.net.ssl.trustStoreType", "JKS")

        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().context)
        RetrofitOkHttpHelper.disableCompression = true
    }

    @Test
    fun theChannelLockupIsFoundNotTheVideos() {
        val channels = MockUtils.mockWithGson(SearchLockupsApiMock::class.java).getSearchResult("").execute().body()!!.getChannels()

        assertEquals(1, channels.size)
        assertEquals(CHANNEL_ID, channels[0].channelId)
        assertEquals("Fexl", channels[0].title)
        // Whatever its host (yt3 is served as yt4)
        assertTrue(channels[0].cardImageUrl, channels[0].cardImageUrl.startsWith("https://") && channels[0].cardImageUrl.contains(AVATAR))
    }

    /**
     * Found nothing, not failed (null): the resolver doesn't search again at once
     */
    @Test
    fun noResultsIsNoChannels() {
        assertEquals(emptyList<Any>(), Gson().fromJson("{}", SearchResult::class.java).getChannels())
    }

    private companion object {
        // The lockup of type LOCKUP_CONTENT_TYPE_CHANNEL in search/2026.10.05_search_lockups.json
        const val CHANNEL_ID = "UCFlnKDqG512KkbDvPa2ybRw"
        const val AVATAR = "/w3Oa__hfvRprwBe7p2MscdrOgMR73mP8KrPw7nGQBvdyWsESjESy4OnshuKYOv7mEn3dZ_-shw="
    }
}
