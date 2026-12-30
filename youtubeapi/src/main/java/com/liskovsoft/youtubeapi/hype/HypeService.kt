package com.liskovsoft.youtubeapi.hype

import com.google.gson.JsonObject
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.rx.RxHelper
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.websignin.WebRequests
import com.liskovsoft.youtubeapi.websignin.WebSession
import com.liskovsoft.youtubeapi.websignin.WebSignInService
import io.reactivex.Observable
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * YouTube lets the account hype the video now. For HypeService only: made by its check, sent once.
 */
class HypeOffer internal constructor(
    internal val account: Account,
    internal val client: AppClient,
    internal val params: String
) {
    internal val isUsed = AtomicBoolean()
}

/**
 * The answer to a Hype never came or says nothing known: it may have counted, so it isn't to be sent again blindly
 */
class HypeUnknownException internal constructor(message: String, cause: Throwable?) : IllegalStateException(message, cause)

/**
 * Hype: up to three times a week a viewer gives a video of a smaller channel points, for good. Only the website and the phone apps have
 * it, so its requests go with the account's web sign-in (see WebSignInService).
 */
object HypeService {
    private val TAG = HypeService::class.java.simpleName

    /**
     * Whether YouTube offers the account a Hype of the video. Changes nothing.
     * Fails with why it doesn't.
     */
    @JvmStatic
    fun getOfferObserve(account: Account, videoId: String): Observable<HypeOffer> = RxHelper.fromCallable { getOffer(account, videoId) }

    /**
     * Sends the Hype: one of the account's of the week, and it can't be taken back. Never by itself again (see HypeUnknownException).
     * Gives YouTube's answer, e.g. the points of the video.
     */
    @JvmStatic
    fun sendObserve(offer: HypeOffer): Observable<String> = RxHelper.fromCallable { send(offer) }

    private fun getOffer(account: Account, videoId: String): HypeOffer {
        val session = getSession(account)
        val fields = JsonObject().apply {
            addProperty("videoId", videoId)
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
        }

        // The desktop site has it in the video's menu, the mobile one on a card under the video
        for (client in listOf(AppClient.WEB, AppClient.MWEB)) {
            val next = WebRequests.post(session, WebSignInService.getPageId(account), client, "next", fields)

            if (WebRequests.isLoggedOut(next)) {
                throw IllegalStateException(RetrofitHelper.withHost("The web sign-in has ended: sign in again", WebRequests.getHost(client)))
            }

            HypeParser.findOffer(next)?.let { return HypeOffer(account, client, it) }

            Log.d(TAG, "No Hype on %s. Its parts: %s", client.clientName, HypeParser.findHypeNames(next))
        }

        throw IllegalStateException("YouTube doesn't offer a Hype for this video")
    }

    private fun send(offer: HypeOffer): String {
        val session = getSession(offer.account)

        check(offer.isUsed.compareAndSet(false, true)) { "This Hype was sent already" }

        val fields = JsonObject().apply { addProperty("params", offer.params) }
        val answer = try {
            WebRequests.post(session, WebSignInService.getPageId(offer.account), offer.client, "pdg/get_pdg_buy_flow", fields, isOnce = true)
        } catch (e: IllegalStateException) {
            // Only YouTube's refusal and a connection never made (refused, or without the address) say it didn't count. The answer may have
            // been lost on its way, or not understood, once the Hype was sent (those have a cause), or the server failed as it counted it.
            val cause = e.cause
            val isUnknown = (cause != null && cause !is UnknownHostException) || e.message.orEmpty().startsWith("HTTP 5")
            throw if (isUnknown) HypeUnknownException(e.message.orEmpty(), e) else e
        }

        val award = HypeParser.parseAward(answer)

        if (!award.isSent) {
            Log.e(TAG, "A Hype's answer without points. Its parts: %s", HypeParser.findHypeNames(answer))
            val host = WebRequests.getHost(offer.client)
            award.message?.let { throw IllegalStateException(RetrofitHelper.withHost(it, host)) }
            throw HypeUnknownException(RetrofitHelper.withHost("answer without points", host), null)
        }

        return award.text
    }

    private fun getSession(account: Account): WebSession =
        WebSignInService.getSession(account) ?: throw IllegalStateException("The account isn't signed in on the web")
}
