package com.liskovsoft.youtubeapi.app

import android.os.SystemClock
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.sharedutils.rx.RxHelper
import com.liskovsoft.youtubeapi.app.potoken.PoTokenService
import com.liskovsoft.youtubeapi.app.potokennp2.WebPoTokenProvider
import com.liskovsoft.youtubeapi.app.potokennp2.TvPoTokenProvider
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenResult
import com.liskovsoft.youtubeapi.app.potokennp2.core.describePoTokenFailure
import com.liskovsoft.youtubeapi.app.potokennp2.core.describeResponseCode
import com.liskovsoft.youtubeapi.app.potokennp2.core.findResponseCodeError
import com.liskovsoft.youtubeapi.app.potokennp2.core.isNetworkFailure
import com.liskovsoft.youtubeapi.app.potokennp2.misc.selectFactory
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper
import com.liskovsoft.youtubeapi.service.internal.KeptTokens
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/**
 * PoTokenType
 *
 * `CONTENT` A poToken generated from videoId.
 * Used in DASH/SABR requests (e.g. `pot` param).
 * Previously used in player requests.
 *
 * `SESSION` A poToken generated from visitorData.
 * Usage is unknown. Previously used in DASH/SABR requests (e.g. `pot` param).
 */
internal object PoTokenGate {
    /**
     * Why the TV poToken is made, in the detail of its stage (see getTvPotMakeReason)
     */
    const val MADE_NONE_YET = "none yet"
    const val MADE_EXPIRED = "expired"
    const val MADE_FAILED_BEFORE = "failed before"
    const val MADE_ACCOUNT_SWITCH = "account switch"
    const val MADE_VIDEO_FAILED = "video failed"
    const val MADE_RESET = "reset"
    /**
     * How a fetch's poToken was got, last in the detail of its stage (see getPoToken). The one in use isn't timed: a client's attempt
     * that needs one and has no stage of it sent the one in use.
     */
    const val TAKEN_MADE = "made"
    const val TAKEN_KEPT = "kept"
    const val TAKEN_REFRESHED = "refreshed"
    /**
     * Made by another call: e.g. the one started ahead of the fetch, or the warm-up's. Waited for, when its stage took time.
     */
    const val TAKEN_FROM_ANOTHER = "from another call"
    /**
     * The server rejected this run's TV token (see rejectPoToken): the request goes without one
     */
    const val TAKEN_REJECTED = "rejected"
    /**
     * None: "none: " and why (see describePoTokenFailure)
     */
    const val TAKEN_NONE = "none"
    /**
     * The video's fetch couldn't make one before: it isn't tried again for it for a while (see isTvPotFailedFor). With why, when that's
     * known: "failed for this video, http_429"
     */
    const val CAUSE_FAILED_FOR_VIDEO = "failed for this video"
    const val CAUSE_ANOTHER_FAILED = "another call's failed"
    /**
     * Still being made as the start had waited START_WAIT_MS for it: this client's attempt goes without one (see awaitTvPoToken)
     */
    const val CAUSE_STILL_BEING_MADE = "still being made"
    /**
     * BotGuard couldn't reach its servers in the last attempts: the TV token isn't waited for (see TvPoTokenProvider#isCoolingDown)
     */
    const val CAUSE_CANT_CONNECT = "BotGuard can't connect"
    /**
     * A make failed on its network, or was refused by BotGuard's server, a while ago (see PoTokenBackoff): none is made till its backoff
     * ends, the failure after it, e.g. "backed off, TLS failed (www.google.com)"
     */
    const val CAUSE_BACKED_OFF = "backed off"
    private const val STAGE = "poToken"
    /**
     * Of each thread, the last poToken whose making failed on its connection or was answered with an HTTP error (see timePoToken), till
     * it's taken (see takePoTokenRequestFailure)
     */
    private val mRequestFailure = ThreadLocal<Throwable>()
    private var mWebPoToken: PoTokenResult? = null
    /**
     * Set by the poToken made ahead of a fetch's request too, on its own thread (see isPoTokenToMake)
     */
    @Volatile
    private var mTvPoToken: PoTokenResult? = null
    private var mCacheResetTimeMs: Long = -1
    private var mTvCacheResetTimeMs: Long = -1
    private const val CACHE_RESET_TIME_MS = 60_000
    /**
     * The server rejected the TV poToken (see rejectPoToken): the TV client goes on without one till the app restarts
     */
    @Volatile
    private var mTvPotRejected = false
    /**
     * The video whose fetch the TV poToken couldn't be made for: the fetch doesn't try again (e.g. for the decipher after the request),
     * the next video's does, and the video's own does after TV_POT_FAILED_MS (see isTvPotFailedFor). Not for a make that failed on its
     * network, which backs off by itself (see PoTokenBackoff).
     */
    @Volatile
    private var mTvPotFailedVideoId: String? = null
    /**
     * When it failed, in the time of SystemClock#elapsedRealtime, -1 for not known
     */
    @Volatile
    private var mTvPotFailedAtMs: Long = -1
    /**
     * Why it failed (see describePoTokenFailure), null for not known
     */
    @Volatile
    private var mTvPotFailedCause: String? = null
    /**
     * A fetch and the reloads its error fixes start within seconds take the failure. Later it's tried again: Y7WXTSR6 #2 #3, a video
     * resumed after days, whose make failed as the network came up, was reloaded with "failed for this video" till it was given up.
     */
    internal const val TV_POT_FAILED_MS = 60_000L
    /**
     * A video start waits this long for a TV poToken being made, then asks for its formats without one: the server serves the TV client
     * without one at first (EV8S1ENN's 52 fetches and N888ND4C's starts all played so), and the app has the streams fetched again with
     * it once it's made, when the server asks for one (see electriceel's VideoLoaderController#refreshMissingToken). 22 starts waited
     * 1-14.5 s, on boxes busy with their own start: QM1N1TZH 14.5 s, 4BHEPKH4 7.9 s, KERE6R1E 7.6 s, PK59ZH6J 2.7-7.3 s, YC5SSART 4.5 s.
     *
     * Only one near the video's beginning (see setStartWithoutPoToken): without a token the server gives its first 50 s or so. Resumed
     * at 0:41, 1:10, 2:35 and 4:02, it was refused at its first segments, and reloaded with a token made anew. Nor a live stream's (see
     * awaitInFull), stopped after 50 s for another client's.
     */
    internal const val START_WAIT_MS = 1_000L
    private const val WAIT_POLL_MS = 50L
    /**
     * Of a fetch's thread, the clients that go without the TV poToken still being made (see awaitTvPoToken): all their attempts send goes
     * without, whenever the token comes, as an attempt has the same one in all it sends. An answer passed over for the next client's may
     * be played after all (see VideoInfoService#firstPlayable). Till the fetch ends (see onFetchEnded).
     */
    private val mClientsWithout = ThreadLocal<Set<AppClient>>()
    /**
     * Of a fetch's thread: it waits for the TV poToken in full (see awaitInFull). Till the fetch ends.
     */
    private val mIsAwaitedInFull = ThreadLocal<Boolean>()
    /**
     * The video whose start may go without the TV poToken, null for none (see setStartWithoutPoToken)
     */
    @Volatile
    private var mStartWithoutVideoId: String? = null
    /**
     * Of resetTvCache: a make that ran as the cache was reset and failed doesn't mark its video (Y7WXTSR6 #3: a fetch 1.0 s in had its
     * token reset by the error's fix, marked the video 0.3 s later, and the fix's reload then went without one)
     */
    @Volatile
    private var mTvCacheResets = 0
    /**
     * Why there's no TV poToken, when it's for another reason than none being made yet
     */
    @Volatile
    private var mTvPotMissingReason: String? = null
    private val mTvBackoff = PoTokenBackoff()
    private val mWebBackoff = PoTokenBackoff()
    /**
     * A make that failed on its connection, not told to the app yet (see takeNetworkFailure)
     */
    private val mNetworkFailureToTell = AtomicReference<String?>()

