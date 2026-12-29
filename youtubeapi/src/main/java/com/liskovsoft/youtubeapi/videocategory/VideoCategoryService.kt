package com.liskovsoft.youtubeapi.videocategory

import android.os.SystemClock
import com.google.gson.Gson
import com.liskovsoft.googleapi.youtubedata3.YouTubeDataApi
import com.liskovsoft.googleapi.youtubedata3.data.SnippetResponse
import com.liskovsoft.googleapi.youtubedata3.data.SnippetWrapper
import com.liskovsoft.googleapi.youtubedata3.data.getCategoryId
import com.liskovsoft.googleapi.youtubedata3.data.getChannelTitle
import com.liskovsoft.googleapi.youtubedata3.data.getChannelUrl
import com.liskovsoft.googleapi.youtubedata3.data.getTitle
import com.liskovsoft.googleapi.youtubedata3.data.getPublishedAt
import com.liskovsoft.googleapi.youtubedata3.data.getTopics
import com.liskovsoft.googleapi.youtubedata3.data.getViewCount
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.mediaserviceinterfaces.data.VideoCategory
import com.liskovsoft.mediaserviceinterfaces.data.VideoChannel
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.common.helpers.PostDataType
import com.liskovsoft.youtubeapi.common.helpers.QueryBuilder
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData
import okhttp3.HttpUrl
import retrofit2.Call
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The categories of videos (e.g. "Music") and, with the user's own Data API key, their topics.
 * The same sources give the publish dates (e.g. of the shorts, whose cards come without).
 * Only the player tells the live streams that ended (e.g. on the History cards, which come without the date that says it).
 * Only the Data API gives the channels of many videos at once, with their handles.<br/>
 * With a key, one Data API request covers 50 videos. Without one, or when it fails, it's one player request per video:
 * only the player response carries the category and the date (microformat). It's there even when the video isn't playable
 * with this client, so no po token or signature is needed.<br/>
 * YouTube's bot check refuses some of those requests, more of them to a new visitor (e.g. after an install): they go as the clients
 * it refuses least, and a video refused isn't taken for one without a category or a date (see [isRefused]).<br/>
 * The shared Data API key (constants.json) is never used here: every install shares its quota.
 */
