package com.liskovsoft.googlecommon.common.helpers

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * A request that changes what YouTube recommends (a watch, a like, a subscription, a feedback) says when it was made, once it succeeds
 */
class AccountChangesTest {
    private var nowMs = 1_000L

    @Before
    fun setUp() {
        AccountChanges.reset()
        AccountChanges.clock = { nowMs }
    }

    @After
    fun tearDown() {
        AccountChanges.reset()
    }

    @Test
    fun aLikeIsAChange() {
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/like/like"))

        assertEquals(1_000L, AccountChanges.lastChangeTimeMs)
    }

    @Test
    fun aWatchIsAChange() {
        AccountChanges.onResponse(response("https://www.youtube.com/api/stats/watchtime?ns=yt&docid=abc"))
        nowMs = 2_000L
        AccountChanges.onResponse(response("https://s.youtube.com/api/stats/playback?ns=yt&docid=abc"))

        assertEquals(2_000L, AccountChanges.lastChangeTimeMs)
    }

    @Test
    fun aFeedbackAndASubscriptionAreChanges() {
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/feedback"))
        assertEquals(1_000L, AccountChanges.lastChangeTimeMs)

        nowMs = 3_000L
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/subscription/unsubscribe"))
        assertEquals(3_000L, AccountChanges.lastChangeTimeMs)
    }

    @Test
    fun aReadIsntAChange() {
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/browse"))
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/next"))
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/feedback/extra"))

        assertEquals(0L, AccountChanges.lastChangeTimeMs)
    }

    @Test
    fun aFailedRequestIsntAChange() {
        AccountChanges.onResponse(response("https://www.youtube.com/youtubei/v1/like/like", 403))

        assertEquals(0L, AccountChanges.lastChangeTimeMs)
    }

    private fun response(url: String, code: Int = 200): Response {
        return Response.Builder()
            .request(Request.Builder().url(url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("")
            .build()
    }
}