    init {
        WebPoTokenProvider.poTokenFactory = selectFactory()
    }

    private fun getWebContentPoToken(videoId: String): String? {
        if (mWebPoToken?.videoId == videoId && !WebPoTokenProvider.isPotExpired()) {
            return mWebPoToken?.playerRequestPoToken
        }

        mWebPoToken = makeWebPoToken(videoId)

        return mWebPoToken?.playerRequestPoToken
    }

    private fun getWebSessionPoToken(): String? {
        return if (WebPoTokenProvider.isPotSupported()) {
            if (mWebPoToken == null)
                mWebPoToken = makeWebPoToken("")
            mWebPoToken?.streamingDataPoToken
        } else null
    }

    /**
     * While a make that failed backs off (see PoTokenBackoff), what it failed with is thrown again at once: the web clients can't stream
     * without theirs, so the client's attempt fails as the make did (another client is asked, see VideoInfoService#WebPoTokenFailure),
     * without the make's wait.
     *
     * @param videoId empty for the session's
     */
    private fun makeWebPoToken(videoId: String): PoTokenResult? {
        if (!WebPoTokenProvider.isPotSupported()) {
            return null
        }

        mWebBackoff.errorIfOn()?.let { throw it }

        try {
            return WebPoTokenProvider.getPoToken(videoId)?.also { mWebBackoff.onMade() }
        } catch (e: RuntimeException) {
            onMakeFailed(mWebBackoff, e)
            throw e
        }
    }