internal object VideoCategoryService {
    private val TAG = VideoCategoryService::class.java.simpleName
    // The requests the bot check refused on an emulator with a new visitor (2026-12-28): none of 80 of TV_SIMPLY, none of 140 of
    // WEB_MUSIC, 62 of 140 of WEB, 9 of 20 of MWEB. TV_SIMPLY's answer has no microformat, so it's for the title and the live streams.
    private val DETAILS_CLIENT = AppClient.TV_SIMPLY
    // Asked in this order. WEB_MUSIC doesn't tell the date of a live or upcoming stream, WEB does. Else they tell the same.
    private val MICROFORMAT_CLIENTS = arrayOf(AppClient.WEB_MUSIC, AppClient.WEB)
    private const val REFUSED_PAUSE_MS = 10 * 60 * 1_000L // as long as the player's (see VideoInfoService#BOT_CHECK_SKIP_MS)
    private const val STATUS_LOGIN_REQUIRED = "LOGIN_REQUIRED"
    private const val MAX_PARALLEL_REQUESTS = 8
    private const val TIMEOUT_MS = 10_000L // the caller waits for the whole batch
    private const val DATA_API_TIMEOUT_MS = 5_000L // the player lookup still has its own time after it
    private const val MAX_RETRIES = 2
    private const val MAX_DATA_API_IDS = 50
    private const val KEY_ERROR_PAUSE_MS = 60 * 60 * 1_000L
    private const val QUOTA_TIME_ZONE = "America/Los_Angeles" // the daily quota resets at midnight Pacific Time
    private const val CHECK_VIDEO_ID = "jNQXAC9IVRw"
    private val QUOTA_REASONS = listOf("quotaExceeded", "dailyLimitExceeded")
    private const val NO_DATE = 0L // the video has no date (e.g. private)
    // The offset that ends a date, e.g. "-07:00" ("Z" is UTC)
    private val DATE_OFFSET = Regex("([+-])(\\d{2}):?(\\d{2})$")
    // The Data API gives the category id, the player its name (in English)
    private val CATEGORY_NAMES = mapOf(
        "1" to "Film & Animation", "2" to "Autos & Vehicles", "10" to "Music", "15" to "Pets & Animals", "17" to "Sports",
        "18" to "Short Movies", "19" to "Travel & Events", "20" to "Gaming", "21" to "Videoblogging", "22" to "People & Blogs",
        "23" to "Comedy", "24" to "Entertainment", "25" to "News & Politics", "26" to "Howto & Style", "27" to "Education",
        "28" to "Science & Technology", "29" to "Nonprofits & Activism", "30" to "Movies", "31" to "Anime/Animation",
        "32" to "Action/Adventure", "33" to "Classics", "34" to "Comedy", "35" to "Documentary", "36" to "Drama", "37" to "Family",
        "38" to "Foreign", "39" to "Horror", "40" to "Sci-Fi/Fantasy", "41" to "Thriller", "42" to "Shorts", "43" to "Shows",
        "44" to "Trailers")
    private var mVideoCategoryApi = RetrofitHelper.create(VideoCategoryApi::class.java)
    private val mYouTubeDataApi = RetrofitHelper.create(YouTubeDataApi::class.java)
    private val mExecutor = Executors.newFixedThreadPool(MAX_PARALLEL_REQUESTS)
    // The key that failed (e.g. out of quota) isn't tried again until then
    @Volatile
    private var mFailedKey: String? = null
    @Volatile
    private var mRetryKeyAfterMs = 0L
    // The lookup of a video (see getMicroformatResult) -> till when it isn't asked again, elapsed realtime. The cards wait for the
    // lookups: while YouTube refuses them, each load would wait for the same ones.
    private val mRefusedUntilMs = ConcurrentHashMap<String, Long>()

    /**
     * @return video id -> category. Failed videos are left out.
     */
    @JvmStatic
    fun getCategories(videoIds: List<String>): Map<String, VideoCategory> {
        val ids = videoIds.distinct()

        if (ids.isEmpty()) {
            return emptyMap()
        }

        val result = mutableMapOf<String, VideoCategory>()

        getDataApiKey()?.let { result.putAll(getDataApiCategories(ids, it)) }

        val dataApiCount = result.size

        result.putAll(getPlayerCategories(ids.filterNot { result.containsKey(it) }))

        Log.d(TAG, "Categories of %s videos: %s from the Data API, %s from the player", ids.size, dataApiCount, result.size - dataApiCount)

        return result
    }

    /**
     * The Data API only, no player fallback (e.g. for videos whose category is known already)
     * @return video id -> category with topics, empty without a usable key. Failed videos are left out.
     */
    @JvmStatic
    fun getTopics(videoIds: List<String>): Map<String, VideoCategory> {
        val ids = videoIds.distinct()
        val key = getDataApiKey()

        if (ids.isEmpty() || key == null) {
            return emptyMap()
        }

        val result = getDataApiCategories(ids, key)

        Log.d(TAG, "Topics of %s videos: %s from the Data API", ids.size, result.size)

        return result
    }

    /**
     * The Data API with the user's own key, the player for the videos it didn't give
     * @return video id -> publish time (ms), [NO_DATE] when the video has none. Failed videos are left out.
     */
    @JvmStatic
    fun getPublishedDates(videoIds: List<String>): Map<String, Long> {
        val ids = videoIds.distinct()

        if (ids.isEmpty()) {
            return emptyMap()
        }

        val result = mutableMapOf<String, Long>()

        getDataApiKey()?.let { result.putAll(getDataApiDates(ids, it)) }

        val dataApiCount = result.size

        result.putAll(getPlayerValues(ids.filterNot { result.containsKey(it) }, ::getPublishedDate))

        Log.d(TAG, "Publish dates of %s videos: %s from the Data API, %s from the player", ids.size, dataApiCount, result.size - dataApiCount)

        return result
    }

