package com.liskovsoft.youtubeapi.next.v2

import android.os.SystemClock
import com.liskovsoft.googlecommon.common.helpers.NextExchanges
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.sharedutils.rx.RxHelper
import retrofit2.Call
import retrofit2.Response
import java.util.concurrent.atomic.AtomicLong

/**
 * A video's /next refused as automated queries, asked again three ways at once to tell what is refused, each recorded with its
 * purpose (see NextExchanges): unchanged, the control; with the client's name and version in headers, which the TV /player sends and
 * the TV /next doesn't; and without the account. Their answers are only recorded: the load goes on as it would without them.
 *
 * The refusal is Google's "Sorry... your computer or network may be sending automated queries" page: HTTP 403 with an HTML page
 * after the server held the request 7.5-10 s. YA5NJ51X 2026-12-10/11: all 151 metadata /next in 30 h refused or dropped, while the TV
 * /player on the same host and account answered every time. PEXG2QKG 2026-12-12: 5 of its /next refused, while the web client's /next
 * without the account (the info cards) answered at once, once on the same connection. Neither could tell the account, the request and
 * the network apart. A plain retry 11 s after a refusal passed there too: the control tells one that passed by itself from one a change
 * let through.
 */
internal object NextRefusalProbes {
    /**
     * At most once in this long: a network refused for good would send three requests more for every one refused
     */
    private const val INTERVAL_MS = 5 * 60_000L
    private val lastStartMs = AtomicLong(-1)

    /**
     * Runs each probe: in the background, a test's at once
     */
    @Volatile
    internal var runner: (Runnable) -> Unit = { RxHelper.runAsync(it) }

    /**
     * The answer is the "Sorry" page: HTTP 403 with an HTML page, not YouTube's JSON error. Its text isn't read: it may be in the
     * user's language.
     */
    fun isRefusedAsAutomated(response: Response<*>?): Boolean {
        return response != null && response.code() == 403 && response.errorBody()?.contentType()?.subtype == "html"
    }

    /**
     * When the answer is a refusal as automated queries, and none was probed in the last 5 minutes, asks its request again three ways
     * in the background
     *
     * @param videoId the video it's of, recorded with each
     * @param request makes the refused request again
     * @param withClientHeaders makes it with the client's name and version in headers
     */
    fun <T> probeIfRefused(response: Response<*>?, videoId: String?, request: () -> Call<T>, withClientHeaders: () -> Call<T>) {
        if (!isRefusedAsAutomated(response) || !tryStart()) {
            return
        }

        // The account it was asked with: its thread's own (see RetrofitOkHttpHelper#callWithAuthHeaders), else the selected one's
        val authHeaders = RetrofitOkHttpHelper.getRequestAuthHeaders().toMap()

        probe(NextExchanges.PURPOSE_PROBE_SAME, videoId, authHeaders, request)
        probe(NextExchanges.PURPOSE_PROBE_CLIENT_HEADERS, videoId, authHeaders, withClientHeaders)

        // Asked signed out, the refused one was already
        if (authHeaders.isNotEmpty()) {
            probe(NextExchanges.PURPOSE_PROBE_SIGNED_OUT, videoId, emptyMap(), request)
        }
    }

    internal fun resetForTesting() {
        lastStartMs.set(-1)
    }

    private fun tryStart(): Boolean {
        val nowMs = SystemClock.elapsedRealtime()
        val lastMs = lastStartMs.get()

        return (lastMs < 0 || nowMs - lastMs >= INTERVAL_MS) && lastStartMs.compareAndSet(lastMs, nowMs)
    }

    private fun <T> probe(purpose: String, videoId: String?, authHeaders: Map<String, String>, request: () -> Call<T>) {
        runner(Runnable {
            try {
                RetrofitOkHttpHelper.callWithAuthHeaders(authHeaders) {
                    NextExchanges.purpose(purpose, videoId) { RetrofitHelper.get(request()) }
                }
            } finally {
                // Its failure is no one's to take: left on the pooled thread, it would be the reason of a load there that got nothing
                // without a request (see RetrofitHelper#takeNoAnswerReason), e.g. a section failing with this "HTTP 403"
                RetrofitHelper.takeNoAnswerReason()
            }
        })
    }
}
