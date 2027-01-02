package com.liskovsoft.youtubeapi.service.internal

import android.net.Uri
import android.os.SystemClock
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.cronet.CronetHostWarmUp
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.liskovsoft.sharedutils.okhttp.RequestScope
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.sharedutils.rx.RxHelper
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.app.PoTokenGate
import com.liskovsoft.youtubeapi.app.potokennp2.misc.isLowRamUnderPressure
import com.liskovsoft.youtubeapi.app.potokennp2.misc.isInBackground
import com.liskovsoft.youtubeapi.app.potokennp2.misc.isRefusedInBackground
import com.liskovsoft.youtubeapi.app.ReloadPlaybackGate
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.innertube.InnertubeService
import com.liskovsoft.youtubeapi.innertube.impl.MediaItemFormatInfoImpl
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItemFormatInfo
import com.liskovsoft.youtubeapi.videoinfo.V2.ClientAttempts
import com.liskovsoft.youtubeapi.videoinfo.V2.ClientAttempts.Attempt
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService
import com.liskovsoft.youtubeapi.videoinfo.V2.WarmUps
import io.reactivex.disposables.Disposable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal object FormatInfoWrapper {
    private val TAG = FormatInfoWrapper::class.java.simpleName
    /**
     * Its attempt, among the legacy clients' (see ClientAttempts)
     */
    private const val INNERTUBE_CLIENT = "INNERTUBE"
    private const val GOOGLEVIDEO_SUFFIX = ".googlevideo.com"
    private val HOST_LABEL = Regex("[A-Za-z0-9-]+")
    /**
     * The detail of the cached mark of a fetch that took the formats fetched ahead (see prefetchFormatInfo)
     */
    const val PREFETCHED = "prefetched"
    private val mCache = FormatInfoCache()
    /**
     * Of the cache, when the fetch running began (see FormatInfoCache#put). The fetches run one at a time, under the lock.
     */
    private var mFetchClears = 0
    /**
     * What the fetch of the formats fetched ahead left (see prefetchFormatInfo): the one in use when they are taken
     */
    private var mPrefetchedState: FetchState? = null
    private var mTryInnertubeFirst: Boolean = false
    private val mInnertubeResult = object { var isUnplayable: Boolean = false; var client: AppClient? = null }
    private val mInnertubeProvider: (String, String?) -> MediaItemFormatInfo? =
        { videoId, clickTrackingParams ->
            // A cached one was recorded when it was fetched
            val isCached = getCachedFormatInfo(videoId) != null
            // Of a request before: this attempt's is its own (see toAttempt)
            RetrofitHelper.takeConnectException()

            ClientAttempts.recordException(videoId, INNERTUBE_CLIENT) {
                getFormatInfoInnertube(videoId, clickTrackingParams)
            }.also {
                unlessSuperseded {
                    mInnertubeResult.isUnplayable = it?.isUnplayable ?: true
                    mInnertubeResult.client = it?.clientInfo as? AppClient
                    persistFormatInfoType(it)
                }

                if (!isCached) {
                    ClientAttempts.record(videoId, toAttempt(it))
                }
            }
        }
    private val mLegacyProvider: (String, String?) -> MediaItemFormatInfo? =
        { videoId, clickTrackingParams -> getFormatInfoLegacy(videoId, clickTrackingParams) }
    /**
     * Of the fetches' lock: who holds it is mLockOwner, set under this monitor, which a wait for the lock lets go (see takeLock)
     */
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()
    /**
     * The steps of the warm-up (see warmUp), as a fetch's stages that wait for them say (see warmUpDetail)
     */
    const val WARM_UP_LANGUAGES = "translation languages"
    const val WARM_UP_POTOKEN = "poToken"
    const val WARM_UP_PLAYER_DATA = "player data"
    /**
     * How a step of the warm-up ended (see WarmUps): the languages checked, the player data's n-function loaded or not, a poToken got or
     * none (else the class of what it threw)
     */
    private const val WARM_UP_CHECKED = "checked"
    private const val WARM_UP_READY = "ready"
    private const val WARM_UP_NOT_READY = "not ready"
    private const val WARM_UP_GOT = "got"
    private const val WARM_UP_NONE = "none"
    /**
     * The poToken's step not run: a low-RAM device's memory is critical (see isLowRamUnderPressure), and its WebView's init on the main
     * thread may hold it past the ANR limit. The fetch makes it when it needs it.
     */
    private const val WARM_UP_SKIPPED_LOW_MEMORY = "skipped, low memory"
    private const val WARM_UP_FAILURE_CHARS = 160
    /**
     * One warm-up at a time
     */
    private val mIsWarmingUp = AtomicBoolean()
    /**
     * Asked for while one ran (see warmUpAgain)
     */
    private val mIsWarmUpAgain = AtomicBoolean()
    /**
     * The warm-up's step running now, null for none
     */
    @Volatile
    private var mWarmUpStep: String? = null
    /**
     * Started ahead of a fetch's stages that wait for them, one of each at a time (see startAhead)
     */
    private val mPoTokenAhead = AtomicBoolean()
    private val mPlayerDataAhead = AtomicBoolean()
    private val mPoTokenRefresh = AtomicBoolean()
    /**
     * Till the poToken in use is due its refresh (see timePoTokenRefresh), null for none set yet. Under its lock.
     */
    private var mPoTokenTimer: Disposable? = null
    private val mPoTokenTimerLock = Any()
    private val mPlayerDataRefresh = AtomicBoolean()
    /**
     * The detail of a fetch's lock wait while the player data's refresh holds the lock (see refreshPlayerDataLater)
     */
    const val LOCK_PLAYER_DATA_REFRESH = "player data refresh"
    /**
     * The detail of a fetch's lock wait while the next video's formats are fetched ahead (see prefetchFormatInfo), with its id
     */
    const val LOCK_PREFETCH = "next video's prefetch"
    /**
     * The detail of a fetch's lock wait while a focused card's formats are fetched ahead (see prefetchFormatInfo), with its id: HQ5FT4V7's
     * clicks waited 1.0-2.0 s on "next video's prefetch" of their own card, which no autoplay had asked for
     */
    const val LOCK_FOCUS_PREFETCH = "focused card's prefetch"
    /**
     * The detail of a fetch's lock wait while another video's formats are fetched (see getFormatInfo), with its id: e.g. a video opened
     * before, or a stream reminder's check
     */
    const val LOCK_FETCH = "fetch"
    /**
     * The detail of a fetch's lock wait while the new poToken is swapped in (see refreshPoTokenLater)
     */
    private const val LOCK_POTOKEN_SWAP = "poToken swap"
    /**
     * What holds the fetches' lock, null for nothing: what a fetch's lock wait waits for (see withLock, getLockHolder)
     */
    @Volatile
    private var mLockHolder: String? = null
    /**
     * When the holder took the lock, in the time of SystemClock#elapsedRealtime
     */
    @Volatile
    private var mLockTakenMs: Long = -1
    /**
     * Of the task the holder runs in, null for none: cancelled, nobody waits for what it fetches (see getLockHolder)
     */
    @Volatile
    private var mLockHolderScope: RequestScope? = null
    /**
     * Of the holder's stages (see FetchStages#current), null for none: what it's at, told of one nobody waits for (see getLockHolder)
     */
    @Volatile
    private var mLockHolderStages: Any? = null
    /**
     * Why the holder's fetch was made (see setFetchTrigger), null for not told
     */
    @Volatile
    private var mLockHolderTrigger: String? = null
    /**
     * Why each video's next fetch is made, as the app told it before asking (see setFetchTrigger): taken by the fetch
     */
    private val mFetchTriggers = ConcurrentHashMap<String, String>()
    /**
     * Of the holder's fields (see setLockHolder), apart from the fetches' lock: a fetch that waits for that one reads them
     */
    private val mHolderLock = Any()
    /**
     * Who holds the fetches' lock, null for nobody. Under the lock's monitor.
     */
    private var mLockOwner: LockOwner? = null
    /**
     * Of this thread: the lock it took last and still has, or had till another fetch went on beside it (see isSuperseded)
     */
    private val mThreadOwner = ThreadLocal<LockOwner?>()
    /**
     * A fetch waits this long for a holder nobody waits for any more (its task was cancelled) to end by itself, as a cancelled one
     * mostly does within ms, its requests cancelled with it. Then it goes on beside it (see takeLock).
     */
    private const val ABANDONED_WAIT_MS = 1_000L
    /**
     * See dropOldFormats
     */
    private const val NEW_FORMATS_MS = 60_000L
    /**
     * A wait for the lock looks at its holder again this often: the cancel of a holder's task tells nobody
     */
    private const val LOCK_POLL_MS = 50L
    /**
     * In the detail of the lock wait of a fetch that went on beside the holder (see takeLock), with how long it waited first: e.g.
     * "fetch abc123, abandoned, 9140 ms in, at TV attempt > request, 9020 ms, not waited for past 1000 ms"
     */
    const val LOCK_NOT_WAITED_FOR = "not waited for"

    /**
     * A holder of the fetches' lock (see takeLock)
     *
     * @param holder its name, e.g. "fetch abc123" (see the LOCK_ constants)
     * @param scope of the task it runs in, null for none: cancelled, nobody waits for what it fetches
     * @param outer what this thread held when it took it, null for nothing: the lock is reentrant
     */
    internal class LockOwner(val holder: String, val takenMs: Long, val scope: RequestScope?, val thread: Thread, val outer: LockOwner?) {
        /**
         * Another fetch went on beside it: the lock isn't its any more (see takeLock). Set under the lock's monitor.
         */
        @Volatile
        var isSuperseded = false
        /**
         * The holder it went on beside, as its lock wait tells it (see LOCK_NOT_WAITED_FOR), null when it waited for the lock
         */
        var wentBeside: String? = null
        /**
         * Of its stages (see FetchStages#current), null for none yet
         */
        @Volatile
        var stages: Any? = null
        /**
         * Why its fetch was made (see setFetchTrigger), null for not told
         */
        var trigger: String? = null
    }

    /**
     * Why the next fetch of the video's formats is made, e.g. "load", "streams refresh", "session refresh": told by its lock's holder to
     * a fetch that waits for it (see getLockHolder). 81BA9DPF 2BWh8JCYXMM: a start waited 2.26 s behind "fetch J58obxxB_vk, 52 ms in",
     * a fetch of the video before, which had ended 3 h before, and nothing told what had asked for it.
     */
    @JvmStatic
    fun setFetchTrigger(videoId: String?, trigger: String?) {
        if (videoId != null && trigger != null) {
            mFetchTriggers[videoId] = trigger
        }
    }
    /**
     * After a fetch, the poToken that expires soon is made again this much later: its WebView runs on the main thread, so it's made
     * once the video plays, not while it starts (see refreshPoTokenLater)
     */
    private const val REFRESH_DELAY_MS = 15_000L
    /**
     * A fetch waits this long for another video's fetch from before the start, then has it cancelled (see yieldLock)
     */
    private const val OTHER_FETCH_WAIT_MS = 1_500L
    /**
     * Of a fetch of the video playing, for its reload, as the app tells it (see setFetchTrigger)
     */
    const val TRIGGER_RELOAD_PREFETCH = "reload prefetch"
    /**
     * Of a card's preview, as the app tells it (see setFetchTrigger): it goes on when its video is opened, whose fetch waits for it as
     * for the video's own prefetch
     */
    const val TRIGGER_PREVIEW = "preview"
    /**
     * The video's own prefetch running this long is stuck: its fetch has it cancelled, and gets the formats itself (see yieldLock). A
     * fetch takes 0.5-5 s; one waited for that much longer is given up anyway.
     */
    private const val OWN_PREFETCH_STUCK_MS = 10_000L
    /**
     * Of a video start the app tells is running (see setStartInProgress), when it began, in the time of SystemClock#elapsedRealtime;
     * -1 for none. Under mStartLock.
     */
    private var mStartBeganMs = -1L
    /**
     * A poToken refresh fell due while a start ran: it runs once the start ends (see refreshPoTokenUnlessStarting). Under mStartLock.
     */
    private var mIsPoTokenRefreshPostponed = false
    private val mStartLock = Any()
    /**
     * A start told as running for longer is taken as ended, its end not told: a refresh it postponed doesn't wait for it any more. A
     * start is given up at 15 s, one that never plays at 60 s.
     */
    private const val START_HOLD_MAX_MS = 60_000L

    @JvmStatic
    fun getFormatInfo(videoId: String?, clickTrackingParams: String?): MediaItemFormatInfo? {
        if (videoId == null)
            return null

        val fetch = FetchStages.open(videoId)
        // Of the task that asks for them, cancelled when its observer is disposed (e.g. the video was left before they came)
        val scope = RequestScope.current()
        // Its wait for another video's fetch (see yieldLock), over once it has the lock or ends
        var yieldLater: Disposable? = null
        // Its hold of the lock, once it has it
        var lockOwner: LockOwner? = null

        try {
            val lockWait = FetchStages.begin("lock wait")
            // Another fetch, the next video's prefetch or the player data's refresh (the warm-up doesn't hold the lock). Read before the
            // wait: it's let go after. One nobody waits for any more says what it's at.
            val holder = getLockHolder()
            // Told before the wait too: a start left inside it says what it waited for (97Z1YWD3 start 42 and WVE7ZKDD's two at
            // 22:18:28/33 gave up in a "lock wait, still going" that named nothing)
            lockWait.describe(holder)
            // A prefetch's: what it's at, for a start given up while it waits (see FetchStages#peek)
            lockWait.waitsForPrefetch(getPrefetchVideoId())
            // Another video's prefetch goes at once, another video's fetch from before the start after a while, the video's own prefetch
            // once it's stuck (see yieldLock)
            yieldLock(videoId)
            yieldLater = RxHelper.runAsync({ yieldLock(videoId, true) }, getYieldDelayMs(videoId))

            // A holder nobody waits for any more isn't waited for long (see takeLock). What asked for it, told to a fetch that waits for it.
            return withLock("$LOCK_FETCH $videoId", canGoBeside = true, trigger = mFetchTriggers.remove(videoId)) { owner ->
                lockOwner = owner
                yieldLater?.dispose()
                // Gone on beside the holder: the wait says so, and what the holder was at then
                val waitedFor = owner.wentBeside ?: holder

                // Its own prefetch's: what it did meanwhile is the wait's (see FetchStages#runPrefetch)
                if (isPrefetchOf(holder, videoId))
                    lockWait.endAfterPrefetch(waitedFor)
                else
                    lockWait.end(waitedFor)

                // Nobody waits for them any more: not fetched, the lock goes to the next fetch at once. A video opened as the app started
                // waited behind "fetch -MFigmQupa8, 23444 ms in", a video no start was recorded for (CGHFJ3BZ).
                if (scope?.isCancelled() == true)
                    return null

                selectPlaybackFormatInfo(videoId, clickTrackingParams)?.also { keepForHistory(videoId, it) }
            }
        } finally {
            yieldLater?.dispose()
            fetch.end(null)
            FetchStages.close()

            // Not by a fetch another one went on beside (see takeLock): the video's token may be that one's to send
            if (lockOwner?.isSuperseded != true)
                ReloadPlaybackGate.reset(videoId)

            refreshPoTokenLater()
            refreshPlayerDataLater()
        }
    }

    /**
     * What a video's watch position is sent with (see getHistoryFormat)
     *
     * @param nonce the client playback nonce of its fetch (see FetchState), null for not made. Each video's own: the current one is the
     * next video's as soon as that one's formats are taken, and two videos sent with one nonce are one play to YouTube.
     * @param account signed in when it was fetched
     */
    class HistoryFormat internal constructor(val formatInfo: MediaItemFormatInfo, val nonce: String?, internal val account: Account?)

    /**
     * Of the last videos fetched. Under its own lock.
     */
    private val mHistoryFormats = LinkedHashMap<String, HistoryFormat>()
    private const val MAX_HISTORY_FORMATS = 3
    private const val FETCH_HISTORY = "watch position"

    private fun keepForHistory(videoId: String, formatInfo: MediaItemFormatInfo) {
        if (formatInfo.isUnplayable) {
            return
        }

        val history = toHistoryFormat(formatInfo)

        synchronized(mHistoryFormats) {
            mHistoryFormats.remove(videoId)
            mHistoryFormats[videoId] = history

            while (mHistoryFormats.size > MAX_HISTORY_FORMATS) {
                mHistoryFormats.remove(mHistoryFormats.keys.first())
            }
        }
    }

    private fun toHistoryFormat(formatInfo: MediaItemFormatInfo) =
        HistoryFormat(formatInfo, AppService.instance().peekClientPlaybackNonce(), getSignInService().selectedAccount)

    /**
     * The formats a video's watch position is sent with: the ones it played with, whatever the cache holds since (its streams may have
     * expired, the ids of its play haven't). The position is saved as the next video opens, when the cache has that one's formats, fetched
     * ahead: the video before was fetched again, and the start waited for its lock. JHX5G8QQ rd-s99tZzWc: 4.7 s behind "fetch
     * -Y8-9zuDpp0, 81 ms in", a video that had ended 6 h before, KBqJ5TyzbaY 0.25 s; 81BA9DPF 2BWh8JCYXMM 2.26 s.
     */
    @JvmStatic
    fun getHistoryFormat(videoId: String?): HistoryFormat? {
        val kept = synchronized(mHistoryFormats) { mHistoryFormats[videoId] }

        if (kept != null && kept.account == getSignInService().selectedAccount) {
            return kept
        }

        setFetchTrigger(videoId, FETCH_HISTORY)

        return getFormatInfo(videoId, null)?.let { toHistoryFormat(it) }
    }

    /**
     * The formats of the video that plays next (e.g. by autoplay), or of a focused card (isFocused), fetched while another one plays: the
     * fetch of the video then takes them, without a request (see selectPlaybackFormatInfo). Kept apart, so the ones of the video playing
     * stay cached. Skipped when the video's are cached already.
     * Timed apart (see FetchStages#runPrefetch): a fetch of the video that waits for it shows what it did under its lock wait. The poToken
     * and the player data due a refresh are refreshed after the fetch of the video, as usual, not 15 s after this one, which may be when
     * it starts.
     * What a fetch leaves for its video (see FetchState) is the one of the video playing again after it: this one's is put in use when
     * the video takes them.
     */
    @JvmStatic
    @JvmOverloads
    fun prefetchFormatInfo(videoId: String?, isFocused: Boolean = false) {
        if (videoId == null)
            return

        withLock("${if (isFocused) LOCK_FOCUS_PREFETCH else LOCK_PREFETCH} $videoId") {
            // Refused moments ago too: the video's fetch takes that
            if (mCache.contains(videoId) || getPrefetchRefusal(videoId) != null)
                return

            val playing = getFetchState()
            var fetched: MediaItemFormatInfo? = null

            try {
                FetchStages.runPrefetch(videoId) {
                    // Its stages are timed from here: what it's at, should nobody wait for it any more (see getLockHolder)
                    noteHolderStages()
                    mCache.prefetch(videoId, { write -> writeUnlessSuperseded(write) }) { fetched = selectPlaybackFormatInfo(videoId, null) }
                }
                unlessSuperseded {
                    mPrefetchedState = getFetchState()
                    keepPrefetchRefusal(videoId, fetched)
                }
            } finally {
                // Not over what a fetch that went on beside it left for its video (see takeLock)
                unlessSuperseded { setFetchState(playing) }
            }
        }
    }

    /**
     * The video's formats, cached or fetched ahead, with no request and no lock: null when neither (see FormatInfoCache)
     */
    @JvmStatic
    fun peekFormatInfo(videoId: String?): MediaItemFormatInfo? = mCache.peekPrefetched(videoId) ?: mCache.get(videoId)

    /**
     * Of a video fetched ahead (see keepPrefetchRefusal)
     *
     * @param clears of the cache when its fetch began (see FormatInfoCache#put)
     * @param state what its fetch left (see FetchState)
     */
    private class PrefetchRefusal(
        val videoId: String,
        val formatInfo: MediaItemFormatInfo,
        val clears: Int,
        val state: FetchState,
        val atMs: Long
    )

    @Volatile
    private var mPrefetchRefusal: PrefetchRefusal? = null
    private const val REFUSAL_KEPT_MS = 5_000L

    /**
     * Every client refused the video as it was fetched ahead: a fetch of it in the next REFUSAL_KEPT_MS takes the refusal, once, as they'd
     * say the same again. Not one a client gave no answer to (e.g. its request failed): that one may play it. Q8XV24M5: a click waited
     * 5.5 s for its card's prefetch, refused by every client, and asked them all again, 2.9 s more to the message; VS4MP450 #1: 1.3 s.
     */
    private fun keepPrefetchRefusal(videoId: String, formatInfo: MediaItemFormatInfo?) {
        val attempts = ClientAttempts.get(videoId)
        val isRefused = formatInfo != null && formatInfo.isUnplayable && attempts.isNotEmpty()
                && attempts.all { it.result == ClientAttempts.RESULT_UNPLAYABLE }

        mPrefetchRefusal = if (formatInfo != null && isRefused)
            PrefetchRefusal(videoId, formatInfo, mFetchClears, getFetchState(), SystemClock.elapsedRealtime())
        else
            null
    }

    /**
     * Null for none, or one from before a clear of the cache (e.g. another account, or another client picked)
     */
    private fun getPrefetchRefusal(videoId: String): PrefetchRefusal? = mPrefetchRefusal?.takeIf {
        it.videoId == videoId && it.clears == mCache.clears && SystemClock.elapsedRealtime() - it.atMs <= REFUSAL_KEPT_MS
    }

    /**
     * See ServiceManager#getPrefetchedFormatInfo
     */
    @JvmStatic
    fun peekPrefetched(videoId: String?): MediaItemFormatInfo? = mCache.peekPrefetched(videoId)

    /**
     * The name of the server the video fetched ahead streams from (see prefetchFormatInfo) is looked up now, through the player's
     * resolver: its start then finds it cached. An Android TV's lookups took 200-520 ms on 11 of 17 autoplay starts, 955 ms on another,
     * where a name looked up minutes before took 0-30 ms; the formats had been fetched 19 s before each (electriceel 0HCC641V). Not
     * under the fetches' lock: a lookup may take a second. A lookup that fails is the start's to make again.
     */
    @JvmStatic
    fun resolvePrefetchedHost(videoId: String?) {
        val formatInfo = mCache.peekPrefetched(videoId) ?: return

        lookUpHost(getStreamUrl(formatInfo) ?: return)
    }

    /**
     * The name of the server a fetch's formats stream from is looked up as its player response arrives, on a thread of its own, as the
     * formats fetched ahead have theirs (see resolvePrefetchedHost): the start's first request then finds it cached. Every fetch's:
     * AX3FKJJ1's init requests waited a median 88 ms for the lookup on 69 starts (up to 225 ms), the 29 prefetched ones 6 ms, and the
     * response came a median 307 ms before them. Q9Z128AF's took 0.3-2.0 s on 20 starts.
     *
     * @param url one of the formats' (see getStreamUrl), null for none: nothing to look up
     */
    @JvmStatic
    fun resolveHostAhead(url: String?) {
        if (url == null) {
            return
        }

        try {
            RxHelper.runAsync { lookUpHost(url) }
        } catch (e: Exception) {
            Log.d(TAG, "Can't look up the stream's server ahead: %s", e.message)
        }
    }

    /**
     * The URL its formats stream from, the SABR one first, null for none
     */
    private fun getStreamUrl(formatInfo: MediaItemFormatInfo): String? =
        formatInfo.serverAbrStreamingUrl ?: formatInfo.adaptiveFormats?.firstOrNull { it.url != null }?.url

    /**
     * Through the player's resolvers (see resolvePrefetchedHost): OkHttp's, and Cronet's own when its engine is made. Throws nothing: a
     * lookup that fails is the start's to make again. Then the URL's other host, where a request that isn't answered is sent again (see
     * getOtherHost): only its name, it may never be asked.
     */
    private fun lookUpHost(url: String) {
        val uri = Uri.parse(url)
        val host = uri.host ?: return

        // On Cronet's engine too, when the player has made one: it looks names up itself and keeps its own cache, so the lookup
        // below left its first request to look the name up again (see CronetHostWarmUp). Its connection is made with it.
        CronetHostWarmUp.warmUp(host)
        lookUpName(host)
        getOtherHost(uri)?.let { lookUpName(it) }
    }

    private fun lookUpName(host: String) {
        try {
            OkHttpManager.instance().client.dns.lookup(host)
        } catch (e: Exception) {
            Log.d(TAG, "Can't look up %s ahead: %s", host, e.message)
        }
    }

    /**
     * The host the player goes on at when the URL's own doesn't answer, as electriceel's GoogleVideoHosts#toFallbackUrl makes it:
     * r{fvip}---{the second of mn's networks}.googlevideo.com, null when the URL names none. BPD3603V: looking it up only then took
     * 0.46-1.9 s, on five slow starts and one left.
     */
    private fun getOtherHost(uri: Uri): String? {
        if (uri.isOpaque || uri.host?.endsWith(GOOGLEVIDEO_SUFFIX) != true) {
            return null
        }

        val server = uri.getQueryParameter("fvip")?.takeIf { HOST_LABEL.matches(it) } ?: return null
        val network = uri.getQueryParameter("mn")?.split(",")?.getOrNull(1)?.takeIf { HOST_LABEL.matches(it) } ?: return null

        return "r$server---$network$GOOGLEVIDEO_SUFFIX".takeIf { !it.equals(uri.host, ignoreCase = true) }
    }

    /**
     * A fetch waits for the lock: the holder's requests are cancelled (see RequestScope#cancel), and its fetch ends with nothing, when it's
     * the next video's prefetch of another video, which nobody waits for yet, or, once the fetch has waited OTHER_FETCH_WAIT_MS, another
     * video's fetch that took the lock before the start running now began (see setStartInProgress): the video the user left, or a
     * check of one. Clicks waited 2.2-13.9 s on 6 devices: MRPMC1GV 11.2 s behind "next video's prefetch L138_RI3FEc", N8TJN6Y6 6.8 s
     * behind "fetch etqtsqIHSrU". The video's own fetch is waited for: its formats are the ones it gets. So is its own prefetch, till
     * it has run OWN_PREFETCH_STUCK_MS: then it's cancelled, and the fetch gets them itself. B9H4GFHJ 01:25:08: an autoplay gave up
     * after 60 s behind its own video's prefetch, still going 80 s in. A card's preview counts as a prefetch of its video (see
     * TRIGGER_PREVIEW).
     *
     * @param isLate the fetch has waited OTHER_FETCH_WAIT_MS
     */
    private fun yieldLock(videoId: String, isLate: Boolean = false) {
        // Read together: another fetch's scope isn't cancelled for this holder's name
        val (held, trigger) = synchronized(mHolderLock) { Pair(Triple(mLockHolder, mLockTakenMs, mLockHolderScope), mLockHolderTrigger) }
        val (holder, takenMs, scope) = held

        if (holder == null || scope == null || scope.isCancelled()) {
            return
        }

        val isPrefetch = holder.startsWith("$LOCK_PREFETCH ") || holder.startsWith("$LOCK_FOCUS_PREFETCH ")
        val isPreview = trigger == TRIGGER_PREVIEW
        val isOwn = holder.endsWith(" $videoId")

        if (isOwn && !(isLate && (isPrefetch || isPreview))) {
            return
        }

        val startBeganMs = synchronized(mStartLock) { mStartBeganMs }
        val isOtherPrefetch = isPrefetch && !isOwn
        val isOwnPrefetchLate = (isPrefetch || isPreview) && isOwn && isLate && takenMs >= 0
                && SystemClock.elapsedRealtime() - takenMs >= OWN_PREFETCH_STUCK_MS
        // One for the reload of the video left, or a preview's: nobody gets them any more. HEMZ3F61 18:38:14: a click waited 1.5 s for
        // such a one.
        val isOtherFetchBeforeStart = !isOwn && (isLate || trigger == TRIGGER_RELOAD_PREFETCH || isPreview)
                && holder.startsWith("$LOCK_FETCH ") && startBeganMs >= 0 && takenMs in 0 until startBeganMs

        if (isOtherPrefetch || isOwnPrefetchLate || isOtherFetchBeforeStart) {
            Log.d(TAG, "The fetch of %s doesn't wait for %s: cancelled", videoId, holder)
            scope.cancel()
        }
    }

    /**
     * The video whose prefetch holds the lock, null for none (another fetch, nothing)
     */
    private fun getPrefetchVideoId(): String? {
        val holder = synchronized(mHolderLock) { mLockHolder } ?: return null

        return if (holder.startsWith("$LOCK_PREFETCH ") || holder.startsWith("$LOCK_FOCUS_PREFETCH ")) holder.substringAfterLast(' ') else null
    }

    /**
     * When a fetch looks at the lock's holder again (see yieldLock): OTHER_FETCH_WAIT_MS on, or once its own video's prefetch, or its
     * card's preview, holding it has run OWN_PREFETCH_STUCK_MS, whichever is later
     */
    private fun getYieldDelayMs(videoId: String): Long {
        val (held, trigger) = synchronized(mHolderLock) { Pair(Pair(mLockHolder, mLockTakenMs), mLockHolderTrigger) }
        val (holder, takenMs) = held
        val isOwn = isPrefetchOf(holder, videoId) || trigger == TRIGGER_PREVIEW && holder == "$LOCK_FETCH $videoId"

        if (takenMs < 0 || !isOwn) {
            return OTHER_FETCH_WAIT_MS
        }

        return maxOf(OTHER_FETCH_WAIT_MS, takenMs + OWN_PREFETCH_STUCK_MS - SystemClock.elapsedRealtime())
    }

    /**
     * The lock holder told (see getLockHolder) is the video's own prefetch, either kind: e.g. "focused card's prefetch abc123, 246 ms in"
     */
    private fun isPrefetchOf(holder: String?, videoId: String): Boolean {
        if (holder == null)
            return false

        return listOf(LOCK_PREFETCH, LOCK_FOCUS_PREFETCH).any { holder == "$it $videoId" || holder.startsWith("$it $videoId,") }
    }

    /**
     * The holder's name, when it took the lock, its task's scope and its stages, as one: a fetch that waits reads them together (see
     * yieldLock)
     */
    private fun setLockHolder(holder: String?, takenMs: Long, scope: RequestScope?, stages: Any?, trigger: String?) =
        synchronized(mHolderLock) {
            mLockHolder = holder
            mLockTakenMs = takenMs
            mLockHolderScope = scope
            mLockHolderStages = stages
            mLockHolderTrigger = trigger
        }

    /**
     * The lock's holder, told to a fetch that waits for it (see setLockHolder): null for nobody
     */
    private fun tellLockOwner(owner: LockOwner?) {
        setLockHolder(owner?.holder, owner?.takenMs ?: -1, owner?.scope, owner?.stages, owner?.trigger)
    }

    /**
     * The stages timed on this thread from now are the ones of its hold of the lock: of a prefetch, whose stages begin after it took
     * the lock (see FetchStages#runPrefetch, getLockHolder)
     */
    private fun noteHolderStages() {
        val owner = mThreadOwner.get() ?: return
        owner.stages = FetchStages.current()

        synchronized(lock) {
            if (mLockOwner === owner) {
                tellLockOwner(owner)
            }
        }
    }

    /**
     * Holding the fetches' lock, named for a fetch that waits for it (see getLockHolder)
     *
     * @param holder e.g. "fetch abc123" (see the LOCK_ constants)
     * @param canGoBeside see takeLock
     */
    private inline fun <T> withLock(holder: String, canGoBeside: Boolean = false, trigger: String? = null, block: (LockOwner) -> T): T {
        val owner = takeLock(holder, canGoBeside, trigger)

        try {
            return block(owner)
        } finally {
            releaseLock(owner)
        }
    }

    /**
     * Takes the fetches' lock, waiting for its holder to let it go. It's reentrant.<br/>
     * A holder nobody waits for any more (its task was cancelled, e.g. the video was left: see getLockHolder) is waited for
     * ABANDONED_WAIT_MS at most, by a fetch (canGoBeside): its requests were cancelled with its task (see RequestScope#cancel) and it
     * mostly ends within ms, but one stuck in what a cancel doesn't reach (a name's lookup, another thread's work it waits for, a
     * player's preprocess) held the lock for as long, the click behind it waiting. 3ZDV41CQ: two opens of 20.7 s, 13.5 s and 17.1 s of
     * them behind "fetch …, abandoned", each such fetch about 22 s in all; KWBGDHPX 12-14 07:33:59: 2.1 s. The fetch then goes on
     * beside it, the lock its own: the holder is superseded (see isSuperseded), and what it still does leaves nothing for its video
     * (see unlessSuperseded), its formats kept nowhere.<br/>
     * The other holders are waited for as before: a prefetch has nobody waiting, and the poToken's and the player's swaps aren't made
     * while a fetch runs, one nobody waits for either.
     *
     * @param canGoBeside a fetch's (see getFormatInfo)
     */
    internal fun takeLock(holder: String, canGoBeside: Boolean, trigger: String? = null): LockOwner = synchronized(lock) {
        val thread = Thread.currentThread()
        val scope = RequestScope.current()
        val mine = mThreadOwner.get()

        // Of a fetch another one went on beside: the lock is that one's, and nothing waits for this one
        if (mine != null && mine.isSuperseded) {
            val beside = LockOwner(holder, SystemClock.elapsedRealtime(), scope, thread, mine)
            beside.isSuperseded = true
            beside.trigger = trigger
            mThreadOwner.set(beside)

            return@synchronized beside
        }

        var abandoned: LockOwner? = null
        var abandonedSinceNs = 0L
        var wentBeside: String? = null
        var isInterrupted = false

        while (true) {
            val owner = mLockOwner

            // Free, or this thread's own
            if (owner == null || owner.thread === thread) {
                break
            }

            // Not by a fetch nobody waits for either: it ends once it has the lock (see getFormatInfo)
            if (canGoBeside && owner.scope?.isCancelled() == true && scope?.isCancelled() != true) {
                val nowNs = System.nanoTime()

                if (abandoned !== owner) {
                    abandoned = owner
                    abandonedSinceNs = nowNs
                }

                if (nowNs - abandonedSinceNs >= ABANDONED_WAIT_MS * 1_000_000L) {
                    wentBeside = "${getLockHolder()}, $LOCK_NOT_WAITED_FOR past $ABANDONED_WAIT_MS ms"
                    Log.d(TAG, "%s doesn't wait for %s", holder, wentBeside)
                    supersede(owner)
                    break
                }
            }

            try {
                lock.wait(LOCK_POLL_MS)
            } catch (e: InterruptedException) {
                // As the wait for a monitor it was: not ended by its thread's interrupt (e.g. its task's cancel), which is kept
                isInterrupted = true
            }
        }

        if (isInterrupted) {
            thread.interrupt()
        }

        val taken = LockOwner(holder, SystemClock.elapsedRealtime(), scope, thread, mine)
        taken.wentBeside = wentBeside
        taken.trigger = trigger
        taken.stages = FetchStages.current()
        mLockOwner = taken
        mThreadOwner.set(taken)
        tellLockOwner(taken)

        taken
    }

    /**
     * The holder, and what its thread held when it took the lock: none of them holds it any more. Under the lock's monitor.
     */
    private fun supersede(owner: LockOwner) {
        var held: LockOwner? = owner

        while (held != null) {
            held.isSuperseded = true
            held = held.outer
        }
    }

    /**
     * Lets go of the lock taken (see takeLock): what its thread held before is the holder again, and a fetch that waits is told. Nothing
     * to let go of when another fetch went on beside it.
     */
    internal fun releaseLock(owner: LockOwner) {
        if (owner.outer != null) {
            mThreadOwner.set(owner.outer)
        } else {
            mThreadOwner.remove()
        }

        synchronized(lock) {
            if (mLockOwner === owner) {
                mLockOwner = owner.outer
                tellLockOwner(owner.outer)
                lock.notifyAll()
            }
        }
    }

    /**
     * The fetch running on this thread took the lock, and another fetch went on beside it since (see takeLock): nobody waits for what it
     * gets, and what it leaves isn't its video's to keep (see unlessSuperseded). Read by what a fetch sets outside this class too (see
     * AppService#resetClientPlaybackNonce).
     */
    @JvmStatic
    fun isSuperseded(): Boolean = mThreadOwner.get()?.isSuperseded == true

    /**
     * What a fetch leaves for its video (its formats cached, the state its player reads), unless another fetch went on beside it (see
     * takeLock): that one's stay. Under the lock's monitor, so not as that one takes the lock.
     */
    private inline fun unlessSuperseded(block: () -> Unit) = synchronized(lock) {
        if (!isSuperseded()) {
            block()
        }
    }

    /**
     * As unlessSuperseded, for what a fetch writes outside this class: the playback nonce (see AppService#resetClientPlaybackNonce), a
     * video's attempts (see ClientAttempts#record), and what VideoInfoService keeps of a fetch (the client in use, whether its requests
     * go with the account, the clients that refuse the session). The check and the write are one step, under the lock's monitor, as the
     * taking of the lock by the fetch that goes on beside is (see takeLock): the write is made before that fetch has the lock, which
     * sets its own as it starts, or it isn't made. Asked first and written after, a fetch superseded between the two wrote over that
     * fetch's.<br/>
     * Only what it writes: nothing that waits (a request, another lock that may be held for long) runs under the monitor.
     *
     * @return whether it was written: false for a fetch another one went on beside, which stops there
     */
    @JvmStatic
    fun writeUnlessSuperseded(write: Runnable): Boolean {
        // It holds no lock (e.g. the subtitles' thread, the app's): nothing went on beside it
        if (mThreadOwner.get() == null) {
            write.run()
            return true
        }

        return synchronized(lock) {
            if (isSuperseded()) {
                false
            } else {
                write.run()
                true
            }
        }
    }

    /**
     * What holds the fetches' lock and since when, e.g. "fetch abc123, 1240 ms in", with "abandoned" after its name when nobody waits
     * for what it fetches any more (its task was cancelled, e.g. the video was left), and the stages it's in then (see
     * FetchStages#describeOpen): e.g. "fetch abc123, abandoned, 5046 ms in, at TV attempt > request, 4980 ms". A fetch can't be stopped
     * once it began, and one that goes on that long is stuck in what a cancel doesn't reach: 3ZDV41CQ's two held the lock about 22 s
     * each, and "fetch StJS0XYqiCM, abandoned, 5046 ms in" didn't say in what. Null when nothing holds it.
     */
    private fun getLockHolder(): String? {
        // Read together: not another holder's stages
        val (held, stages) = synchronized(mHolderLock) { Pair(Triple(mLockHolder, mLockTakenMs, mLockHolderScope),
            Pair(mLockHolderStages, mLockHolderTrigger)) }
        val (heldBy, takenMs, scope) = held
        val holder = heldBy ?: return null
        val isAbandoned = scope?.isCancelled() == true
        // What asked for its fetch (see setFetchTrigger), e.g. "fetch abc123 (streams refresh)"
        val named = if (stages.second != null) "$holder (${stages.second})" else holder
        // What cancelled its task, when it was the app's code (see RequestScope#getCancelledBy): 81BA9DPF's six starts found their own
        // focused prefetch "abandoned" 26-202 ms in, and nothing told by what
        val cancelledBy = if (isAbandoned) scope?.cancelledBy else null
        val name = if (isAbandoned) "$named, abandoned" + (if (cancelledBy != null) " by $cancelledBy" else "") else named
        val timed = if (takenMs >= 0) "$name, ${SystemClock.elapsedRealtime() - takenMs} ms in" else name
        val stage = if (isAbandoned) FetchStages.describeOpen(stages.first) else null

        return if (stage != null) "$timed, at $stage" else timed
    }

    /**
     * What a fetch leaves for its video while it plays: the client playback nonce its history goes with (see
     * TrackingService#updateWatchTime), and what its error fixer reads of the client (see switchNextFormat, getClientName)
     */
    private class FetchState(
        val nonce: String?,
        val videoInfoState: VideoInfoService.FetchState,
        val isInnertubeUnplayable: Boolean,
        val innertubeClient: AppClient?
    )

    private fun getFetchState(): FetchState = FetchState(
        AppService.instance().peekClientPlaybackNonce(),
        getVideoInfoService().fetchState,
        mInnertubeResult.isUnplayable,
        mInnertubeResult.client
    )

    private fun setFetchState(state: FetchState) {
        AppService.instance().setClientPlaybackNonce(state.nonce)
        getVideoInfoService().setFetchState(state.videoInfoState)
        mInnertubeResult.isUnplayable = state.isInnertubeUnplayable
        mInnertubeResult.client = state.innertubeClient
    }

    /**
     * Gets ready what the first video of the run waits for, while the user browses: the poToken of the client tried first, its
     * player's n-function and the languages that subtitles translate to.
     * Without the fetches' lock: holding it, a video opened meanwhile waited for all the steps before its request even started
     * (1.8 s on a Shield). Each step runs one at a time by itself (the poToken's attempt is shared, the player data and the languages'
     * check have their own locks), so the video's stage of a step still running waits for that one only (see warmUpDetail).
     * With one running already (e.g. started with no video when the first section began to load), it runs again after that one (see
     * warmUpAgain). Each run is recorded (see WarmUps), for the run's first video start to say what it found ready.
     *
     * @param videoId of a video that likely has subtitles (e.g. the first one shown), for the languages. Null for none: they're left
     * for a later call (or the first fetch) to check.
     */
    @JvmStatic
    fun warmUp(videoId: String?) {
        if (!mIsWarmingUp.compareAndSet(false, true)) {
            warmUpAgain(videoId)
            return
        }

        do {
            try {
                do {
                    mIsWarmUpAgain.set(false)
                    val run = WarmUps.begin()

                    try {
                        // Its stages are shown in a fetch that waits for one of its steps (see FetchStages#runWarmUp)
                        FetchStages.runWarmUp { warmUpSteps(videoId, run) }
                    } finally {
                        run.end()
                    }
                } while (mIsWarmUpAgain.get())
            } finally {
                mIsWarmingUp.set(false)
            }
            // Asked for again as it ended: once more, unless another call runs it
        } while (mIsWarmUpAgain.get() && mIsWarmingUp.compareAndSet(false, true))

        // E.g. one kept by a run before, about to expire
        refreshPoTokenLater()
        refreshPlayerDataLater()
    }

    /**
     * Of a fetch's stage of the step (see WARM_UP_ constants), when it starts: "warm-up" added while the warm-up runs the step, which is
     * then what the stage waits for
     */
    /**
     * The warm-up makes the poToken now: nobody waits for it (see TvPoTokenWebView4#newPoTokenGenerator, which makes its WebView when
     * the main thread is idle then)
     */
    @JvmStatic
    fun isPoTokenWarmUp(): Boolean = mWarmUpStep == WARM_UP_POTOKEN

    @JvmStatic
    fun warmUpDetail(step: String, detail: String?): String? =
        if (mWarmUpStep != step) detail else if (detail != null) "$detail, ${FetchStages.WARM_UP}" else FetchStages.WARM_UP

    /**
     * Asked for while one runs (e.g. by the first videos shown, or another account's): its steps run again once it ends, quick for the
     * ones still done (e.g. the player loaded), and the video's languages are checked now, by themselves (see
     * VideoInfoService#checkTranslationLanguages)
     */
    @JvmStatic
    fun warmUpAgain(videoId: String?) {
        mIsWarmUpAgain.set(true)
        getVideoInfoService().checkTranslationLanguages(videoId, null)
    }

    /**
     * The next fetch would wait for its client's poToken being made
     */
    @JvmStatic
    fun isPoTokenToMake(): Boolean = PoTokenGate.isPoTokenToWaitFor(getVideoInfoService().nextClient)

    /**
     * See ServiceManager#isPoTokenRefusedInBackground
     */
    @JvmStatic
    fun isPoTokenRefusedInBackground(): Boolean = isRefusedInBackground

    /**
     * The player data before the poToken: on a slow device its load is the longest step (a new player's preprocess ran 10 s on a Realtek
     * box, past the 15 s a video start is given up at), and it's off the main thread, so it runs while the first section loads. The
     * poToken's WebView runs on the main thread mostly.
     */
    private fun warmUpSteps(videoId: String?, run: WarmUps.Recorder) {
        val client = getVideoInfoService().nextClient

        // Before the player data: its request makes its client the one of the player data got with none
        // (see AppServiceCoreCached#firstValidExtractor)
        if (videoId != null) {
            runWarmUp(WARM_UP_LANGUAGES, run) {
                getVideoInfoService().warmUpTranslationLanguages(videoId)
                WARM_UP_CHECKED
            }
        }

        runWarmUp(WARM_UP_PLAYER_DATA, run) {
            AppService.instance().warmUpPlayerData(client)
            if (AppService.instance().isPlayerDataWarm(client)) WARM_UP_READY else WARM_UP_NOT_READY
        }

        if (client.isTvPotRequired) {
            runWarmUp(WARM_UP_POTOKEN, run) {
                // A warm-up nobody waits for isn't worth an ANR: PHWFHRH5 #1, a 907 MB TV's first launch, memory critical
                when {
                    isLowRamUnderPressure(AppService.instance().context) -> WARM_UP_SKIPPED_LOW_MEMORY
                    PoTokenGate.getPoToken(client) != null -> WARM_UP_GOT
                    else -> WARM_UP_NONE
                }
            }
        }
    }

    /**
     * What the fetch needs later, and not from its requests, is started now on its own thread: the poToken of the client tried first
     * (a session one), its player's n-function and this run's check of the languages that subtitles translate to. They're made while it
     * signs in and requests, and the stages that need them wait only as long as they still run (see TvPoTokenProvider#getPoToken,
     * TclChallengeProvider#solveN and VideoInfoService#applyFixesIfNeeded).
     */
    private fun startAhead(videoId: String?) {
        val client = getVideoInfoService().getNextClient(videoId)
        val fork = FetchStages.fork()

        getVideoInfoService().checkTranslationLanguages(videoId, fork)

        if (PoTokenGate.isPoTokenToMake(client, videoId)) {
            runAhead(mPoTokenAhead) { fork.run { PoTokenGate.makePoTokenAhead(client, videoId) } }
        }

        if (!AppService.instance().isPlayerDataWarm(client)) {
            runAhead(mPlayerDataAhead) {
                fork.run { FetchStages.time("decipher", null) { AppService.instance().warmUpPlayerData(client) } }
            }
        }
    }

    private fun runAhead(isRunning: AtomicBoolean, work: () -> Unit) {
        if (!isRunning.compareAndSet(false, true)) {
            return
        }

        RxHelper.runAsync {
            try {
                work()
            } catch (e: Exception) {
                Log.e(TAG, "Can't get ready ahead of the fetch: %s", e.message)
            } finally {
                isRunning.set(false)
            }
        }
    }

    /**
     * The poToken of the client tried first that expires soon is made again in the background, while it's still used: the next fetch
     * doesn't wait for one being made (see PoTokenGate#refreshPoToken). So is the one BotGuard couldn't connect for, once its cooldown is
     * up (see PoTokenGate#isPoTokenToRetry). Not while a video starts (see refreshPoTokenUnlessStarting).
     */
    private fun refreshPoTokenLater() {
        // Called in the fetch's finally: nothing thrown here may replace its result
        try {
            if (!isPoTokenRefreshToStart()) {
                timePoTokenRefresh()
                return
            }

            // The delay ends on a computation thread, which isn't for work that waits
            RxHelper.runAsync({
                RxHelper.runAsync { refreshPoTokenUnlessStarting() }
            }, REFRESH_DELAY_MS)
        } catch (e: Exception) {
            Log.e(TAG, "Can't check the poToken: %s", e.message)
        }
    }

    /**
     * The poToken in use is made again when it's due, whatever the app does then: a fetch and the app coming back only find it due when
     * they come after that. QK8RZ9BG: it expired during a 100 min video, and the autoplay after it waited 1.7 s for "TV, expired, made";
     * 632YMN78: in a browse screen left for 2.5 h, 1.6 s of the click. Not with the app in the background, where no WebView is made: it's
     * found due as the app comes back (see refreshPoTokenIfDue). One timer at a time, set again after each fetch, warm-up and refresh.
     */
    private fun timePoTokenRefresh() {
        val delayMs = PoTokenGate.getPoTokenRefreshDelayMs(getVideoInfoService().nextClient) ?: return

        synchronized(mPoTokenTimerLock) {
            mPoTokenTimer?.dispose()
            mPoTokenTimer = RxHelper.runAsync({
                if (!isInBackground())
                    refreshPoTokenIfDue()
            }, maxOf(delayMs, REFRESH_DELAY_MS))
        }
    }

    /**
     * As refreshPoTokenLater, without its delay after a fetch: as the app comes back (its screen resumed), the poToken due its refresh is
     * made again now, not by the next video's fetch. Not while a video starts (see refreshPoTokenUnlessStarting). YBVDMEDF 15:36:02: back
     * after the process had been up 41 h, the click waited 1.6 s of a 3.2 s start for "TV, expired, made". One that expired already is the
     * warm-up's to make (see isPoTokenToMake).
     */
    @JvmStatic
    fun refreshPoTokenIfDue() {
        // Checked on a thread of its own: it's called on the main one, and the check asks whether the WebView is supported, which loads it
        // the first time (see PoTokenGate#isPoTokenToRefresh)
        RxHelper.runAsync {
            try {
                if (isPoTokenRefreshToStart())
                    refreshPoTokenUnlessStarting()
            } catch (e: Exception) {
                Log.e(TAG, "Can't check the poToken: %s", e.message)
            }
        }
    }

    /**
     * The poToken expires soon, or BotGuard's cooldown is up (see PoTokenGate#refreshPoToken), and no refresh is under way: it's taken
     */
    private fun isPoTokenRefreshToStart(): Boolean {
        val client = getVideoInfoService().nextClient

        return (PoTokenGate.isPoTokenToRefresh(client) || PoTokenGate.isPoTokenToRetry(client)) && mPoTokenRefresh.compareAndSet(false, true)
    }

    /**
     * A video start begins (true) or ends, in any outcome (false), as the app tells: a TV poToken refresh that falls due meanwhile waits
     * for its end (see refreshPoTokenUnlessStarting). The refresh builds BotGuard's WebView on the main thread: due 15 s after a warm-up,
     * it fired 4.2 s into a 10 s start, its 1.86 s on the main thread came with 166 of 226 frames dropped, and the fix of those drops
     * was a 3.7 s reload (Q9Z128AF #1). Called on any thread (the main one, mostly): only the refresh's thread runs it.
     */
    @JvmStatic
    fun setStartInProgress(inProgress: Boolean) {
        val isRefreshDue = synchronized(mStartLock) {
            mStartBeganMs = if (inProgress) SystemClock.elapsedRealtime() else -1
            val isDue = !inProgress && mIsPoTokenRefreshPostponed

            if (isDue) {
                mIsPoTokenRefreshPostponed = false
            }

            isDue
        }

        if (isRefreshDue) {
            // Not at once: the start's end is its first frames, and the WebView would hold the main thread as the video begins to play.
            // As a fetch's refresh, REFRESH_DELAY_MS later, once it plays. Checked again there: the next start may have begun meanwhile.
            // The delay ends on a computation thread, which isn't for work that waits.
            RxHelper.runAsync({ RxHelper.runAsync { refreshPoTokenUnlessStarting() } }, REFRESH_DELAY_MS)
        }
    }

    /**
     * Of the video start running (see setStartInProgress), when it began, in the time of SystemClock#elapsedRealtime; -1 for none, or
     * one that has run for START_HOLD_MAX_MS, its end not told
     */
    fun getStartBeganMs(): Long = synchronized(mStartLock) {
        if (mStartBeganMs >= 0 && SystemClock.elapsedRealtime() - mStartBeganMs < START_HOLD_MAX_MS) mStartBeganMs else -1L
    }

    /**
     * See ServiceManager#isPoTokenReady
     */
    @JvmStatic
    fun isPoTokenReady(): Boolean = PoTokenGate.isPoTokenReady(getVideoInfoService().nextClient)

    /**
     * The poToken refresh that fell due (see refreshPoTokenLater) runs now, unless a video start runs (see setStartInProgress): then once
     * it ends, or once it's run for START_HOLD_MAX_MS, its end not told
     */
    private fun refreshPoTokenUnlessStarting() {
        try {
            val waitMs = synchronized(mStartLock) {
                val leftMs = if (mStartBeganMs >= 0) mStartBeganMs + START_HOLD_MAX_MS - SystemClock.elapsedRealtime() else 0L
                mIsPoTokenRefreshPostponed = leftMs > 0
                leftMs
            }

            if (waitMs > 0) {
                Log.d(TAG, "A video starts: the poToken refresh waits for it")
                // The delay ends on a computation thread, which isn't for work that waits
                RxHelper.runAsync({ RxHelper.runAsync { refreshPoTokenIfPostponed() } }, waitMs)
                return
            }
        } catch (e: Exception) {
            // Not stuck: the next fetch asks for a refresh again
            Log.e(TAG, "Can't postpone the poToken refresh: %s", e.message)
            mPoTokenRefresh.set(false)
            return
        }

        refreshPoTokenNow()
    }

    /**
     * The start that postponed the refresh ran for START_HOLD_MAX_MS, its end not told: the refresh isn't held up longer. Nothing to do
     * when the start's end ran it already.
     */
    private fun refreshPoTokenIfPostponed() {
        val isPostponed = synchronized(mStartLock) {
            val isPostponed = mIsPoTokenRefreshPostponed
            mIsPoTokenRefreshPostponed = false
            isPostponed
        }

        if (isPostponed) {
            refreshPoTokenUnlessStarting()
        }
    }

    private fun refreshPoTokenNow() {
        try {
            // Swapped not while a fetch runs: its request and its streams would have different ones, the living room id taken from the
            // new one (see PoTokenGate#getLivingRoomPoTokenId). A fetch doesn't wait for it being made.
            PoTokenGate.refreshPoToken(getVideoInfoService().nextClient) { swap -> withLock(LOCK_POTOKEN_SWAP) { swap() } }
        } catch (e: Exception) {
            Log.e(TAG, "Can't make the poToken again: %s", e.message)
        } finally {
            mPoTokenRefresh.set(false)
        }

        try {
            // The new one's, or this one's again after it failed
            timePoTokenRefresh()
        } catch (e: Exception) {
            Log.e(TAG, "Can't time the poToken refresh: %s", e.message)
        }
    }

    /**
     * The app info due its refresh soon is got again in the background, and the player of a new url loaded: the next fetch doesn't
     * load it (see AppService#refreshPlayerData). Later, like the poToken's: the player's load is heavy, and the video starting needs
     * the device. Also called once a new TV player stood in for is preprocessed, for its swap (see AppServiceCoreCached#getStandIn).
     */
    @JvmStatic
    fun refreshPlayerDataLater() {
        // Called in the fetch's finally: nothing thrown here may replace its result
        try {
            if (!AppService.instance().isPlayerDataToRefresh() || !mPlayerDataRefresh.compareAndSet(false, true)) {
                return
            }

            // The delay ends on a computation thread, which isn't for work that waits
            RxHelper.runAsync({
                RxHelper.runAsync {
                    try {
                        val client = getVideoInfoService().nextClient
                        // The new player made ready first, while fetches run: its load is what a fetch waited for (BG2Y27G3: 2.3 s, the
                        // refresh 8.4 s into it)
                        AppService.instance().preparePlayerDataRefresh(client)
                        // Its swap not while a fetch runs: its request and its decipher would go by different players, and the solver
                        // keeps one only (see TclChallengeProvider). A fetch started meanwhile waits for it.
                        withLock(LOCK_PLAYER_DATA_REFRESH) {
                            AppService.instance().refreshPlayerData(client)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Can't refresh the player data: %s", e.message)
                    } finally {
                        mPlayerDataRefresh.set(false)
                    }
                }
            }, REFRESH_DELAY_MS)
        } catch (e: Exception) {
            Log.e(TAG, "Can't check the player data: %s", e.message)
        }
    }

    /**
     * Why a step threw, e.g. "PoTokenException: TvPoTokenWebView4: failed to initialize within the specified time", "TLS failed
     * (www.google.com)": its class alone said nothing of why (V4JDT2VM, T8NCYJMZ: "PoTokenException"). At most WARM_UP_FAILURE_CHARS.
     */
    @JvmStatic
    internal fun describeWarmUpFailure(e: Throwable): String {
        val connection = ConnectionErrors.describeWithHost(e)

        if (connection != null) {
            return connection
        }

        val message = e.message?.takeIf { it.isNotBlank() } ?: return e.javaClass.simpleName
        val text = "${e.javaClass.simpleName}: $message"

        return if (text.length > WARM_UP_FAILURE_CHARS) text.substring(0, WARM_UP_FAILURE_CHARS) + "…" else text
    }

    /**
     * The step's stages are its detail (see FetchStages#describeWarmUp): e.g. whether the player data's player was preprocessed, and
     * how long that took, which only a fetch that waited for it showed before
     *
     * @param warmUp how the step ended (see WARM_UP_READY…)
     */
    private fun runWarmUp(step: String, run: WarmUps.Recorder, warmUp: () -> String) {
        mWarmUpStep = step
        val recorder = run.beginStep(step)
        val stagesBefore = FetchStages.countWarmUpStages()
        var result: String? = null

        try {
            result = warmUp()
        } catch (e: Exception) {
            Log.e(TAG, "Can't warm up the %s: %s", step, e.message)
            result = describeWarmUpFailure(e)
        } finally {
            mWarmUpStep = null
            recorder.end(result, FetchStages.describeWarmUp(stagesBefore))
        }
    }

    /**
     * With a client picked for the video, its formats were the legacy clients' (see selectPlaybackFormatInfo): those are switched, past
     * the picked one. Not forced, the client's poToken is reset instead when it can be (see PoTokenGate#resetCache): the client stays.
     *
     * @return the client tried next (see getClientName) when that's another one, null when it stays the one before, its poToken reset.
     * The error fixer's switch_next_client read as a switch when it only reset TV's poToken (WVE7ZKDD #2: the reload stayed on TV, and the
     * poToken made again was 2.2 s of its 5.3 s). Two switches with no fetch between them name the same next client: the second reads as
     * staying.
     */
    @JvmStatic
    fun switchNextFormat(force: Boolean): String? {
        val before = getClientName()

        // A video with a client or a stream type picked was fetched from the legacy clients (see isInnertubeFirst): they're switched
        if (mTryInnertubeFirst && !mInnertubeResult.isUnplayable && !getVideoInfoService().hasPickedClient()
                && !getVideoInfoService().hasPickedStreamType()) {
            if (!force && mInnertubeResult.client?.let { PoTokenGate.resetCache(it) } ?: false)
                return null

            mTryInnertubeFirst = false
        } else {
            val endReached: Boolean = getVideoInfoService().switchNextFormat(force)
            if (endReached)
                mTryInnertubeFirst = true
        }

        val after = getClientName()

        return if (force || after != before) after else null
    }

    /**
     * Innertube when it's tried first, else the legacy client in use (see VideoInfoService#getClientName)
     */
    @JvmStatic
    fun getClientName(): String {
        return if (mTryInnertubeFirst) INNERTUBE_CLIENT else getVideoInfoService().clientName
    }

    /**
     * The account changed: its poToken too (see PoTokenGate#getTvPotMakeReason)
     */
    @JvmStatic
    fun resetFormatForAccount() {
        getVideoInfoService().resetInfoType(PoTokenGate.MADE_ACCOUNT_SWITCH)
    }

    @JvmStatic
    fun resetFormat() {
        getVideoInfoService().resetInfoType(PoTokenGate.MADE_RESET)
    }

    @JvmStatic
    fun resetClient() {
        getVideoInfoService().resetClient()
    }

    /**
     * The video's formats are fetched again, asked of the client first (see VideoInfoService#pickClient). Not a client of the order
     * (see MediaServiceData#getClientOrder): nothing changes.
     */
    @JvmStatic
    fun pickClient(videoId: String, clientName: String) {
        val client = AppClient.values().firstOrNull { it.name == clientName } ?: return

        getVideoInfoService().pickClient(videoId, client)
        invalidateCache()
    }

    /**
     * See VideoInfoService#onMediaRefused
     */
    @JvmStatic
    fun onMediaRefused(videoId: String, clientName: String, isPlainFile: Boolean) {
        val client = AppClient.values().firstOrNull { it.name == clientName } ?: return

        getVideoInfoService().onMediaRefused(videoId, client, isPlainFile)
    }

    /**
     * The client refused a video, and played none since: what it gave for another one before now may be refused the same, after the start
     * waited for it. A1Y4TYF9 #12-#17: TV_SAMSUNG's formats fetched ahead, 290 and 370 s old, answered 403 at the first request of two
     * videos in a row. Fetched again as the video opens, they're as new as can be, and the clients that refused are asked last.
     */
    @JvmStatic
    fun dropOldFormats(clientName: String) {
        val nowMs = System.currentTimeMillis()

        mCache.drop { (it.getClientInfo() as? AppClient)?.name == clientName && nowMs - it.getCreatedTimeMs() > NEW_FORMATS_MS }
    }

    /**
     * See VideoInfoService#refreshWithClient
     */
    @JvmStatic
    fun refreshWithClient(videoId: String, clientName: String) {
        val client = AppClient.values().firstOrNull { it.name == clientName } ?: return

        getVideoInfoService().refreshWithClient(videoId, client)
    }

    @JvmStatic
    fun clearPickedClient() {
        getVideoInfoService().clearPickedClient()
    }

    /**
     * The video's formats are fetched again for the stream type (see VideoInfoService#pickStreamType)
     *
     * @param streamType ServiceManager.STREAM_TYPE_SABR or ServiceManager.STREAM_TYPE_DASH
     */
    @JvmStatic
    fun pickStreamType(videoId: String, streamType: Int) {
        getVideoInfoService().pickStreamType(videoId, streamType)
        invalidateCache()
    }

    @JvmStatic
    fun clearPickedStreamType() {
        getVideoInfoService().clearPickedStreamType()
    }

    @JvmStatic
    fun invalidateCache() {
        mCache.clear()
    }

    /**
     * Changed: the format info kept (e.g. the next video's, fetched ahead) was fetched the other way, it isn't reused
     */
    @JvmStatic
    fun allowRestrictedVideos(allow: Boolean) {
        if (getVideoInfoService().isRestrictedVideosAllowed == allow) {
            return
        }

        invalidateCache()
        getVideoInfoService().isRestrictedVideosAllowed = allow
    }

    @JvmStatic
    fun syncWithAuthInfoIfNeeded(formatInfo: MediaItemFormatInfo?) {
        if (formatInfo == null) {
            return
        }

        if (shouldBeSynced(formatInfo) && !formatInfo.isSynced()) {
            val videoInfo = getVideoInfoService().getAuthVideoInfo(formatInfo.getVideoId(), formatInfo.getClickTrackingParams())
            formatInfo.sync(YouTubeMediaItemFormatInfo.from(videoInfo))
        }

        if (shouldBeSynced(formatInfo)) { // still not synced
            throw IllegalStateException("Update history error: the format should be synced first")
        }
    }

    private fun shouldBeSynced(formatInfo: MediaItemFormatInfo): Boolean {
        return !formatInfo.isAuth() && !formatInfo.isUnplayable() && getSignInService().isSigned
    }

    private fun selectPlaybackFormatInfo(videoId: String, clickTrackingParams: String?): MediaItemFormatInfo? {
        // Nobody waits for it, and another fetch went on beside it (see takeLock): nothing more is asked for it
        if (isSuperseded())
            return null

        // A clear while it runs (from any thread) drops what it gets (see setCachedFormatInfo)
        unlessSuperseded { mFetchClears = mCache.clears }

        // Its attempts were recorded when it was fetched ahead, and what that fetch left is its now
        mCache.takePrefetched(videoId) { write -> writeUnlessSuperseded(write) }?.let {
            unlessSuperseded { mPrefetchedState?.let { state -> setFetchState(state) } }
            FetchStages.mark("cached", describePrefetched(ClientAttempts.get(videoId)))
            return it
        }

        // Refused by every client moments ago, as it was fetched ahead: its attempts are kept too
        getPrefetchRefusal(videoId)?.let {
            unlessSuperseded {
                mPrefetchRefusal = null
                setFetchState(it.state)
            }
            FetchStages.mark("cached", describePrefetched(ClientAttempts.get(videoId)))
            return it.formatInfo
        }

        // Fetched again: the attempts are this fetch's. A cached one keeps the attempts it was fetched with.
        if (getCachedFormatInfo(videoId) == null) {
            ClientAttempts.clear(videoId)
        }

        val isInnertubeFirst = isInnertubeFirst(videoId)
        var formatInfo = getPrimaryProvider(isInnertubeFirst)(videoId, clickTrackingParams)

        if (formatInfo != null && formatInfo.isUnplayable()) {
            formatInfo = getSecondaryProvider(isInnertubeFirst)(videoId, clickTrackingParams)
        }

        return formatInfo
    }

    /**
     * The detail of the cached mark of formats fetched ahead: PREFETCHED, then what the clients before the one that gave them answered,
     * the ones in a row that answered the same in one, e.g. "prefetched, after TV, TV_SAMSUNG unplayable LOGIN_REQUIRED: Sign in to
     * confirm you're not a bot". A start's own fetch has a row for each attempt; the prefetch's had none, and a start on WEB after ten
     * on TV didn't say why (EENAQFZF -UJLISx_uoI, qVqLUM-wjNc).
     *
     * @param attempts the prefetch's, in the order they were tried (see ClientAttempts)
     */
    internal fun describePrefetched(attempts: List<Attempt>): String {
        val groups = mutableListOf<Pair<MutableList<String>, String>>()

        for (attempt in attempts) {
            if (attempt.result == ClientAttempts.RESULT_OK) {
                continue
            }

            val description = attempt.describe()
            val last = groups.lastOrNull()

            if (last != null && last.second == description) {
                last.first.add(attempt.client)
            } else {
                groups.add(Pair(mutableListOf(attempt.client), description))
            }
        }

        if (groups.isEmpty()) {
            return PREFETCHED
        }

        return "$PREFETCHED, after " + groups.joinToString("; ") { (clients, description) ->
            clients.joinToString(", ") + " " + description
        }
    }

    /**
     * Not for a video with a client picked: that one is a legacy client, asked first (see VideoInfoService#pickClient). Nor with a stream
     * type picked: the legacy clients' answers are tested for it (see VideoInfoService#pickStreamType).
     */
    private fun isInnertubeFirst(videoId: String): Boolean =
        mTryInnertubeFirst && getVideoInfoService().getPickedClient(videoId) == null
                && getVideoInfoService().getPickedStreamType(videoId) == 0

    private fun toAttempt(formatInfo: MediaItemFormatInfo?): Attempt {
        return when {
            // No response: it couldn't connect, which RetrofitHelper doesn't throw. Not the server answering with nothing. Left there:
            // the fetch that gives nothing says why (see RxHelper.NULL_RESULT).
            formatInfo == null -> RetrofitHelper.peekConnectException()?.let { Attempt.exception(INNERTUBE_CLIENT, it) }
                ?: Attempt.nullResponse(INNERTUBE_CLIENT)
            formatInfo.isUnplayable() -> Attempt.unplayable(INNERTUBE_CLIENT, formatInfo.getPlayabilityStatus(), formatInfo.getPlayabilityReason(),
                false, (formatInfo as? MediaItemFormatInfoImpl)?.getUnplayableCause(),
                (formatInfo as? MediaItemFormatInfoImpl)?.isAgeGated() == true)
            else -> Attempt.ok(INNERTUBE_CLIENT)
        }
    }

    private fun getPrimaryProvider(isInnertubeFirst: Boolean): (String, String?) -> MediaItemFormatInfo? {
        return if (isInnertubeFirst) mInnertubeProvider else mLegacyProvider
    }

    private fun getSecondaryProvider(isInnertubeFirst: Boolean): (String, String?) -> MediaItemFormatInfo? {
        return if (isInnertubeFirst) mLegacyProvider else mInnertubeProvider
    }

    private fun getFormatInfoInnertube(videoId: String, clickTrackingParams: String?): MediaItemFormatInfo? {
        //videoId = "K04WmBtVsOs"; // the testing video: Memories of Memories

        val cachedFormatInfo: MediaItemFormatInfo? = getCachedFormatInfo(videoId)

        if (cachedFormatInfo != null) {
            FetchStages.mark("cached", null)
            return cachedFormatInfo
        }

        checkSigned()

        AppService.instance().resetClientPlaybackNonce() // history fix: unique value per each video info

        val formatInfo = FetchStages.time("innertube", null) { InnertubeService.createFormatInfo(videoId) }

        // As the legacy clients' response does (see VideoInfoService#getVideoInfo). On the fetch's thread: its URLs are made lazily.
        if (formatInfo != null && !formatInfo.isUnplayable()) {
            resolveHostAhead(getStreamUrl(formatInfo))
        }

        setCachedFormatInfo(formatInfo, clickTrackingParams)

        return formatInfo
    }

    private fun getFormatInfoLegacy(videoId: String?, clickTrackingParams: String?): MediaItemFormatInfo? {
        val cachedFormatInfo = getCachedFormatInfo(videoId)

        if (cachedFormatInfo != null) {
            FetchStages.mark("cached", null)
            return cachedFormatInfo
        }

        startAhead(videoId)

        checkSigned()

        val videoInfo = try {
            getVideoInfoService().getVideoInfo(videoId, clickTrackingParams)
        } finally {
            PoTokenGate.onFetchEnded()
        }

        val formatInfo = YouTubeMediaItemFormatInfo.from(videoInfo)

        setCachedFormatInfo(formatInfo, clickTrackingParams)

        return formatInfo
    }

    /**
     * The formats the video was fetched with last, still usable, null for none. Read from anywhere, past the fetches' lock: a fetch of
     * them has another video's prefetch cancelled first (see yieldLock).
     */
    @JvmStatic
    fun getCachedFormatInfo(videoId: String?): MediaItemFormatInfo? {
        return mCache.get(videoId)
    }

    private fun setCachedFormatInfo(formatInfo: MediaItemFormatInfo?, clickTrackingParams: String?) {
        // Not those of a fetch another one went on beside (see takeLock): the poToken or the player may have been swapped under it
        // since, and the fetch beside it may have cached its own
        unlessSuperseded { mCache.put(formatInfo, mFetchClears) }

        if (formatInfo != null && !formatInfo.isUnplayable()) {
            formatInfo.setClickTrackingParams(clickTrackingParams)
        }
    }

    private fun persistFormatInfoType(formatInfo: MediaItemFormatInfo?) {
        if (!GlobalPreferences.isInitialized()) {
            return
        }

        val appClient = formatInfo?.clientInfo as? AppClient

        val videoInfoType = appClient?.ordinal ?: -1

        if (getData().videoInfoType != videoInfoType)
            getData().videoInfoType = videoInfoType
    }

    private fun checkSigned() {
        FetchStages.time("sign-in", null) { getSignInService().checkAuth() }
    }

    private fun getSignInService(): YouTubeSignInService {
        return YouTubeSignInService.instance()
    }

    private fun getVideoInfoService(): VideoInfoService {
        return VideoInfoService.instance()
    }

    private fun getData(): MediaServiceData {
        return MediaServiceData.instance()
    }
}