    /**
     * The channel's name, the view count and the publish date of the videos, as they are now (e.g. for a playlist kept on this
     * device, whose cards were saved with the texts of then). The Data API with the user's own key, then the player for the ones of
     * [playerVideoIds] it didn't give: one request per video.
     * @return video id -> details. Failed videos are left out. One the player told nothing of (e.g. deleted) has its details null.
     */
    @JvmStatic
    fun getVideoCardDetails(videoIds: List<String>, playerVideoIds: Collection<String>): Map<String, VideoCardDetails> {
        val ids = videoIds.distinct()

        if (ids.isEmpty()) {
            return emptyMap()
        }

        val result = mutableMapOf<String, VideoCardDetails>()

        getDataApiKey()?.let { result.putAll(getDataApiCardDetails(ids, it)) }

        val dataApiCount = result.size

        result.putAll(getPlayerValues(ids.filter { it in playerVideoIds && !result.containsKey(it) }, ::getCardDetails))

        Log.d(TAG, "Card details of %s videos: %s from the Data API, %s from the player", ids.size, dataApiCount, result.size - dataApiCount)

        return result
    }

    /**
     * The Data API only, two requests per 50 videos (the channels, then their handles and names): the player has no handle,
     * the caller looks up the rest its own way
     * @return video id -> the channel that uploaded it, empty without a usable key.
     * The videos whose channel has no handle, or whose lookup failed, are left out.
     */
    @JvmStatic
    fun getVideoChannels(videoIds: List<String>): Map<String, VideoChannel> {
        val ids = videoIds.distinct()
        val key = getDataApiKey()

        if (ids.isEmpty() || key == null) {
            return emptyMap()
        }

        val channelIds = mutableMapOf<String, String>()

        getDataApiItems(ids, key) {
            requestDataApi(DataApiCalls.PURPOSE_VIDEO_CHANNELS, mYouTubeDataApi.getVideoChannelIds(it.joinToString(","), key))
        }.forEach { item ->
            val videoId = item.id ?: return@forEach
            item.snippet?.channelId?.let { channelIds[videoId] = it }
        }

        val channels = mutableMapOf<String, SnippetWrapper>()

        getDataApiItems(channelIds.values.distinct(), key) {
            requestDataApi(DataApiCalls.PURPOSE_CHANNEL_HANDLES, mYouTubeDataApi.getChannelUrls(it.joinToString(","), key))
        }.forEach { item ->
            item.id?.let { channels[it] = item }
        }

        val result = combineChannels(channelIds, channels.mapValues { it.value.getChannelUrl() }, channels.mapValues { it.value.getTitle() })

        Log.d(TAG, "Channels of %s videos: %s from the Data API", ids.size, result.size)

        return result
    }

    /**
     * @param channelIds video id -> its channel id
     * @param channelUrls channel id -> its custom url: the handle, or an older custom url without the "@" that isn't one
     * @param channelTitles channel id -> its name
     * @return video id -> its channel, the ones with a handle
     */
    @JvmStatic
    internal fun combineChannels(channelIds: Map<String, String>, channelUrls: Map<String, String?>,
                                 channelTitles: Map<String, String?>): Map<String, VideoChannel> {
        val result = mutableMapOf<String, VideoChannel>()

        for ((videoId, channelId) in channelIds) {
            val handle = channelUrls[channelId]?.takeIf { it.length > 1 && it.startsWith("@") } ?: continue
            result[videoId] = VideoChannelItem(channelId, handle, channelTitles[channelId])
        }

        return result
    }

