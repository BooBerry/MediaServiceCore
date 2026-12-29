package com.liskovsoft.youtubeapi.browse.v2

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.liskovsoft.sharedutils.okhttp.RequestScope
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.BaseMediaItem
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Asks YouTube whether a video is a short, for the ones its tiles don't mark: www.youtube.com/shorts/<id> answers 200 for a short and
 * 303 to /watch for any other video. Watch later's TV tiles leave some shorts unmarked (no shorts badge, style or reel endpoint), and
 * YouTubeHelper.isShort takes none of a minute or less for one without the thumbnail of a short. Only a video that nothing takes for
 * a short and that is short enough to be one (3 minutes at most) is asked about: in the grids of Watch later, its search and the
 * pages of a playlist with the Videos/Shorts toggle.<br/>
 * The answers are kept while the app runs. One that doesn't say (e.g. a consent page, a failure) isn't kept: the video stays as its
 * tile has it.<br/>
 * Network: off the main thread.
 */
internal object ShortsProbe {
    private val TAG = ShortsProbe::class.java.simpleName
    private const val HOST = "www.youtube.com"
    // The longest a short can be
    private const val SHORT_MAX_MS = 3 * 60_000L
    private const val PROBES_AT_ONCE = 6
    private const val PROBE_TIMEOUT_MS = 4_000L
    private const val KEPT_MAX = 2_000
    // At most per call: a search reads a playlist whole (up to 5000 videos), and a playlist of short videos would wait for each
    // of them. The ones past it stay as their tiles have them, as without an answer.
    private const val ASKED_MAX = 60
    // As a desktop browser: an Android one is sent to m.youtube.com first, which says nothing
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    // Consent given, as VisitorApi's: in the EU a page is sent to consent.youtube.com without it, which says nothing
    private const val CONSENT_COOKIE = "SOCS=CAE="

    // The answers by video id, the least recently used dropped first
    private val kept = object : LinkedHashMap<String, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > KEPT_MAX
    }
    // Its own: the probes don't take the turns of the app's other calls to the host
    private val dispatcher by lazy { Dispatcher().apply { maxRequests = PROBES_AT_ONCE; maxRequestsPerHost = PROBES_AT_ONCE } }

    /**
     * Asks about the videos it's given, the answers by id: true for a short, false for another video. One that doesn't say is left out.
     * Replaced in tests.
     */
    internal var prober: (List<String>) -> Map<String, Boolean> = ::probe

    /**
     * Marks the items YouTube serves as shorts among the ones their tiles don't mark (see [findShorts])
     */
    fun markShorts(items: List<MediaItem?>?, isLegacyUI: Boolean) {
        val shorts = findShorts(items, isLegacyUI)

        if (shorts.isEmpty()) {
            return
        }

        items?.forEach { if (it is BaseMediaItem && it.videoId in shorts) it.setShorts(true) }
    }

    /**
     * @return the ids of the items YouTube serves as shorts, of the ones that could be shorts but that YouTubeHelper.isShort doesn't
     * take for shorts (see [isCandidate])
     */
    fun findShorts(items: List<MediaItem?>?, isLegacyUI: Boolean): Set<String> {
        val ids = items?.mapNotNullTo(LinkedHashSet()) { item -> item?.takeIf { isCandidate(it, isLegacyUI) }?.videoId }

        if (ids.isNullOrEmpty()) {
            return emptySet()
        }

        val result = mutableSetOf<String>()
        val unknown = mutableListOf<String>()

        synchronized(kept) {
            for (id in ids) {
                when (kept[id]) {
                    true -> result.add(id)
                    false -> {}
                    null -> unknown.add(id)
                }
            }
        }

        if (unknown.isNotEmpty()) {
            if (unknown.size > ASKED_MAX) {
                Log.d(TAG, "%s videos to ask about, the first %s asked", unknown.size, ASKED_MAX)
            }

            val answers = prober(unknown.take(ASKED_MAX))

            synchronized(kept) {
                kept.putAll(answers)
            }

            answers.forEach { (id, isShort) -> if (isShort) result.add(id) }
        }

        return result
    }

    /**
     * Not a short by YouTubeHelper.isShort, and of a length a short can have: a video longer than that is no short, one of no length
     * is a live stream or a card without a video
     */
    private fun isCandidate(item: MediaItem, isLegacyUI: Boolean): Boolean {
        return item.videoId != null && !item.isLive && !item.isUpcoming && item.durationMs in 1..SHORT_MAX_MS &&
                !YouTubeHelper.isShort(item, isLegacyUI)
    }

    /**
     * Asks YouTube about the videos, [PROBES_AT_ONCE] at a time. A cancel of the task that waits (see RequestScope) cancels them.
     */
    private fun probe(ids: List<String>): Map<String, Boolean> {
        val startMs = System.currentTimeMillis()
        val client = OkHttpManager.instance().client.newBuilder()
            .dispatcher(dispatcher)
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        val scope = RequestScope.current()
        val answers = ConcurrentHashMap<String, Boolean>()
        val failure = AtomicReference<String>()
        val done = CountDownLatch(ids.size)

        val calls = ids.map { id ->
            val request = Request.Builder().url("https://$HOST/shorts/$id").head()
                .header("User-Agent", USER_AGENT)
                .header("Cookie", CONSENT_COOKIE)
                .build()

            client.newCall(request).also { call ->
                scope?.add(call)
                call.enqueue(object : Callback {
                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            val answer = readAnswer(it)

                            if (answer != null) {
                                answers[id] = answer
                            } else {
                                failure.compareAndSet(null, RetrofitHelper.withHost("HTTP ${it.code}", HOST))
                            }
                        }

                        done.countDown()
                    }

                    override fun onFailure(call: Call, e: IOException) {
                        failure.compareAndSet(null, RetrofitHelper.withHost(ConnectionErrors.describe(e) ?: e.javaClass.simpleName, HOST))
                        done.countDown()
                    }
                })
            }
        }

        try {
            // Each one ends by its timeout at the latest, the ones after the first few when those are done
            val rounds = (ids.size + PROBES_AT_ONCE - 1) / PROBES_AT_ONCE

            if (!done.await(rounds * PROBE_TIMEOUT_MS + 1_000, TimeUnit.MILLISECONDS)) {
                calls.forEach { it.cancel() }
            }
        } catch (e: InterruptedException) {
            calls.forEach { it.cancel() }
            Thread.currentThread().interrupt()
        }

        val result = HashMap(answers)
        val notAnswered = ids.size - result.size

        Log.d(TAG, "%s videos asked about, %s shorts, %s without an answer%s, %s ms", ids.size, result.count { it.value }, notAnswered,
            if (notAnswered > 0) " (${failure.get() ?: "cancelled"})" else "", System.currentTimeMillis() - startMs)

        return result
    }

    /**
     * True for a short (200), false for another video (sent to its /watch page), null for an answer that doesn't say (e.g. a consent
     * page, an error)
     */
    internal fun readAnswer(response: Response): Boolean? {
        if (response.code == 200) {
            return true
        }

        val location = if (response.isRedirect) response.header("Location") else null
        val target = location?.let { response.request.url.resolve(it) }

        return if (target != null && target.host == HOST && target.encodedPath == "/watch") false else null
    }

    /**
     * Forgets the answers, e.g. between tests
     */
    internal fun clear() {
        synchronized(kept) {
            kept.clear()
        }
    }
}