    /**
     * One that failed on its network, or that the server answered with an error, backs off (see PoTokenBackoff). Only one that couldn't
     * connect is told to the app (see takeNetworkFailure): what it says is that the network can't connect.
     */
    internal fun onMakeFailed(backoff: PoTokenBackoff, error: Throwable) {
        val responseError = findResponseCodeError(error)

        if (responseError == null && !isNetworkFailure(error)) {
            return
        }

        val cause = describePoTokenFailure(error)
        backoff.onFailed(cause, error, responseError?.retryAfterMs ?: 0)

        if (ConnectionErrors.isConnectionError(error)) {
            mNetworkFailureToTell.set(cause)
        }
    }

    private fun backedOff(backoff: PoTokenBackoff): String = none("$CAUSE_BACKED_OFF, ${backoff.cause}")

    /**
     * How long ago the TV poToken was made (see TvPoTokenProvider#getAgeMs), -1 for not known
     */
    @JvmStatic
    fun getPoTokenAgeMs(poToken: String): Long = TvPoTokenProvider.getAgeMs(poToken) ?: -1

    /**
     * The one the client's last call took, valid: nothing is made (see isTvPotMissing, getWebContentPoToken)
     */
    private fun isPoTokenInUse(client: AppClient, videoId: String?): Boolean = when {
        client.isWebPotRequired -> if (videoId != null) mWebPoToken?.videoId == videoId && !WebPoTokenProvider.isPotExpired()
            else WebPoTokenProvider.isPotSupported() && mWebPoToken != null
        client.isTvPotRequired -> !isTvPotMissing()
        else -> false
    }

    /**
     * The living room (TV) client uses its own BotGuard config (request key and challenge from tv_config)
     *
     * @param videoId of the fetch that wants it, null for none (e.g. the warm-up)
     * @param awaitingClient the client whose attempt waits for it, null for a call that nothing waits for (e.g. ahead of the fetch)
     * @return the token, and how it was got (see the TAKEN_ constants)
     */
    private fun getTvPoToken(videoId: String?, awaitingClient: AppClient?): Pair<String?, String> {
        // The TV poToken is a session one (not bound to the video id). Missing when the fetch asked, another call took one meanwhile.
        if (!isTvPotMissing()) {
            return mTvPoToken?.playerRequestPoToken to TAKEN_FROM_ANOTHER
        }

        if (isTvPotFailedFor(videoId)) {
            return null to none(mTvPotFailedCause?.let { "$CAUSE_FAILED_FOR_VIDEO, $it" } ?: CAUSE_FAILED_FOR_VIDEO)
        }

        // One made in the background since (see TvPoTokenProvider#retryAfterCooldown) is taken all the same
        if (mTvBackoff.isOn() && TvPoTokenProvider.currentResult() == null) {
            return null to backedOff(mTvBackoff)
        }

        return if (videoId != null && awaitingClient != null && canStartWithout())
            awaitTvPoToken(videoId, awaitingClient)
        else
            makeTvPoToken(videoId)
    }