    /**
     * The player only: the Data API gives a premiere the same live details as a stream
     * @return video id -> the video is a live stream that ended. The live and upcoming ones are left out, like the failed ones.
     */
    @JvmStatic
    fun getStreamed(videoIds: List<String>): Map<String, Boolean> {
        val ids = videoIds.distinct()

        if (ids.isEmpty()) {
            return emptyMap()
        }

        val result = getPlayerValues(ids, ::getStreamed)

        Log.d(TAG, "Live streams of %s videos: %s known, %s streamed", ids.size, result.size, result.count { it.value })

        return result
    }

    /**
     * One Data API request (1 quota unit)
     * @return why the key doesn't work, empty when it works
     */
    @JvmStatic
    fun checkKey(key: String): String {
        val result = requestTopics(listOf(CHECK_VIDEO_ID), key, DataApiCalls.PURPOSE_KEY_CHECK)

        val error = result.error ?: run {
            if (key == mFailedKey) {
                mFailedKey = null
            }

            return ""
        }

        return error.message
    }

    private fun getDataApiKey(): String? {
        val key = MediaServiceData.instance().dataApiKey ?: return null

        return if (key == mFailedKey && System.currentTimeMillis() < mRetryKeyAfterMs) null else key
    }

    /**
     * @return the videos found. The ones missing are left to the player lookup.
     */
    private fun getDataApiCategories(videoIds: List<String>, key: String): Map<String, VideoCategory> {
        val result = mutableMapOf<String, VideoCategory>()

        getDataApiItems(videoIds, key) { requestTopics(it, key) }.forEach { item ->
            val videoId = item.id ?: return@forEach
            val categoryId = item.getCategoryId()
            result[videoId] = VideoCategoryItem(CATEGORY_NAMES[categoryId] ?: categoryId ?: "", item.getTopics())
        }

        return result
    }

    /**
     * @return the videos found. The ones missing are left to the player lookup (e.g. private).
     */
    private fun getDataApiDates(videoIds: List<String>, key: String): Map<String, Long> {
        val result = mutableMapOf<String, Long>()

        getDataApiItems(videoIds, key) {
            requestDataApi(DataApiCalls.PURPOSE_DATES, mYouTubeDataApi.getVideoPublishedDates(it.joinToString(","), key))
        }.forEach { item ->
            val videoId = item.id ?: return@forEach
            parseDateMs(item.getPublishedAt())?.let { result[videoId] = it }
        }

        return result
    }

    /**
     * @return the videos found. The ones missing are left to the player lookup (e.g. private).
     */
    private fun getDataApiCardDetails(videoIds: List<String>, key: String): Map<String, VideoCardDetails> {
        val result = mutableMapOf<String, VideoCardDetails>()

        getDataApiItems(videoIds, key) {
            requestDataApi(DataApiCalls.PURPOSE_CARD_DETAILS, mYouTubeDataApi.getVideoCardDetails(it.joinToString(","), key))
        }.forEach { item ->
            val videoId = item.id ?: return@forEach
            result[videoId] = VideoCardDetails(item.getChannelTitle(), item.getViewCount(), parseDateMs(item.getPublishedAt()))
        }

        return result
    }

    /**
     * Up to 50 videos per request, the requests run in parallel. A key error pauses the key (see [onKeyError]).
     * @return the items of the requests that worked
     */
    private fun getDataApiItems(videoIds: List<String>, key: String, request: (List<String>) -> DataApiResult): List<SnippetWrapper> {
        val tasks = videoIds.chunked(MAX_DATA_API_IDS).map { ids -> Callable { request(ids) } }

        // The unfinished ones are cancelled on timeout
        val futures = mExecutor.invokeAll(tasks, DATA_API_TIMEOUT_MS, TimeUnit.MILLISECONDS)

        val result = mutableListOf<SnippetWrapper>()

        for (future in futures) {
            if (future.isCancelled) {
                continue
            }

            val dataApiResult = runCatching { future.get() }.getOrNull() ?: continue
            val error = dataApiResult.error

            if (error != null) {
                onKeyError(key, error)
                continue
            }

            dataApiResult.response?.items?.forEach { item -> item?.let { result.add(it) } }
        }

        return result
    }

