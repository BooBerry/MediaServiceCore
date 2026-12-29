package com.liskovsoft.youtubeapi.service.internal

import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import io.reactivex.plugins.RxJavaPlugins
import io.reactivex.schedulers.Schedulers
import io.reactivex.schedulers.TestScheduler
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The TV poToken's refresh builds BotGuard's WebView on the main thread: due 15 s after a warm-up, it fired 4.2 s into a 10 s start, its
 * 1.86 s on the main thread came with 166 of 226 frames dropped (Q9Z128AF #1). One that falls due while a start runs waits for its end
 * (see FormatInfoWrapper#setStartInProgress). The refresh is the one fallen due (see refreshPoTokenLater): it holds mPoTokenRefresh till it
 * runs (see refreshPoTokenNow).
 */
@RunWith(RobolectricTestRunner::class)
class FormatInfoWrapperStartHoldTest {
    /**
     * The delays' (see RxHelper#runAsync): the io scheduler runs at once
     */
    private val scheduler = TestScheduler()

    @Before
    fun setUp() {
        RxJavaPlugins.setComputationSchedulerHandler { scheduler }
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        resetStartHold()
        refreshing().set(true)
    }

    @After
    fun tearDown() {
        resetStartHold()
        refreshing().set(false)
        RxJavaPlugins.reset()
    }

    @Test
    fun aRefreshDueWhileAStartRunsWaitsForItsEnd() {
        YouTubeServiceManager.instance().setStartInProgress(true)

        refreshPoTokenUnlessStarting()

        assertTrue(isPostponed())
        assertTrue("ran while the start ran", refreshing().get())

        YouTubeServiceManager.instance().setStartInProgress(false)

        assertFalse(isPostponed())
        // Not at once: the start's end is its first frames
        assertTrue("ran as the video began to play", refreshing().get())
        advanceBy(getStaticLong("REFRESH_DELAY_MS") - 1)
        assertTrue(refreshing().get())

        advanceBy(1)
        assertFalse("didn't run once the start ended", refreshing().get())
    }

    /**
     * Its end never told (e.g. a start given up on a path that doesn't say so): a start told running for longer than a minute is taken as
     * ended, and the refresh isn't held up longer
     */
    @Test
    fun aStartRunningForOverAMinuteIsTakenAsEnded() {
        val holdMaxMs = getStaticLong("START_HOLD_MAX_MS")
        YouTubeServiceManager.instance().setStartInProgress(true)
        refreshPoTokenUnlessStarting()
        assertTrue(isPostponed())

        advanceBy(holdMaxMs - 1)
        assertTrue(refreshing().get())

        advanceBy(1)
        assertFalse("still held after a minute", refreshing().get())
        assertFalse(isPostponed())
    }

    /**
     * Run REFRESH_DELAY_MS after a start's end: the next start may have begun meanwhile, and it waits for that one's end
     */
    @Test
    fun theNextStartBegunMeanwhileHoldsItToo() {
        YouTubeServiceManager.instance().setStartInProgress(true)
        refreshPoTokenUnlessStarting()
        YouTubeServiceManager.instance().setStartInProgress(false)
        YouTubeServiceManager.instance().setStartInProgress(true)

        advanceBy(getStaticLong("REFRESH_DELAY_MS"))

        assertTrue(isPostponed())
        assertTrue("ran while the next start ran", refreshing().get())
    }

    /**
     * Both clocks: the start's (SystemClock#elapsedRealtime) and the delays'
     */
    private fun advanceBy(ms: Long) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
        scheduler.advanceTimeBy(ms, TimeUnit.MILLISECONDS)
    }

    private fun refreshPoTokenUnlessStarting() {
        FormatInfoWrapper::class.java.getDeclaredMethod("refreshPoTokenUnlessStarting")
            .apply { isAccessible = true }
            .invoke(FormatInfoWrapper)
    }

    private fun isPostponed(): Boolean = field("mIsPoTokenRefreshPostponed").getBoolean(null)

    private fun refreshing(): AtomicBoolean = field("mPoTokenRefresh").get(null) as AtomicBoolean

    private fun resetStartHold() {
        field("mStartBeganMs").setLong(null, -1)
        field("mIsPoTokenRefreshPostponed").setBoolean(null, false)
    }

    private fun getStaticLong(name: String): Long = field(name).getLong(null)

    private fun field(name: String) = FormatInfoWrapper::class.java.getDeclaredField(name).apply { isAccessible = true }
}