    /**
     * Not after the server or the video failed the one before: the formats are fetched again for the new one
     */
    private fun canStartWithout(): Boolean = when (getTvPotMakeReason()) {
        null, MADE_VIDEO_FAILED, MADE_RESET -> false
        // None is made without it: told at once
        else -> WebPoTokenProvider.isWebViewSupported()
    }

    /**
     * Made on a thread of its own, or by the call that makes one already. The start of a video that may go without one (see
     * setStartWithoutPoToken) doesn't wait for it past START_WAIT_MS, any other fetch does (e.g. the next video's, fetched ahead: its
     * streams have the token from the first request).
     */
    private fun awaitTvPoToken(videoId: String, client: AppClient): Pair<String?, String> {
        val fork = FetchStages.fork()
        val make = FutureTask { fork.run { makeTvPoToken(videoId) } }
        RxHelper.runAsync(make)
        val calledMs = SystemClock.elapsedRealtime()

        while (true) {
            try {
                return make.get(WAIT_POLL_MS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                val startBeganMs = FormatInfoWrapper.getStartBeganMs()

                if (videoId == mStartWithoutVideoId && mIsAwaitedInFull.get() != true
                    && startBeganMs >= 0 && SystemClock.elapsedRealtime() - maxOf(calledMs, startBeganMs) >= START_WAIT_MS) {
                    goWithout(client)
                    return null to none(CAUSE_STILL_BEING_MADE)
                }
            } catch (e: InterruptedException) {
                // The fetch is given up: nobody waits for its token
                Thread.currentThread().interrupt()
                goWithout(client)
                return null to none(CAUSE_STILL_BEING_MADE)
            } catch (e: ExecutionException) {
                return null to none(describePoTokenFailure(e.cause ?: e))
            }
        }
    }

    /**
     * This thread's fetch ended: the next one takes the poToken made meanwhile (see mClientsWithout)
     */
    @JvmStatic
    fun onFetchEnded() {
        mClientsWithout.remove()
        mIsAwaitedInFull.remove()
    }

    /**
     * See ServiceManager#setStartWithoutPoToken
     */
    @JvmStatic
    fun setStartWithoutPoToken(videoId: String?) {
        mStartWithoutVideoId = videoId
    }

    /**
     * On this fetch's thread, the client's attempt went without the poToken still being made (see awaitTvPoToken), and its answer needs
     * one after all: asked again, it waits for the token however long that takes
     *
     * @return false when it didn't go without one
     */
    @JvmStatic
    fun awaitInFull(client: AppClient): Boolean {
        if (!isWithout(client)) {
            return false
        }

        mClientsWithout.set(mClientsWithout.get().orEmpty() - client)
        mIsAwaitedInFull.set(true)

        return true
    }

    private fun goWithout(client: AppClient) {
        mClientsWithout.set(mClientsWithout.get().orEmpty() + client)
    }

    /**
     * On this fetch's thread, the client's attempt goes without the poToken (see awaitTvPoToken)
     */
    private fun isWithout(client: AppClient): Boolean = mClientsWithout.get().orEmpty().contains(client)

    /**
     * The TV poToken is made: the next fetch has it, waiting for nothing
     */
    @JvmStatic
    fun isPoTokenReady(client: AppClient?): Boolean =
        client != null && client.isTvPotRequired && !mTvPotRejected && TvPoTokenProvider.currentResult() != null

    private fun makeTvPoToken(videoId: String?): Pair<String?, String> {
        val resetsBefore = mTvCacheResets
        val taken = TvPoTokenProvider.getPoToken()
        val poToken = taken.result
        mTvPoToken = poToken
        keepTvPotFailure(videoId, taken, resetsBefore)
        mTvPotMissingReason = if (poToken == null) MADE_FAILED_BEFORE else null

        if (poToken != null) {
            mTvBackoff.onMade()
        } else if (taken.source != TvPoTokenProvider.Source.WAITED) {
            // Another call's that failed (WAITED) backs off by that call
            taken.error?.let { onMakeFailed(mTvBackoff, it) }
        }

        return poToken?.playerRequestPoToken to describeTaken(taken)
    }

    /**
     * The TV poToken couldn't be made for the video's fetch less than TV_POT_FAILED_MS ago
     */
    private fun isTvPotFailedFor(videoId: String?): Boolean {
        val failedAtMs = mTvPotFailedAtMs

        return videoId != null && videoId == mTvPotFailedVideoId
                && (failedAtMs < 0 || SystemClock.elapsedRealtime() - failedAtMs < TV_POT_FAILED_MS)
    }

    /**
     * @param resetsBefore of the time the call began (see mTvCacheResets)
     */
    private fun keepTvPotFailure(videoId: String?, taken: TvPoTokenProvider.Taken, resetsBefore: Int) {
        val isFailed = taken.result == null && taken.error?.let { isNetworkFailure(it) } != true && mTvCacheResets == resetsBefore

        if (!isFailed) {
            clearTvPotFailure()
            return
        }

        mTvPotFailedAtMs = SystemClock.elapsedRealtime()
        mTvPotFailedCause = taken.cause ?: taken.error?.let { describePoTokenFailure(it) }
        mTvPotFailedVideoId = videoId
    }

    private fun clearTvPotFailure() {
        mTvPotFailedVideoId = null
        mTvPotFailedAtMs = -1
        mTvPotFailedCause = null
    }

    internal fun describeTaken(taken: TvPoTokenProvider.Taken): String = when (taken.source) {
        TvPoTokenProvider.Source.MADE -> TAKEN_MADE
        TvPoTokenProvider.Source.KEPT -> TAKEN_KEPT
        TvPoTokenProvider.Source.REFRESHED -> TAKEN_REFRESHED
        TvPoTokenProvider.Source.VALID -> TAKEN_FROM_ANOTHER
        TvPoTokenProvider.Source.WAITED -> if (taken.result != null) TAKEN_FROM_ANOTHER else none(CAUSE_ANOTHER_FAILED)
        TvPoTokenProvider.Source.NONE -> none(taken.cause)
    }

    private fun none(cause: String?): String = if (cause != null) "$TAKEN_NONE: $cause" else TAKEN_NONE

    /**
     * A stage of the fetch open on this thread, its detail ended with how the token was got
     *
     * @param isBackedOff a failure is the one a make failed with a while ago, thrown again (see makeWebPoToken)
     */
    private fun timePoToken(detail: String?, isBackedOff: Boolean = false, take: () -> Pair<String?, String>): String? {
        val span = FetchStages.begin(STAGE)
        var endDetail: String? = null

        try {
            val (poToken, how) = take()
            endDetail = if (detail != null) "$detail, $how" else how
            return poToken
        } catch (e: RuntimeException) {
            // A BotGuard request that couldn't connect says so, e.g. "refused" (see PoTokenWebView#keepInitError), with its host when
            // the exception names it: "TLS failed (www.google.com)". One the server refused too: "http_429 (www.youtube.com)".
            val failure = ConnectionErrors.describeWithHost(e) ?: describePoTokenFailure(e)
            endDetail = if (isBackedOff) "$CAUSE_BACKED_OFF, $failure" else failure

            // Kept for the fetch: only a web client's own poToken couldn't be got (see VideoInfoService#WebPoTokenFailure)
            if (ConnectionErrors.isConnectionError(e) || findResponseCodeError(e) != null) {
                mRequestFailure.set(e)
            }

            throw e
        } finally {
            span.end(endDetail)
        }
    }

    /**
     * The last poToken whose making failed on its connection, or was answered with an HTTP error, on this thread (see timePoToken), taken
     * once, null for none: a client's attempt that threw it tells its own poToken's failure from its request's (see
     * VideoInfoService#firstInfoWith)
     */
    @JvmStatic
    fun takePoTokenRequestFailure(): Throwable? {
        val failure = mRequestFailure.get()
        mRequestFailure.remove()

        return failure
    }

    /**
     * Of a poToken's failure (see takePoTokenRequestFailure), the error BotGuard's server answered with, e.g. "HTTP 429
     * (www.youtube.com)". Null for another failure.
     */
    @JvmStatic
    fun describeHttpError(error: Throwable): String? = describeResponseCode(error)

    /**
     * Should be passed to the player request: tvAppInfo.livingRoomPoTokenId
     */
    @JvmStatic
    fun getLivingRoomPoTokenId(client: AppClient): String? =
        if (client.isTvPotRequired && !mTvPotRejected && !isWithout(client)) TvPoTokenProvider.livingRoomPoTokenId else null

    /**
     * Timed as a stage of the fetch open on this thread (see FetchStages), its detail the client, why the TV one is made, and how it
     * was got (see the TAKEN_ constants). The one in use isn't timed.
     */
    @JvmStatic
    @JvmOverloads
    fun getPoToken(client: AppClient, videoId: String? = null): String? = getPoToken(client, videoId, true)

    /**
     * As getPoToken, on a thread nothing waits for: made to its end, however long that takes
     */
    fun makePoTokenAhead(client: AppClient, videoId: String?): String? = getPoToken(client, videoId, false)

    private fun getPoToken(client: AppClient, videoId: String?, isAwaited: Boolean): String? {
        releaseOtherProviders(client)
        return when {
            client.isWebPotRequired -> {
                val take = { if (videoId != null) getWebContentPoToken(videoId) else getWebSessionPoToken() }

                if (isPoTokenInUse(client, videoId)) take() else timePoToken(client.name, mWebBackoff.isOn()) {
                    take().let { it to if (it != null) TAKEN_MADE else none(WebPoTokenProvider.getUnsupportedCause()) }
                }
            }
            client.isTvPotRequired -> when {
                mTvPotRejected -> {
                    FetchStages.mark(STAGE, "${client.name}, $TAKEN_REJECTED")
                    null
                }
                isWithout(client) -> null
                isPoTokenInUse(client, videoId) -> mTvPoToken?.playerRequestPoToken
                // The request goes without one at once, as it would after waiting for an attempt that fails (EV8S1ENN: 52 of 52 fetches
                // waited 0.61-20 s for one, and requested without it)
                TvPoTokenProvider.isCoolingDown() -> {
                    FetchStages.mark(STAGE, "${client.name}, ${none(describeCooldown())}")
                    null
                }
                else -> timePoToken(FormatInfoWrapper.warmUpDetail(FormatInfoWrapper.WARM_UP_POTOKEN, getTvPotDetail(client))) {
                    getTvPoToken(videoId, if (isAwaited) client else null)
                }
            }
            else -> null
        }
    }

    /**
     * E.g. "BotGuard can't connect (TLS failed, interpreter www.google.com)"
     */
    private fun describeCooldown(): String = TvPoTokenProvider.cooldownCause?.let { "$CAUSE_CANT_CONNECT ($it)" } ?: CAUSE_CANT_CONNECT

    private fun getTvPotDetail(client: AppClient): String {
        val reason = if (WebPoTokenProvider.isWebViewSupported()) getTvPotMakeReason() else null

        return if (reason != null) "${client.name}, $reason" else client.name
    }

    /**
     * Why the TV poToken is to be made: a start waits for that. Null when there's one to take.
     */
    internal fun getTvPotMakeReason(): String? {
        if (TvPoTokenProvider.currentResult() != null) {
            return null
        }

        return if (mTvPoToken != null) MADE_EXPIRED else mTvPotMissingReason ?: MADE_NONE_YET
    }

    /**
     * The client's poToken would be made for the video (see getPoToken), and isn't bound to it: it can be made ahead of the request. Not
     * while a make that failed backs off (see PoTokenBackoff), nor while BotGuard can't connect (see
     * TvPoTokenProvider#isCoolingDown): none is made then.
     */
    @JvmStatic
    fun isPoTokenToMake(client: AppClient, videoId: String?): Boolean {
        return client.isTvPotRequired && !mTvPotRejected && !TvPoTokenProvider.isCoolingDown() && WebPoTokenProvider.isWebViewSupported()
                && isTvPotMissing() && !isTvPotFailedFor(videoId) && !mTvBackoff.isOn()
    }

    /**
     * A fetch would wait for it being made: not when one kept by a run before is taken, nor while a make that failed
     * backs off (see PoTokenBackoff) or BotGuard can't connect (see TvPoTokenProvider#isCoolingDown), when the app's fetch at the
     * click and its prefetch of the next video wait for nothing (EV8S1ENN: the fetch began only once the player screen was up,
     * +181-530 ms on every start). Asked on the main thread: whether the WebView is supported is asked last, the first time loads it.
     */
    @JvmStatic
    fun isPoTokenToWaitFor(client: AppClient): Boolean =
        client.isTvPotRequired && !mTvPotRejected && !TvPoTokenProvider.isCoolingDown() && isTvPotMissing()
                && TvPoTokenProvider.currentResult() == null && !TvPoTokenProvider.hasKeptToTake() && !mTvBackoff.isOn()
                && WebPoTokenProvider.isWebViewSupported()

    /**
     * The TV poToken's make can't connect: BotGuard's cooldown (see TvPoTokenProvider#isCoolingDown), or a backoff for a failure of its
     * connection that isn't a timeout (refused, unreachable, TLS failed, a name not resolved, see PoTokenBackoff). Made again at once, it
     * fails the same way: 7R8WXK5J #1, the warm-up's BotGuard request to www.google.com refused 4-5 s before the fix made it again. A
     * timeout may be the box's, busy after its start, and a make again went through (JP3QJBR5 #1: "backed off, timeout").<br/>
     * Or BotGuard's server answered it with an error (e.g. HTTP 429), while that backs off: none is made till then, and the client
     * reloaded would have no token again.
     */
    @JvmStatic
    fun isTvMakeUnreachable(): Boolean {
        if (TvPoTokenProvider.isCoolingDown())
            return true

        val error = mTvBackoff.errorIfOn() ?: return false

        if (findResponseCodeError(error) != null)
            return true

        val description = ConnectionErrors.describe(error)

        return description != null && description != ConnectionErrors.TIMED_OUT
    }

    /**
     * A poToken make that couldn't connect since this was last asked, e.g. "TLS failed (www.google.com)": it isn't made again for a
     * while (see PoTokenBackoff). Null for none.
     */
    @JvmStatic
    fun takeNetworkFailure(): String? = mNetworkFailureToTell.getAndSet(null)

    /**
     * Or made again in the background (see refreshPoToken): the new one is taken
     */
    internal fun isTvPotMissing() =
        mTvPoToken == null || TvPoTokenProvider.isPotExpired() || mTvPoToken !== TvPoTokenProvider.currentResult()

    /**
     * The TV poToken in use expires soon: it's made again in the background while it's still used (see refreshPoToken)
     */
    @JvmStatic
    fun isPoTokenToRefresh(client: AppClient): Boolean {
        return client.isTvPotRequired && !mTvPotRejected && WebPoTokenProvider.isWebViewSupported() && mTvPoToken != null
                && TvPoTokenProvider.isPotExpiring()
    }

    /**
     * In how long isPoTokenToRefresh says so for the client's poToken in use, null for none in use
     */
    @JvmStatic
    fun getPoTokenRefreshDelayMs(client: AppClient): Long? =
        if (client.isTvPotRequired && !mTvPotRejected && mTvPoToken != null) TvPoTokenProvider.getRefreshDelayMs() else null

    /**
     * BotGuard couldn't connect, and the cooldown's time is up: the TV poToken is made in the background, as a refresh is (see
     * TvPoTokenProvider#retryAfterCooldown)
     */
    @JvmStatic
    fun isPoTokenToRetry(client: AppClient): Boolean =
        client.isTvPotRequired && !mTvPotRejected && TvPoTokenProvider.isCooldownRetryDue() && WebPoTokenProvider.isWebViewSupported()

    /**
     * The TV poToken that expires soon is made again, while it's still used: the fetch that would wait for it after it expired then
     * doesn't. Or the one BotGuard couldn't connect for is made after the cooldown (see isPoTokenToRetry). Takes the time of making
     * one: not on the main thread.
     *
     * @param whenIdle runs the swap to the new one when no fetch runs
     */
    fun refreshPoToken(client: AppClient, whenIdle: (() -> Unit) -> Unit) {
        if (isPoTokenToRefresh(client)) {
            TvPoTokenProvider.refreshPoToken(whenIdle)
        } else if (isPoTokenToRetry(client)) {
            TvPoTokenProvider.retryAfterCooldown(whenIdle)
        }
    }

    /**
     * The SABR server rejected the client's poToken (attestation required): e.g. the WebView's BotGuard makes tokens it won't take.
     * Till the app restarts, the TV client goes on without one and without the living room token id, like before it had any.
     *
     * @return false when the client has no poToken to go on without (a web one is required, the TV one was rejected before)
     */
    @JvmStatic
    fun rejectPoToken(client: AppClient): Boolean {
        if (!client.isTvPotRequired || mTvPotRejected) {
            return false
        }

        mTvPotRejected = true
        mTvPoToken = null
        KeptTokens.clearTvPoToken()
        TvPoTokenProvider.reset()

        return true
    }

    @JvmStatic
    fun getColdStartPoToken(client: AppClient, videoId: String): String? =
        if (client.isWebPotRequired) PoTokenService.generateColdStartToken(videoId) else null

    @JvmStatic
    fun getVisitorData(client: AppClient): String? {
        return when {
            client.isWebPotRequired -> mWebPoToken?.visitorData
            client.isTvPotRequired -> if (mTvPotRejected || isWithout(client)) null else mTvPoToken?.visitorData
            else -> null
        }
    }

    @JvmStatic
    fun isPotSupported() = WebPoTokenProvider.isPotSupported()

    /**
     * See WebPoTokenProvider#isWebViewSupported
     */
    @JvmStatic
    fun isWebViewSupported() = WebPoTokenProvider.isWebViewSupported()

    @JvmStatic
    fun isPotExpired(client: AppClient): Boolean {
        return when {
            client.isWebPotRequired -> WebPoTokenProvider.isPotExpired()
            client.isTvPotRequired -> !mTvPotRejected && TvPoTokenProvider.isPotExpired()
            else -> false
        }
    }

    /**
     * After the client's video failed: its poToken may be why, so the next run doesn't take it either
     *
     * @return whether the client is worth asking again, with another one. Not without a WebView, where none is made: 089YZ04F #1, TV
     * was asked again and stopped at the same place 7.5 s later.
     */
    @JvmStatic
    fun resetCache(client: AppClient): Boolean {
        return when {
            !WebPoTokenProvider.isWebViewSupported() -> false
            client.isWebPotRequired -> resetWebCache()
            client.isTvPotRequired -> !mTvPotRejected && resetTvCache(MADE_VIDEO_FAILED).also { if (it) KeptTokens.clearTvPoToken() }
            else -> false
        }
    }

    /**
     * @param reason why the TV poToken is made after this, see getTvPotMakeReason
     */
    @JvmStatic
    fun resetCache(reason: String) {
        resetWebCache()
        resetTvCache(reason)
    }

    private fun resetWebCache(): Boolean {
        val currentTimeMs = System.currentTimeMillis()
        if (currentTimeMs < mCacheResetTimeMs)
            return false

        if (WebPoTokenProvider.isPotSupported()) {
            mWebPoToken = null
            WebPoTokenProvider.reset()
        }

        mCacheResetTimeMs = currentTimeMs + CACHE_RESET_TIME_MS

        return true
    }

    private fun resetTvCache(reason: String): Boolean {
        val currentTimeMs = System.currentTimeMillis()
        if (currentTimeMs < mTvCacheResetTimeMs)
            return false

        mTvCacheResets++
        mTvPoToken = null
        clearTvPotFailure()
        mTvPotMissingReason = reason
        TvPoTokenProvider.reset()

        mTvCacheResetTimeMs = currentTimeMs + CACHE_RESET_TIME_MS

        return true
    }

    /**
     * The WEB poToken's generator, a WebView kept for the token of each video, isn't used by the TV client. The TV one has none to
     * release: it's closed once its token is made (see TvPoTokenProvider#closeMinted). In the background: the TV fetch isn't held up by
     * the web token's lock or the main thread (see WebPoTokenProvider#releaseInBackground).
     */
    private fun releaseOtherProviders(client: AppClient) {
        if (client.isTvPotRequired) {
            WebPoTokenProvider.releaseInBackground()
        }
    }
}