    private fun onKeyError(key: String, error: DataApiError) {
        Log.e(TAG, "Data API error %s: %s", error.code, error.message)

        val pauseUntilMs = when {
            error.reason in QUOTA_REASONS -> getQuotaResetMs()
            error.code == 400 || error.code == 401 || error.code == 403 -> System.currentTimeMillis() + KEY_ERROR_PAUSE_MS // e.g. a wrong key
            else -> return // e.g. a network error, try again with the next batch
        }

        mRetryKeyAfterMs = pauseUntilMs
        mFailedKey = key
    }

    private fun getQuotaResetMs(): Long {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone(QUOTA_TIME_ZONE))
        calendar.add(Calendar.DAY_OF_YEAR, 1)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private fun requestTopics(videoIds: List<String>, key: String, purpose: String = DataApiCalls.PURPOSE_TOPICS): DataApiResult {
        return requestDataApi(purpose, mYouTubeDataApi.getVideoTopics(videoIds.joinToString(","), key))
    }

    /**
     * Told to the app's diagnostics as it ends (see DataApiCalls)
     *
     * @param purpose one of DataApiCalls' PURPOSE_ constants
     */
    private fun requestDataApi(purpose: String, wrapper: Call<SnippetResponse?>): DataApiResult {
        val ts = System.currentTimeMillis()
        val startNs = System.nanoTime()
        val url = runCatching { wrapper.request().url }.getOrNull()

        val result = try {
            requestDataApi(wrapper, url?.host)
        } catch (e: RuntimeException) {
            tellCall(purpose, url, ts, startNs, null, e)
            throw e
        }

        tellCall(purpose, url, ts, startNs, result, null)

        return result
    }

    /**
     * Each error names the server's host after it, e.g. "timed out (www.googleapis.com)": the key's check tells it to the user
     *
     * @param host of the request
     */
    private fun requestDataApi(wrapper: Call<SnippetResponse?>, host: String?): DataApiResult {
        val response = try {
            RetrofitHelper.getResponse(wrapper)
        } catch (e: IllegalStateException) { // network error
            // Its message has the request's URL (see RetrofitHelper#getResponse)
            val connectionError = ConnectionErrors.describe(e)
            val message = ConnectionErrors.describeWithHost(e) ?: RetrofitHelper.withHost((e.cause ?: e).toString(), host)

            return DataApiResult(null, DataApiError(0, null, message, connectionError, connectionError == null && isInterrupted(e)))
        }

        if (response == null) { // it couldn't connect (see RetrofitHelper#takeConnectException)
            val connectException = RetrofitHelper.takeConnectException()
            val connectionError = connectException?.let { ConnectionErrors.describe(it) ?: ConnectionErrors.REFUSED }

            return DataApiResult(null, DataApiError(0, null, RetrofitHelper.withHost(connectionError ?: "empty answer", host),
                connectionError))
        }

        val code = response.code()

        if (!response.isSuccessful) {
            val body = runCatching { response.errorBody()?.string() }.getOrNull()
            val error = runCatching { Gson().fromJson(body, ErrorResponse::class.java)?.error }.getOrNull()

            // The one that answered, after any redirect
            return DataApiResult(null, DataApiError(code, error?.errors?.firstOrNull()?.reason,
                RetrofitHelper.withHost(error?.message ?: "HTTP $code", response.raw().request.url.host)), code)
        }

        return DataApiResult(response.body(), null, code)
    }

