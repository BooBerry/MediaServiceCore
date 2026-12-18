package com.liskovsoft.youtubeapi.service.internal

import com.liskovsoft.sharedutils.okhttp.RequestScope
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.innertube.core.Session
import com.liskovsoft.youtubeapi.videoinfo.V2.ClientAttempts
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * A fetch doesn't wait long for a holder of the lock nobody waits for any more (see FormatInfoWrapper#takeLock), and its lock wait says
 * what that holder is at (see FormatInfoWrapper#getLockHolder). 3ZDV41CQ: two opens of 20.7 s, 13.5 s and 17.1 s of them behind "fetch
 * …, abandoned", each such fetch holding the lock about 22 s with nothing to tell in what; KWBGDHPX 12-14 07:33:59: 2.1 s.
 */
@RunWith(RobolectricTestRunner::class)
class FormatInfoWrapperAbandonedHolderTest {
    private val executor = Executors.newCachedThreadPool()
    /**
     * Of the holder: it goes on, and lets go of the lock
     */
    private val release = CountDownLatch(1)

    @After
    fun tearDown() {
        release.countDown()
        executor.shutdown()
        executor.awaitTermination(10, TimeUnit.SECONDS)
        FetchStages.take(VIDEO_ID)
        FetchStages.take(OTHER_ID)
        ClientAttempts.clear(OTHER_ID)
        AppService.instance().setClientPlaybackNonce(null)
        setInnertubeSession(null)
    }

    /**
     * The innertube session kept between fetches (see Session#create), null for none
     */
    private fun getInnertubeSession(): Any? = Session::class.java.getDeclaredField("cached").apply { isAccessible = true }.get(null)

    private fun setInnertubeSession(session: Any?) {
        Session::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(null, session)
    }

    /**
     * The holder's task was cancelled, and it's stuck in a request: the fetch waits a second for it to end, then goes on, the lock its
     * own. Its lock wait says so, and what the holder was at. What the holder does once it goes on leaves nothing: the playback
     * nonce stays the one of the fetch beside it, and the lock isn't let go of with it.
     */
    @Test
    fun aFetchGoesOnBesideAHolderNobodyWaitsFor() {
        AppService.instance().setClientPlaybackNonce(PLAYING_NONCE)
        setInnertubeSession(KEPT_SESSION)
        val holder = Holder(isAbandoned = true)
        val startedNs = System.nanoTime()
        val fetch = Taker(canGoBeside = true)

        assertTrue(fetch.took.await(5, TimeUnit.SECONDS))

        val waitedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNs)
        val wentBeside = fetch.wentBeside.get()

        assertTrue("$waitedMs ms", waitedMs >= 900)
        assertTrue("$wentBeside", wentBeside?.matches(Regex(
            "fetch $OTHER_ID, abandoned, \\d+ ms in, at TV attempt > request, \\d+ ms, ${FormatInfoWrapper.LOCK_NOT_WAITED_FOR} past 1000 ms"
        )) == true)

        release.countDown()
        assertTrue(holder.done.await(5, TimeUnit.SECONDS))

        assertTrue(holder.wasSuperseded)
        assertEquals(PLAYING_NONCE, AppService.instance().peekClientPlaybackNonce())
        // No client asked, and no attempt added to a video's: they may be the ones of the fetch beside it
        assertFalse(holder.gotFormats)
        assertEquals(emptyList<ClientAttempts.Attempt>(), ClientAttempts.get(OTHER_ID))
        assertTrue(FetchStages.peek(OTHER_ID).none { it.name.endsWith(" attempt") })
        // The innertube session kept is still the one of the fetch beside it
        assertSame(KEPT_SESSION, getInnertubeSession())

        // The lock is still the fetch's: the holder's end didn't let go of it
        val next = Taker(canGoBeside = false)

        assertFalse(next.took.await(300, TimeUnit.MILLISECONDS))

        fetch.release.countDown()

        assertTrue(next.took.await(5, TimeUnit.SECONDS))
        assertNull(next.wentBeside.get())
        next.release.countDown()
    }

    /**
     * Its formats are waited for (e.g. the video's own fetch): so is the lock, as before
     */
    @Test
    fun aHolderSomebodyWaitsForIsWaitedFor() {
        setInnertubeSession(KEPT_SESSION)
        val holder = Holder(isAbandoned = false)
        val fetch = Taker(canGoBeside = true)

        assertFalse(fetch.took.await(1_500, TimeUnit.MILLISECONDS))

        release.countDown()

        assertTrue(fetch.took.await(5, TimeUnit.SECONDS))
        assertNull(fetch.wentBeside.get())
        assertTrue(holder.done.await(5, TimeUnit.SECONDS))
        assertFalse(holder.wasSuperseded)
        // Its attempts are its video's, as before, and the innertube session is its to let go of
        assertEquals(1, ClientAttempts.get(OTHER_ID).size)
        assertNull(getInnertubeSession())
        fetch.release.countDown()
    }

    /**
     * A prefetch has nobody waiting for it, and the poToken's and the player's swaps aren't made while a fetch runs: they wait for
     * the holder, as before
     */
    @Test
    fun onlyAFetchGoesOnBeside() {
        val holder = Holder(isAbandoned = true)
        val prefetch = Taker(canGoBeside = false)

        assertFalse(prefetch.took.await(1_500, TimeUnit.MILLISECONDS))

        release.countDown()

        assertTrue(prefetch.took.await(5, TimeUnit.SECONDS))
        assertNull(prefetch.wentBeside.get())
        assertTrue(holder.done.await(5, TimeUnit.SECONDS))
        assertFalse(holder.wasSuperseded)
        prefetch.release.countDown()
    }

    /**
     * A fetch nobody waits for either ends once it has the lock: it doesn't go on beside the holder for that
     */
    @Test
    fun aFetchNobodyWaitsForDoesntGoBeside() {
        Holder(isAbandoned = true)
        val fetch = Taker(canGoBeside = true, isAbandoned = true)

        assertFalse(fetch.took.await(1_500, TimeUnit.MILLISECONDS))

        release.countDown()

        assertTrue(fetch.took.await(5, TimeUnit.SECONDS))
        assertNull(fetch.wentBeside.get())
        fetch.release.countDown()
    }

    /**
     * The lock wait of a fetch, while it waits: the holder nobody waits for says the stages it's in, and how long in the innermost
     */
    @Test
    fun aLockWaitNamesTheStagesOfAHolderNobodyWaitsFor() {
        val holder = Holder(isAbandoned = true)

        val fetch = executor.submit<Any?> {
            // Nobody waits for its formats: it gives up once it gets the lock, with no request made
            val scope = RequestScope()
            val previous = scope.enter()
            scope.cancel()

            try {
                FormatInfoWrapper.getFormatInfo(VIDEO_ID, null)
            } finally {
                scope.exit(previous)
            }
        }

        val detail = awaitLockWait()

        assertTrue("$detail", detail?.matches(Regex("fetch $OTHER_ID, abandoned, \\d+ ms in, at TV attempt > request, \\d+ ms")) == true)

        release.countDown()

        assertNull(fetch.get(5, TimeUnit.SECONDS))
        assertTrue(holder.done.await(5, TimeUnit.SECONDS))
    }

    /**
     * What a holder writes of its fetch, and the going on beside it, are one step each (see FormatInfoWrapper#writeUnlessSuperseded):
     * a fetch doesn't take the lock in the middle of a write, which would then land on what that fetch set as it started. A write
     * begun before is ended before the fetch has the lock, and one asked for after isn't made.
     */
    @Test
    fun aWriteAndTheGoingOnBesideAreOneStepEach() {
        val writing = CountDownLatch(1)
        val endWrite = CountDownLatch(1)
        val done = CountDownLatch(1)
        val written = Collections.synchronizedList(mutableListOf<String>())
        val isWrittenLater = AtomicReference<Boolean>()

        executor.execute {
            val scope = RequestScope()
            val previous = scope.enter()
            val owner = FormatInfoWrapper.takeLock("${FormatInfoWrapper.LOCK_FETCH} $OTHER_ID", false)

            try {
                scope.cancel()
                FormatInfoWrapper.writeUnlessSuperseded(Runnable {
                    writing.countDown()
                    endWrite.await(10, TimeUnit.SECONDS)
                    written += "before"
                })
                release.await(10, TimeUnit.SECONDS)
                isWrittenLater.set(FormatInfoWrapper.writeUnlessSuperseded(Runnable { written += "after" }))
            } finally {
                FormatInfoWrapper.releaseLock(owner)
                scope.exit(previous)
                done.countDown()
            }
        }

        assertTrue(writing.await(5, TimeUnit.SECONDS))

        val fetch = Taker(canGoBeside = true)

        // Past the second it waits for a holder nobody waits for: not while that one writes
        assertFalse(fetch.took.await(1_500, TimeUnit.MILLISECONDS))
        assertEquals(emptyList<String>(), written.toList())

        endWrite.countDown()

        assertTrue(fetch.took.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("before"), written.toList())
        assertTrue(fetch.wentBeside.get() != null)

        release.countDown()

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(false, isWrittenLater.get())
        assertEquals(listOf("before"), written.toList())
        fetch.release.countDown()
    }

    /**
     * A thread that holds no lock (e.g. the subtitles', the app's) has nothing going on beside it, and a holder somebody waits for
     * keeps what it writes
     */
    @Test
    fun aWriteIsMadeWhenNothingWentOnBeside() {
        val written = Collections.synchronizedList(mutableListOf<String>())

        assertTrue(FormatInfoWrapper.writeUnlessSuperseded(Runnable { written += "no lock" }))

        val owner = FormatInfoWrapper.takeLock("${FormatInfoWrapper.LOCK_FETCH} $OTHER_ID", false)

        try {
            assertTrue(FormatInfoWrapper.writeUnlessSuperseded(Runnable { written += "holder" }))
        } finally {
            FormatInfoWrapper.releaseLock(owner)
        }

        assertEquals(listOf("no lock", "holder"), written.toList())
    }

    /**
     * The detail of the fetch's lock wait still going, once it waits
     */
    private fun awaitLockWait(): String? {
        val untilMs = System.currentTimeMillis() + 5_000

        while (System.currentTimeMillis() < untilMs) {
            FetchStages.peek(VIDEO_ID).firstOrNull { it.name == "lock wait" && it.isOpen }?.let { return it.detail }
            Thread.sleep(10)
        }

        fail("No lock wait")
        return null
    }

    /**
     * Another video's fetch that holds the lock inside a request, till released. Then it goes on as a fetch does after a request (the
     * next client's playback nonce), and lets go of the lock.
     *
     * @param isAbandoned its task is cancelled once it has the lock: nobody waits for its formats
     */
    private inner class Holder(isAbandoned: Boolean) {
        val done = CountDownLatch(1)
        @Volatile
        var wasSuperseded = false
        /**
         * Its fetch of the video's formats, begun once another fetch went on beside it, got some
         */
        @Volatile
        var gotFormats = false

        init {
            val holding = CountDownLatch(1)

            executor.execute {
                val scope = RequestScope()
                val previous = scope.enter()
                FetchStages.open(OTHER_ID)
                val owner = FormatInfoWrapper.takeLock("${FormatInfoWrapper.LOCK_FETCH} $OTHER_ID", false)

                try {
                    FetchStages.begin("TV attempt")
                    FetchStages.begin("request")

                    if (isAbandoned) {
                        scope.cancel()
                    }

                    holding.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    wasSuperseded = FormatInfoWrapper.isSuperseded()
                    AppService.instance().resetClientPlaybackNonce()
                    AppService.instance().setClientPlaybackNonce(HOLDER_NONCE)
                    ClientAttempts.record(OTHER_ID, ClientAttempts.Attempt.ok("TV"))
                    // An innertube fetch's, of an answer that doesn't play
                    Session.invalidate()

                    // Only then: one somebody waits for would ask YouTube
                    if (wasSuperseded) {
                        gotFormats = VideoInfoService.instance().getVideoInfo(OTHER_ID, null) != null
                    }
                } finally {
                    FormatInfoWrapper.releaseLock(owner)
                    FetchStages.close()
                    scope.exit(previous)
                    done.countDown()
                }
            }

            assertTrue(holding.await(5, TimeUnit.SECONDS))
        }
    }

    /**
     * Takes the lock on a thread of its own, and holds it till released
     *
     * @param canGoBeside as a fetch takes it (see FormatInfoWrapper#takeLock)
     * @param isAbandoned its own task is cancelled: nobody waits for what it'd fetch
     */
    private inner class Taker(canGoBeside: Boolean, isAbandoned: Boolean = false) {
        val took = CountDownLatch(1)
        val release = CountDownLatch(1)
        val wentBeside = AtomicReference<String?>()

        init {
            executor.execute {
                val scope = RequestScope()
                val previous = scope.enter()

                if (isAbandoned) {
                    scope.cancel()
                }

                val owner = FormatInfoWrapper.takeLock("${FormatInfoWrapper.LOCK_FETCH} $VIDEO_ID", canGoBeside)

                try {
                    wentBeside.set(owner.wentBeside)
                    took.countDown()
                    release.await(10, TimeUnit.SECONDS)
                } finally {
                    FormatInfoWrapper.releaseLock(owner)
                    scope.exit(previous)
                }
            }
        }
    }

    private companion object {
        const val VIDEO_ID = "abandoned01"
        const val OTHER_ID = "other000001"
        const val PLAYING_NONCE = "playing"
        const val HOLDER_NONCE = "holder"
        /**
         * In place of a session kept: only whether it's still there is asked
         */
        val KEPT_SESSION = Pair("player", "session")
    }
}
