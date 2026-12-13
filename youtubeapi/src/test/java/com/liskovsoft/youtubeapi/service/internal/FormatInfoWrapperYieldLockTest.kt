package com.liskovsoft.youtubeapi.service.internal

import android.os.SystemClock
import com.liskovsoft.sharedutils.okhttp.RequestScope
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A fetch that waits for the lock doesn't wait for another video's prefetch, nor long for another video's fetch from before the start
 * (see FormatInfoWrapper#yieldLock): MRPMC1GV's click waited 11.2 s behind "next video's prefetch", N8TJN6Y6's 6.8 s behind "fetch
 * etqtsqIHSrU"
 */
@RunWith(RobolectricTestRunner::class)
class FormatInfoWrapperYieldLockTest {
    @After
    fun tearDown() {
        FormatInfoWrapper.setStartInProgress(false)
    }

    @Test
    fun anotherVideosPrefetchIsCancelledAtOnce() {
        val holderScope = holdAndFetch("${FormatInfoWrapper.LOCK_PREFETCH} other001", -1, waitMs = 1_000)

        assertTrue(holderScope.isCancelled())
    }

    @Test
    fun theVideosOwnPrefetchIsWaitedFor() {
        val holderScope = holdAndFetch("${FormatInfoWrapper.LOCK_PREFETCH} $VIDEO_ID", -1, waitMs = 2_500)

        assertFalse(holderScope.isCancelled())
    }

    /**
     * B9H4GFHJ 01:25:08: an autoplay gave up after 60 s behind its own video's prefetch, still going 80 s in. Its own prefetch stuck
     * (running 10 s or more) is cancelled: the fetch gets the formats itself.
     */
    @Test
    fun theVideosOwnStuckPrefetchIsCancelledLate() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
        val holderScope = holdAndFetch("${FormatInfoWrapper.LOCK_PREFETCH} $VIDEO_ID", SystemClock.elapsedRealtime() - 12_000,
            waitMs = 3_000)

        assertTrue(holderScope.isCancelled())
    }

    /**
     * Its own prefetch running 2 s: about to bring its formats, waited for
     */
    @Test
    fun theVideosOwnRecentPrefetchIsWaitedFor() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
        val holderScope = holdAndFetch("${FormatInfoWrapper.LOCK_PREFETCH} $VIDEO_ID", SystemClock.elapsedRealtime() - 2_000,
            waitMs = 2_500)

        assertFalse(holderScope.isCancelled())
    }

    @Test
    fun anotherVideosFetchFromBeforeTheStartIsCancelledLate() {
        // The holder took the lock a second before the start began: the clock past its first second
        ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
        FormatInfoWrapper.setStartInProgress(true)
        val holderScope = holdAndFetch("${FormatInfoWrapper.LOCK_FETCH} other001", SystemClock.elapsedRealtime() - 1_000, waitMs = 3_000)

        assertTrue(holderScope.isCancelled())
    }

    @Test
    fun anotherVideosFetchWithNoStartIsWaitedFor() {
        val holderScope = holdAndFetch("${FormatInfoWrapper.LOCK_FETCH} other001", SystemClock.elapsedRealtime() - 1_000, waitMs = 2_500)

        assertFalse(holderScope.isCancelled())
    }

    /**
     * Holds the lock as the holder named, its task's scope the one returned, while a fetch of VIDEO_ID (nobody waiting for its formats:
     * none fetched) waits for it, waitMs at most or till the holder's cancelled
     */
    private fun holdAndFetch(holder: String, takenMs: Long, waitMs: Long): RequestScope {
        val lock = getStatic("lock")!!
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val holderScope = RequestScope()

        try {
            executor.execute {
                synchronized(lock) {
                    setStatic("mLockHolder", holder)
                    setStatic("mLockTakenMs", takenMs)
                    setStatic("mLockHolderScope", holderScope)
                    holding.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    setStatic("mLockHolder", null)
                    setStatic("mLockTakenMs", -1L)
                    setStatic("mLockHolderScope", null)
                }
            }
            assertTrue(holding.await(5, TimeUnit.SECONDS))

            executor.execute {
                val scope = RequestScope()
                val previous = scope.enter()
                scope.cancel()

                try {
                    FormatInfoWrapper.getFormatInfo(VIDEO_ID, null)
                } finally {
                    scope.exit(previous)
                }
            }

            val untilMs = System.currentTimeMillis() + waitMs

            while (System.currentTimeMillis() < untilMs && !holderScope.isCancelled()) {
                Thread.sleep(20)
            }
        } finally {
            release.countDown()
            executor.shutdown()
            executor.awaitTermination(5, TimeUnit.SECONDS)
            FetchStages.take(VIDEO_ID)
        }

        return holderScope
    }

    private fun getStatic(name: String): Any? {
        val field = FormatInfoWrapper::class.java.getDeclaredField(name)
        field.isAccessible = true

        return field.get(null)
    }

    private fun setStatic(name: String, value: Any?) {
        val field = FormatInfoWrapper::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(null, value)
    }

    private companion object {
        const val VIDEO_ID = "yieldLock001"
    }
}
