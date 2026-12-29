package com.liskovsoft.youtubeapi.videocategory

import com.liskovsoft.sharedutils.mylogger.Log

/**
 * The YouTube Data API requests made with the user's own key (see VideoCategoryService#requestDataApi), each as it ended: what it was
 * for, its URL without its query (the key and the video ids stay out), how many videos or channels it asked about, how long it took,
 * and what came back: how many items, or the server's error (its HTTP code, and Google's reason and message), or why no answer came.
 * Told to the listener (the app's diagnostics, see setListener) on the thread that made it.<br/>
 * Before, nothing told whether a user had a key nor whether its lookups worked: the 591 submissions analyzed by 2026-12-15 had no
 * trace of them.
 */
object DataApiCalls {
    /**
     * The category and topics of videos: Home's category filters and Music autoplay (see VideoCategoryService#getCategories, #getTopics)
     */
    const val PURPOSE_TOPICS = "topics"
    /**
     * The publish dates of videos (see VideoCategoryService#getPublishedDates)
     */
    const val PURPOSE_DATES = "dates"
    /**
     * What a card tells of videos: the channel's name, the view count and the date (see VideoCategoryService#getVideoCardDetails)
     */
    const val PURPOSE_CARD_DETAILS = "card_details"
    /**
     * The channels of videos, then those channels' handles and names (see VideoCategoryService#getVideoChannels)
     */
    const val PURPOSE_VIDEO_CHANNELS = "video_channels"
    const val PURPOSE_CHANNEL_HANDLES = "channel_handles"
    /**
     * The key checked as the user entered it (see VideoCategoryService#checkKey)
     */
    const val PURPOSE_KEY_CHECK = "key_check"
    /**
     * The server answered 2xx
     */
    const val RESULT_OK = "ok"
    /**
     * The server answered with an error: see code, reason and error
     */
    const val RESULT_HTTP_ERROR = "http_error"
    /**
     * No answer: see error
     */
    const val RESULT_FAILED = "failed"
    /**
     * Dropped before its answer: the lookup stopped waiting for it (see VideoCategoryService#getDataApiItems)
     */
    const val RESULT_CANCELLED = "cancelled"
    private val TAG = DataApiCalls::class.java.simpleName

    fun interface Listener {
        /**
         * On the thread that made the request
         */
        fun onCall(call: Call)
    }

    /**
     * One request
     *
     * @property purpose one of the PURPOSE_ constants
     * @property url without its query, e.g. https://www.googleapis.com/youtube/v3/videos
     * @property ts when it began, ms since the epoch
     * @property ids how many videos or channels it asked about
     * @property ms till its answer was read, or till it failed
     * @property result one of the RESULT_ constants
     * @property code the server's answer, -1 for none
     * @property items how many came back (of an answer 2xx), -1 otherwise
     * @property reason Google's, of an error answer, e.g. "quotaExceeded", "keyInvalid". Null for none.
     * @property error why it didn't work, the server's host after it: Google's message of an error answer ("API key not valid. Please
     * pass a valid API key. (www.googleapis.com)"), or why no answer came ("timed out (www.googleapis.com)"). Null for one that worked.
     * @property connectionError it couldn't connect, e.g. "timed out" (see ConnectionErrors): the network's, not the key's. Null otherwise.
     * @property isLate the lookup had stopped waiting for it when it ended (see VideoCategoryService#getDataApiItems): its answer wasn't
     * used
     */
    class Call internal constructor(
        val purpose: String,
        val url: String,
        val ts: Long,
        val ids: Int,
        val ms: Long,
        val result: String,
        val code: Int,
        val items: Int,
        val reason: String?,
        val error: String?,
        val connectionError: String?,
        val isLate: Boolean
    )

    @Volatile
    private var listener: Listener? = null

    /**
     * Null for none
     */
    @JvmStatic
    fun setListener(listener: Listener?) {
        this.listener = listener
    }

    /**
     * Never throws: it's told as the lookup goes on
     */
    internal fun tell(call: Call) {
        try {
            listener?.onCall(call)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Can't tell the call: %s", e)
        }
    }
}