    /**
     * Without its query: the key and the video ids are never told
     *
     * @param thrown why it failed, when it was thrown rather than returned
     */
    private fun tellCall(purpose: String, url: HttpUrl?, ts: Long, startNs: Long, result: DataApiResult?, thrown: RuntimeException?) {
        val error = result?.error
        val outcome = when {
            thrown != null -> DataApiCalls.RESULT_FAILED
            error == null -> DataApiCalls.RESULT_OK
            error.code > 0 -> DataApiCalls.RESULT_HTTP_ERROR
            error.isCancelled -> DataApiCalls.RESULT_CANCELLED
            else -> DataApiCalls.RESULT_FAILED
        }
        val message = error?.message ?: thrown?.let { RetrofitHelper.withHost(it.toString(), url?.host) }
        val items = if (outcome == DataApiCalls.RESULT_OK) result?.response?.items?.size ?: 0 else -1

        // The lookup stopped waiting for it: it cancelled its future, which interrupts the thread (see getDataApiItems)
        DataApiCalls.tell(DataApiCalls.Call(purpose, url?.newBuilder()?.query(null)?.fragment(null)?.build()?.toString() ?: "", ts,
            url?.queryParameter("id")?.split(',')?.size ?: 0, (System.nanoTime() - startNs) / 1_000_000, outcome,
            result?.code ?: -1, items, error?.reason, message, error?.connectionError, Thread.currentThread().isInterrupted))
    }

    /**
     * The request was interrupted, not timed out: its thread was (the lookup stopped waiting for it, see getDataApiItems)
     */
    private fun isInterrupted(error: Throwable): Boolean {
        if (Thread.currentThread().isInterrupted) {
            return true
        }

        var cause: Throwable? = error

        while (cause != null) {
            if (cause is InterruptedIOException && cause !is SocketTimeoutException) {
                return true
            }

            val next = cause.cause
            cause = if (next === cause) null else next
        }

        return false
    }

    /**
     * @return video id -> category (empty when the video has none). Failed videos are left out.
     */
    private fun getPlayerCategories(videoIds: List<String>): Map<String, VideoCategory> {
        return getPlayerValues(videoIds, ::getCategory).mapValues { VideoCategoryItem(it.value, null) }
    }

    /**
     * One request per video, a few at a time.
     * @return video id -> what the lookup found. Failed videos are left out.
     */
    private fun <T> getPlayerValues(videoIds: List<String>, lookup: (String) -> T?): Map<String, T> {
        if (videoIds.isEmpty()) {
            return emptyMap()
        }

        val tasks = videoIds.map { videoId -> Callable { videoId to lookup(videoId) } }

        // The unfinished ones are cancelled on timeout
        val futures = mExecutor.invokeAll(tasks, TIMEOUT_MS, TimeUnit.MILLISECONDS)

        val result = mutableMapOf<String, T>()

        for (future in futures) {
            if (future.isCancelled) {
                continue
            }

            val (videoId, value) = runCatching { future.get() }.getOrNull() ?: continue
            value?.let { result[videoId] = it }
        }

        return result
    }

    /**
     * @return the category, empty when the video has none (e.g. private) or null when it isn't known: every request failed or was refused
     */
    private fun getCategory(videoId: String): String? {
        return getMicroformatResult(videoId, false)?.let { it.microformat?.playerMicroformatRenderer?.category ?: "" }
    }

    /**
     * @return the publish time (ms), [NO_DATE] when the video has none (e.g. private) or null when it isn't known: every request failed
     * or was refused
     */
    private fun getPublishedDate(videoId: String): Long? {
        return getMicroformatResult(videoId, true)?.let { getPublishedMs(it) ?: NO_DATE }
    }

    /**
     * The title as the channel wrote it: the player's isn't translated, whatever the language it's asked in, where the cards' is
     * (2026-12-28). One request, not tried again: the caller has its own way with a failure.
     * @return null when the response has none (e.g. a private video) or the request failed, which RetrofitHelper#takeFailureReason tells
     * @throws IllegalStateException the connection failed, e.g. timed out (a refused one is null, with the reason)
     */
    @JvmStatic
    fun getUnlocalizedTitle(videoId: String): String? {
        return RetrofitHelper.get(createPlayerCall(videoId, DETAILS_CLIENT), false)
            ?.videoDetails?.title?.takeIf { it.isNotBlank() }
    }

