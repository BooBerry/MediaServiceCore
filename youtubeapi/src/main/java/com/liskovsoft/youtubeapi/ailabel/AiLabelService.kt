package com.liskovsoft.youtubeapi.ailabel

import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Tells the videos YouTube labels as made with AI before they're opened. No feed says it: not the cards, not the WEB player
 * response, not the Data API (2026-12-15). A video's own data does: the /next of the TV client (see WatchNextResult.isAiLabelled),
 * and the badge of its reel_item_watch, which is a quarter of the size and answers for any video, not only a short.<br/>
 * So it's one TV reel_item_watch request per video, a few at a time. On 240 videos of 12 searches (2026-12-15) the badge agreed
 * with /next on every one (17 labelled), and 20 videos took 0.7 s.<br/>
 * The badge has nothing that says what it is but its icon and its text, and the text follows the language. It's asked for in
 * English, so the label is the "AI" badge with the info icon whatever the language of the app: "Includes paid promotion" has
 * another icon, "Earns commission" none.
 */
internal object AiLabelService {
    private val TAG = AiLabelService::class.java.simpleName
    private val CLIENT = AppClient.TV // the WEB client's response has no badge
    private const val LANGUAGE = "en"
    private const val QUERY = "\"disablePlayerResponse\":true,\"playerRequest\":{\"videoId\":\"%s\"}"
    private const val STATUS_SUCCEEDED = "REEL_ITEM_WATCH_STATUS_SUCCEEDED"
    private const val ICON_INFO = "INFO"
    private const val LABEL_AI = "AI"
    private const val MAX_PARALLEL_REQUESTS = 8
    private const val TIMEOUT_MS = 10_000L // the caller waits for the whole batch
    private const val MAX_RETRIES = 1
    private val VIDEO_ID = Regex("[\\w-]+") // goes into the query as it is
    private val mAiLabelApi = RetrofitHelper.create(AiLabelApi::class.java)
    private val mExecutor = Executors.newFixedThreadPool(MAX_PARALLEL_REQUESTS)

    /**
     * One request per video, a few at a time.
     * @return video id -> YouTube labels it as made with AI. Failed videos are left out.
     */
    @JvmStatic
    fun getLabels(videoIds: List<String>): Map<String, Boolean> {
        val ids = videoIds.distinct().filter { VIDEO_ID.matches(it) }

        if (ids.isEmpty()) {
            return emptyMap()
        }

        val tasks = ids.map { videoId -> Callable { videoId to getLabel(videoId) } }

        // The unfinished ones are cancelled on timeout
        val futures = mExecutor.invokeAll(tasks, TIMEOUT_MS, TimeUnit.MILLISECONDS)

        val result = mutableMapOf<String, Boolean>()

        for (future in futures) {
            if (future.isCancelled) {
                continue
            }

            val (videoId, isLabelled) = runCatching { future.get() }.getOrNull() ?: continue
            isLabelled?.let { result[videoId] = it }
        }

        Log.d(TAG, "AI labels of %s videos: %s found, %s labelled", ids.size, result.size, result.count { it.value })

        return result
    }

    /**
     * The "AI" badge with the info icon, of a response in English (see [LANGUAGE]). A video that isn't there has no badge either.
     * @return null when the response doesn't tell (e.g. a bot check): it isn't known yet
     */
    @JvmStatic
    internal fun isAiLabelled(result: AiLabelResult): Boolean? {
        if (result.status != STATUS_SUCCEEDED) {
            return null
        }

        val badge = result.overlay?.reelPlayerOverlayRenderer?.badge?.metadataBadgeRenderer

        return badge?.icon?.iconType == ICON_INFO && badge.label == LABEL_AI
    }

    /**
     * Retries a failed request [MAX_RETRIES] times.
     * @return null when every request failed or the response doesn't tell
     */
    private fun getLabel(videoId: String): Boolean? {
        for (attempt in 0..MAX_RETRIES) {
            if (Thread.currentThread().isInterrupted) {
                return null // the batch timed out or was dropped
            }

            val result = requestLabel(videoId)

            if (result != null) {
                return isAiLabelled(result)
            }
        }

        return null
    }

    private fun requestLabel(videoId: String): AiLabelResult? {
        val query = PostDataHelper.createQueryInLanguage(CLIENT, String.format(QUERY, videoId), LANGUAGE)

        // A call runs once: a retry needs a new one
        val wrapper = mAiLabelApi.getAiLabel(query, AppService.instance().visitorData)

        // No auth: the lookup shouldn't touch the account
        RetrofitOkHttpHelper.addAuthSkip(wrapper.request())

        val response = try {
            RetrofitHelper.getResponse(wrapper)
        } catch (e: IllegalStateException) { // network error, its message names the host
            Log.e(TAG, "Can't ask for the AI label of %s: %s", videoId, e.message)
            return null
        }

        if (response?.isSuccessful != true) {
            response?.let {
                Log.e(TAG, "Can't ask for the AI label of %s: %s", videoId,
                    RetrofitHelper.withHost("HTTP " + it.code(), wrapper.request().url.host))
            }

            return null
        }

        return response.body()
    }
}