    /**
     * @return null when they aren't known: every request failed or was refused. What the response doesn't tell is null, all of it when it
     * tells nothing (e.g. a deleted video).
     */
    private fun getCardDetails(videoId: String): VideoCardDetails? {
        val result = getMicroformatResult(videoId, true) ?: return null
        val details = result.videoDetails

        return VideoCardDetails(result.microformat?.playerMicroformatRenderer?.pageOwnerDetails?.name ?: details?.author,
            details?.viewCount?.toLongOrNull(), getPublishedMs(result))
    }

    /**
     * @return whether the video is a live stream that ended, null when it's live or upcoming, or the response doesn't tell, or every
     * request failed
     */
    private fun getStreamed(videoId: String): Boolean? {
        return getPlayerResult(videoId, DETAILS_CLIENT)?.let { isStreamed(it) }
    }

    /**
     * A live stream that ended. A premiere isn't one, it has the live details too.
     * @return null while it's live or upcoming, or when the response doesn't tell (e.g. a bot check, a removed video): it isn't known yet
     */
    @JvmStatic
    internal fun isStreamed(result: VideoCategoryResult): Boolean? {
        val details = result.videoDetails ?: return null
        val isLiveContent = details.isLiveContent ?: return null

        if (details.isUpcoming == true || details.isLive == true) {
            return null
        }

        return isLiveContent
    }

    /**
     * The response of the first of [MICROFORMAT_CLIENTS] that tells it. When one is refused or its request fails, the next is asked, and
     * when they're refused, the video isn't asked for it again for a while ([REFUSED_PAUSE_MS]).
     * @param isDateNeeded the next client is asked too when the microformat has no date (e.g. WEB_MUSIC's of a live stream)
     * @return the response, without a microformat when the video has none (e.g. private, deleted). Null when it isn't known: a request
     * failed or was refused, and no other one tells it.
     */
    private fun getMicroformatResult(videoId: String, isDateNeeded: Boolean): VideoCategoryResult? {
        // Its own for the date: a live stream's may be refused where its category is told
        val lookup = if (isDateNeeded) "$videoId date" else videoId

        if (isRefusedLately(lookup)) {
            return null
        }

        var undated: VideoCategoryResult? = null
        var isRefused = false
        var isFailed = false

        for (client in MICROFORMAT_CLIENTS) {
            val result = getPlayerResult(videoId, client)

            if (result == null) {
                isFailed = true
            } else if (isRefused(result)) {
                isRefused = true
            } else if (isDateNeeded && result.microformat?.playerMicroformatRenderer != null && getPublishedMs(result) == null) {
                undated = result
            } else {
                return result
            }
        }

        // One whose request failed may tell it next time
        if (isRefused && !isFailed) {
            onRefused(lookup)
        }

        return if (isRefused || isFailed) null else undated
    }

    /**
     * YouTube refused the request, not the video: the bot check ("Sign in to confirm you're not a bot", in the language it's asked in).
     * The answer tells nothing of the video. A private video's has the same status with its messages, an age-restricted one's has the
     * details.
     */
    @JvmStatic
    internal fun isRefused(result: VideoCategoryResult): Boolean {
        val status = result.playabilityStatus ?: return false

        return status.status == STATUS_LOGIN_REQUIRED && status.messages.isNullOrEmpty() && result.videoDetails == null
    }

    private fun isRefusedLately(lookup: String): Boolean {
        return (mRefusedUntilMs[lookup] ?: return false) > SystemClock.elapsedRealtime()
    }

    private fun onRefused(lookup: String) {
        val nowMs = SystemClock.elapsedRealtime()

        mRefusedUntilMs.values.removeAll { it <= nowMs }
        mRefusedUntilMs[lookup] = nowMs + REFUSED_PAUSE_MS

        Log.d(TAG, "Refused: %s, not asked for %s min", lookup, REFUSED_PAUSE_MS / 60_000)
    }

    /**
     * @return the publish time (ms) or null when the response doesn't tell it
     */
    private fun getPublishedMs(result: VideoCategoryResult): Long? {
        val microformat = result.microformat?.playerMicroformatRenderer

        return parseDateMs(microformat?.publishDate ?: microformat?.uploadDate)?.takeIf { it > 0 }
    }

    /**
     * Retries a failed request [MAX_RETRIES] times.
     * @return null when every request failed
     */
    private fun getPlayerResult(videoId: String, client: AppClient): VideoCategoryResult? {
        for (attempt in 0..MAX_RETRIES) {
            if (Thread.currentThread().isInterrupted) {
                return null // the batch timed out or was dropped
            }

            val result = requestPlayer(videoId, client)

            if (result != null) {
                return result
            }
        }

        return null
    }

    /**
     * @param date e.g. "2026-09-27T09:00:14-07:00" (the player), "2026-09-27T16:00:14Z" (the Data API) or "2026-09-27"
     * @return the time (ms) or null when it can't be read
     */
    @JvmStatic
    internal fun parseDateMs(date: String?): Long? {
        if (date == null) {
            return null
        }

        val hasTime = date.contains('T')
        // The "X" pattern of the offset isn't there before Android 7
        val format = SimpleDateFormat(if (hasTime) "yyyy-MM-dd'T'HH:mm:ss" else "yyyy-MM-dd", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")

        val timeMs = runCatching { format.parse(date)?.time }.getOrNull() ?: return null
        val offset = (if (hasTime) DATE_OFFSET.find(date.substringAfter('T')) else null) ?: return timeMs
        val (sign, hours, minutes) = offset.destructured
        val offsetMs = (hours.toLong() * 60 + minutes.toLong()) * 60 * 1_000

        return if (sign == "+") timeMs - offsetMs else timeMs + offsetMs
    }

    /**
     * A call runs once: a retry needs a new one.<br/>
     * Without the playback's own data (its nonce and the player's signature timestamp), which would load YouTube's player JS first: what
     * the lookups are after is there without.
     */
    private fun createPlayerCall(videoId: String, client: AppClient): Call<VideoCategoryResult?> {
        val query = QueryBuilder(client)
            .setType(PostDataType.Browse)
            .setVideoId(videoId)
            .build()

        return mVideoCategoryApi.getVideoCategory(query, AppService.instance().visitorData,
            client.userAgent, client.innerTubeName, client.clientVersion)
    }

    private fun requestPlayer(videoId: String, client: AppClient): VideoCategoryResult? {
        val wrapper = createPlayerCall(videoId, client)

        // No auth: the lookup shouldn't touch the account
        RetrofitOkHttpHelper.addAuthSkip(wrapper.request())

        val response = try {
            RetrofitHelper.getResponse(wrapper)
        } catch (e: IllegalStateException) { // network error
            return null
        }

        return if (response?.isSuccessful == true) response.body() else null
    }

    /**
     * For testing (mocking) purposes only
     */
    internal fun setVideoCategoryApi(videoCategoryApi: VideoCategoryApi) {
        mVideoCategoryApi = videoCategoryApi
        mRefusedUntilMs.clear()
    }

    /**
     * @property code the server's answer, -1 for none
     */
    private class DataApiResult(val response: SnippetResponse?, val error: DataApiError?, val code: Int = -1)

    /**
     * @property code the server's answer, 0 for none
     * @property message with the server's host after it (see RetrofitHelper#withHost)
     * @property connectionError it couldn't connect, e.g. "timed out" (see ConnectionErrors)
     * @property isCancelled interrupted before its answer, not timed out
     */
    private class DataApiError(val code: Int, val reason: String?, val message: String, val connectionError: String? = null,
                               val isCancelled: Boolean = false)

    private data class ErrorResponse(val error: ErrorBody?)

    private data class ErrorBody(val code: Int?, val message: String?, val errors: List<ErrorItem?>?)

    private data class ErrorItem(val reason: String?)
}
