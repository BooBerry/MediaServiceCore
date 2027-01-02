package com.liskovsoft.youtubeapi.app

import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.app.potokennp2.TvPoTokenProvider
import com.liskovsoft.youtubeapi.app.potokennp2.TvPoTokenProvider.Source
import com.liskovsoft.youtubeapi.app.potokennp2.TvPoTokenProvider.Taken
import com.liskovsoft.youtubeapi.app.potokennp2.WebPoTokenProvider
import com.liskovsoft.youtubeapi.app.potokennp2.core.BadWebViewException
import com.liskovsoft.youtubeapi.app.potokennp2.core.BotGuardRequestException
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenException
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenResult
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import org.chromium.net.NetworkException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.io.IOException
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLHandshakeException

@RunWith(RobolectricTestRunner::class)
class PoTokenGateTest {
    @Before
    fun setUp() {
        setTvPotRejected(false)
    }

    @After
    fun tearDown() {
        FetchStages.close()
        setTvPotRejected(false)
        gateField("mTvPoToken").set(null, null)
        gateField("mTvPotMissingReason").set(null, null)
        gateField("mTvPotFailedVideoId").set(null, null)
        gateField("mTvCacheResetTimeMs").setLong(null, -1)
        providerField("result").set(null, null)
        providerField("refreshedResult").set(null, null)
        providerField("expirationMs").setLong(null, -1)
        providerField("connectionFailures").setInt(null, 0)
        providerField("cooldownRetryAtMs").setLong(null, -1)
        providerField("cooldownCause").set(null, null)
        (providerField("isCooldownRetrying").get(null) as AtomicBoolean).set(false)
        backoff("mTvBackoff").onMade()
        backoff("mWebBackoff").onMade()
        PoTokenGate.takeNetworkFailure()
    }

    /**
     * N888ND4C: BotGuard's interpreter, from www.google.com, failed TLS on 73 of 87 makes, each start waiting for it. One that failed so
     * backs off: the next fetch goes without one at once, says why, and isn't held for one being made.
     */
    @Test
    fun aTvPoTokenThatCouldNotConnectIsNotMadeAgainForAWhile() {
        PoTokenGate.onMakeFailed(backoff("mTvBackoff"), interpreterTlsFailure())

        assertNull(fetchPoToken())
        assertEquals("TV, ${PoTokenGate.MADE_NONE_YET}, none: ${PoTokenGate.CAUSE_BACKED_OFF}, TLS failed (www.google.com)",
            poTokenStage().detail)
        assertFalse(PoTokenGate.isPoTokenToMake(AppClient.TV, VIDEO_ID))
        assertFalse(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))
        // Told to the app once
        assertEquals("TLS failed (www.google.com)", PoTokenGate.takeNetworkFailure())
        assertNull(PoTokenGate.takeNetworkFailure())
    }

    /**
     * A web one backs off too: the web clients can't stream without theirs, so the attempt fails at once as the make did
     */
    @Test
    fun aWebPoTokenThatCouldNotConnectIsNotMadeAgainForAWhile() {
        val failure = interpreterTlsFailure()
        PoTokenGate.onMakeFailed(backoff("mWebBackoff"), failure)
        FetchStages.open(VIDEO_ID)

        try {
            PoTokenGate.getPoToken(AppClient.WEB, VIDEO_ID)
            throw AssertionError("not thrown")
        } catch (e: IllegalStateException) {
            assertTrue(e === failure)
        } finally {
            FetchStages.close()
        }

        assertEquals("${PoTokenGate.CAUSE_BACKED_OFF}, TLS failed (www.google.com)", poTokenStage().detail)
    }

    /**
     * A generator that never got ready in time (20 s, between makes that failed TLS) backs off, but isn't a connection's failure to tell.
     * Nor is a server's error answer, which backs off too. A broken WebView doesn't.
     */
    @Test
    fun onlyANetworkFailureOrAnHttpErrorBacksOff() {
        PoTokenGate.onMakeFailed(backoff("mTvBackoff"), PoTokenException("TvPoTokenWebView4: failed to initialize within the specified time"))

        assertTrue(backoff("mTvBackoff").isOn())
        assertNull(PoTokenGate.takeNetworkFailure())

        backoff("mTvBackoff").onMade()
        PoTokenGate.onMakeFailed(backoff("mTvBackoff"), BadWebViewException("SyntaxError"))

        assertFalse(backoff("mTvBackoff").isOn())

        PoTokenGate.onMakeFailed(backoff("mTvBackoff"),
            PoTokenException("Invalid response code: 429 (www.youtube.com)", "www.youtube.com"))

        assertTrue(backoff("mTvBackoff").isOn())
        assertEquals("http_429 (www.youtube.com)", backoff("mTvBackoff").cause)
        assertNull(PoTokenGate.takeNetworkFailure())
    }

    private fun interpreterTlsFailure() = IllegalStateException(
        "Interrupted OkHttp request to https://www.google.com/js/th/Q7CpzE9Q6U_GxQJJIXImOSZigJcC3wnpAZVIVfECCbU.js",
        SSLHandshakeException("Connection closed by peer"))

    private fun backoff(name: String) = gateField(name).get(null) as PoTokenBackoff

    /**
     * The one in use isn't timed: a TV attempt without a poToken stage sent it
     */
    @Test
    fun theTvPoTokenInUseIsNotTimed() {
        val token = PoTokenResult("", "visitor", "token", "token")
        gateField("mTvPoToken").set(null, token)
        providerField("result").set(null, token)
        providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)

        assertEquals("token", fetchPoToken())
        assertTrue(FetchStages.take(VIDEO_ID).none { it.name == "poToken" })
    }

    /**
     * Rejected by the server, every request goes without one: said where it would have been sent
     */
    @Test
    fun aRejectedTvPoTokenIsMarkedWhereItWouldBeSent() {
        assertTrue(PoTokenGate.rejectPoToken(AppClient.TV))

        assertNull(fetchPoToken())
        assertEquals("TV, ${PoTokenGate.TAKEN_REJECTED}", poTokenStage().detail)
    }

    @Test
    fun aTvPoTokenMadeAgainInTheBackgroundIsTakenAsRefreshed() {
        val madeAgain = PoTokenResult("", "visitor", "new", "new")
        gateField("mTvPoToken").set(null, PoTokenResult("", "visitor", "old", "old"))
        providerField("result").set(null, madeAgain)
        providerField("refreshedResult").set(null, madeAgain)
        providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)

        assertEquals("new", fetchPoToken())
        assertEquals("TV, ${PoTokenGate.TAKEN_REFRESHED}", poTokenStage().detail)
    }

    /**
     * The video's fetch couldn't make one: its other calls (e.g. the decipher's) don't try again, and say so
     */
    @Test
    fun aVideoWhoseTvPoTokenFailedIsNotTriedAgain() {
        gateField("mTvPotFailedVideoId").set(null, VIDEO_ID)
        gateField("mTvPotMissingReason").set(null, PoTokenGate.MADE_FAILED_BEFORE)

        assertNull(fetchPoToken())
        assertEquals("TV, ${PoTokenGate.MADE_FAILED_BEFORE}, none: ${PoTokenGate.CAUSE_FAILED_FOR_VIDEO}", poTokenStage().detail)
    }

    @Test
    fun howTheTvPoTokenWasGotIsTold() {
        val token = PoTokenResult("", "visitor", "token", "token")

        assertEquals(PoTokenGate.TAKEN_MADE, PoTokenGate.describeTaken(Taken(token, Source.MADE)))
        assertEquals(PoTokenGate.TAKEN_KEPT, PoTokenGate.describeTaken(Taken(token, Source.KEPT)))
        // Valid when asked: made again in the background, or by another call
        assertEquals(PoTokenGate.TAKEN_REFRESHED, PoTokenGate.describeTaken(Taken(token, Source.REFRESHED)))
        assertEquals(PoTokenGate.TAKEN_FROM_ANOTHER, PoTokenGate.describeTaken(Taken(token, Source.VALID)))
        assertEquals(PoTokenGate.TAKEN_FROM_ANOTHER, PoTokenGate.describeTaken(Taken(token, Source.WAITED)))
        assertEquals("none: ${PoTokenGate.CAUSE_ANOTHER_FAILED}", PoTokenGate.describeTaken(Taken(null, Source.WAITED)))
        assertEquals("none: http_429", PoTokenGate.describeTaken(Taken(null, Source.NONE, "http_429")))
        assertEquals("none", PoTokenGate.describeTaken(Taken(null, Source.NONE)))
    }

    /**
     * Asked for by a request of the video's fetch
     */
    private fun fetchPoToken(): String? {
        FetchStages.open(VIDEO_ID)

        try {
            return PoTokenGate.getPoToken(AppClient.TV, VIDEO_ID)
        } finally {
            FetchStages.close()
        }
    }

    private fun poTokenStage(): FetchStages.Stage {
        val stages = FetchStages.take(VIDEO_ID).filter { it.name == "poToken" }
        assertEquals(1, stages.size)

        return stages[0]
    }

    /**
     * An hour before it expires, or half its life for one that lives short. One kept by a run before, its life unknown, an hour.
     */
    @Test
    fun aTvPoTokenIsMadeAgainBeforeItExpires() {
        val hour = 60 * 60 * 1_000L

        assertEquals(12 * hour - hour, TvPoTokenProvider.refreshAtMs(0, 12 * hour))
        assertEquals(80 * 60_000L - 40 * 60_000L, TvPoTokenProvider.refreshAtMs(0, 80 * 60_000L))
        assertEquals(5 * hour - hour, TvPoTokenProvider.refreshAtMs(-1, 5 * hour))
    }

    /**
     * Longer than 120 characters, BotGuard didn't trust its run (SABR's server held one as pending attestation): made again till one is
     * trusted, the one not taken discarded
     */
    @Test
    fun anUntrustedTvPoTokenIsMadeAgain() {
        val made = mutableListOf("a".repeat(128), "b".repeat(120))
        val discarded = mutableListOf<String>()

        val pot = TvPoTokenProvider.mintTrusted({ made.removeAt(0) }, { it }, { discarded.add(it) })

        assertEquals("b".repeat(120), pot)
        assertEquals(listOf("a".repeat(128)), discarded)
        assertTrue(made.isEmpty())
    }

    @Test
    fun aTrustedTvPoTokenIsMadeOnce() {
        var mints = 0

        val pot = TvPoTokenProvider.mintTrusted({ mints++; "a".repeat(120) }, { it }, { throw AssertionError("discarded $it") })

        assertEquals("a".repeat(120), pot)
        assertEquals(1, mints)
    }

    /**
     * None trusted in MAX_MINT_ATTEMPTS: the shortest, the others discarded, and no more made
     */
    @Test
    fun noTrustedTvPoTokenTakesTheShortest() {
        val made = mutableListOf("a".repeat(128), "b".repeat(124), "c".repeat(128), "d".repeat(100))
        val discarded = mutableListOf<String>()

        val pot = TvPoTokenProvider.mintTrusted({ made.removeAt(0) }, { it }, { discarded.add(it) })

        assertEquals(3, TvPoTokenProvider.MAX_MINT_ATTEMPTS)
        assertEquals("b".repeat(124), pot)
        assertEquals(listOf("a".repeat(128), "c".repeat(128)), discarded)
        assertEquals(listOf("d".repeat(100)), made)
    }

    /**
     * Made again, and BotGuard failed (e.g. webPoSignalOutput is empty): an attempt, the one made before stays, and the next attempt
     * still runs
     */
    @Test
    fun aFailedRemakeIsAnAttempt() {
        val made = mutableListOf<() -> String>(
            { "a".repeat(128) },
            { throw PoTokenException("webPoSignalOutput is empty") },
            { "b".repeat(120) }
        )
        val discarded = mutableListOf<String>()

        val pot = TvPoTokenProvider.mintTrusted({ made.removeAt(0)() }, { it }, { discarded.add(it) })

        assertEquals("b".repeat(120), pot)
        assertEquals(listOf("a".repeat(128)), discarded)
        assertTrue(made.isEmpty())
    }

    /**
     * Each attempt failing after the first: the one made before
     */
    @Test
    fun failedRemakesKeepTheTokenMadeBefore() {
        var mints = 0

        val pot = TvPoTokenProvider.mintTrusted(
            { if (mints++ == 0) "a".repeat(128) else throw PoTokenException("webPoSignalOutput is empty") },
            { it },
            { throw AssertionError("discarded $it") }
        )

        assertEquals("a".repeat(128), pot)
        assertEquals(TvPoTokenProvider.MAX_MINT_ATTEMPTS, mints)
    }

    /**
     * Made again in the background, the new one is taken: the one taken before would be used after it expires
     */
    @Test
    fun theTvPoTokenMadeAgainIsTaken() {
        val inUse = PoTokenResult("", "visitor", "old", "old")
        val madeAgain = PoTokenResult("", "visitor", "new", "new")
        gateField("mTvPoToken").set(null, inUse)
        providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)
        providerField("result").set(null, inUse)

        assertFalse(PoTokenGate.isTvPotMissing())

        providerField("result").set(null, madeAgain)

        assertTrue(PoTokenGate.isTvPotMissing())
    }

    /**
     * None valid and none kept by a run before: a fetch would wait
     */
    @Test
    fun aFetchWaitsOnlyForATvPoTokenToBeMade() {
        val mayTakeKept = providerField("mayTakeKept")
        val mayTakeKeptBefore = mayTakeKept.get(null)

        try {
            mayTakeKept.set(null, false)
            assertTrue(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))

            val token = PoTokenResult("", "visitor", "token", "token")
            gateField("mTvPoToken").set(null, token)
            providerField("result").set(null, token)
            providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)
            assertFalse(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))

            providerField("expirationMs").setLong(null, System.currentTimeMillis() - 1)
            assertTrue(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))

            // Rejected by the server: goes on without one
            assertTrue(PoTokenGate.rejectPoToken(AppClient.TV))
            assertFalse(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))
        } finally {
            mayTakeKept.set(null, mayTakeKeptBefore)
        }
    }

    /**
     * A web poToken whose WebView failed (e.g. BotGuard made its token wrong) turns the web one off for the run. The TV one has its own
     * generator: it's still made, and a fetch still waits for it. It wasn't made again till the app restarted.
     */
    @Test
    fun aFailedWebPoTokenDoesNotStopTheTvOne() {
        val webViewBadImpl = WebPoTokenProvider::class.java.getDeclaredField("webViewBadImpl").apply { isAccessible = true }

        try {
            webViewBadImpl.setBoolean(null, true)

            withoutKeptTokens {
                assertFalse(PoTokenGate.isPotSupported())
                assertTrue(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))
                assertTrue(PoTokenGate.isPoTokenToMake(AppClient.TV, VIDEO_ID))
            }
        } finally {
            webViewBadImpl.setBoolean(null, false)
        }
    }

    /**
     * What a start that waits for one tells: why it's made
     */
    @Test
    fun whyTheTvPoTokenIsMadeIsTold() {
        assertEquals(PoTokenGate.MADE_NONE_YET, PoTokenGate.getTvPotMakeReason())

        val token = PoTokenResult("", "visitor", "token", "token")
        gateField("mTvPoToken").set(null, token)
        providerField("result").set(null, token)
        providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)
        assertNull(PoTokenGate.getTvPotMakeReason())

        providerField("expirationMs").setLong(null, System.currentTimeMillis() - 1)
        assertEquals(PoTokenGate.MADE_EXPIRED, PoTokenGate.getTvPotMakeReason())

        PoTokenGate.resetCache(PoTokenGate.MADE_ACCOUNT_SWITCH)
        assertEquals(PoTokenGate.MADE_ACCOUNT_SWITCH, PoTokenGate.getTvPotMakeReason())

        // A reset too soon after the last one keeps what's there, and the reason of that one
        PoTokenGate.resetCache(PoTokenGate.MADE_RESET)
        assertEquals(PoTokenGate.MADE_ACCOUNT_SWITCH, PoTokenGate.getTvPotMakeReason())
    }

    @Test
    fun aVideoThatFailedIsWhyTheTvPoTokenIsMade() {
        assertTrue(PoTokenGate.resetCache(AppClient.TV))
        assertEquals(PoTokenGate.MADE_VIDEO_FAILED, PoTokenGate.getTvPotMakeReason())
    }

    /**
     * A token made again in the background while the one in use is valid is taken at once: nothing to wait for
     */
    @Test
    fun aTvPoTokenMadeAgainIsNoReasonToMakeOne() {
        gateField("mTvPoToken").set(null, PoTokenResult("", "visitor", "old", "old"))
        providerField("result").set(null, PoTokenResult("", "visitor", "new", "new"))
        providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)

        assertNull(PoTokenGate.getTvPotMakeReason())
    }

    /**
     * Rejected by the server, the TV client goes on with nothing of it, like before it had a poToken
     */
    @Test
    fun aRejectedTvPoTokenIsNotSentAgain() {
        assertTrue(PoTokenGate.rejectPoToken(AppClient.TV))

        assertNull(PoTokenGate.getPoToken(AppClient.TV))
        assertNull(PoTokenGate.getPoToken(AppClient.TV, "dQw4w9WgXcQ"))
        assertNull(PoTokenGate.getLivingRoomPoTokenId(AppClient.TV))
        assertNull(PoTokenGate.getVisitorData(AppClient.TV))
        // There's no poToken to refresh: the formats stay cached, and a failure switches the client
        assertFalse(PoTokenGate.isPotExpired(AppClient.TV))
        assertFalse(PoTokenGate.resetCache(AppClient.TV))

        // Once
        assertFalse(PoTokenGate.rejectPoToken(AppClient.TV))
    }

    /**
     * The web clients can't stream without theirs, and the other clients send none
     */
    @Test
    fun onlyTheTvPoTokenIsGoneWithout() {
        assertFalse(PoTokenGate.rejectPoToken(AppClient.WEB))
        assertFalse(PoTokenGate.rejectPoToken(AppClient.WEB_EMBED))
        assertFalse(PoTokenGate.rejectPoToken(AppClient.TV_DOWNGRADED))
        assertFalse(PoTokenGate.rejectPoToken(AppClient.VISIONOS))

        assertEquals(false, isTvPotRejected())
    }

    /**
     * A token being made holds the lock, and its BotGuard needs the main thread, where a reset is called (an account switch): the reset
     * waited for it, and the app froze
     */
    @Test
    fun aResetDoesNotWaitForATvPoTokenBeingMade() {
        providerField("result").set(null, PoTokenResult("", "visitor", "old", "old"))
        providerField("expirationMs").setLong(null, System.currentTimeMillis() + 60_000)
        val lock = providerField("lock").get(null)!!
        val held = CountDownLatch(1)
        val made = CountDownLatch(1)
        val maker = Thread {
            synchronized(lock) {
                held.countDown()
                made.await(60, TimeUnit.SECONDS)
            }
        }
        maker.start()
        assertTrue(held.await(5, TimeUnit.SECONDS))
        val resetDone = CountDownLatch(1)

        try {
            Thread {
                TvPoTokenProvider.reset()
                resetDone.countDown()
            }.start()

            assertTrue(resetDone.await(30, TimeUnit.SECONDS))
            assertNull(TvPoTokenProvider.currentResult())
            assertNull(TvPoTokenProvider.livingRoomPoTokenId)
        } finally {
            made.countDown()
            maker.join(5_000)
        }
    }

    /**
     * BotGuard couldn't reach its servers in two attempts in a row (EV8S1ENN and N888ND4C: CN paths that reach youtube.com, not
     * www.google.com): no fetch waits for the TV token, the request goes without one at once, as it did after each attempt failed
     * (0.6-20 s a start, 35-38 % of all their start time)
     */
    @Test
    fun twoBotGuardConnectionFailuresStopTheFetchesWaiting() {
        withoutKeptTokens {
            attemptEnded(BOTGUARD_UNREACHABLE)
            assertFalse(TvPoTokenProvider.isCoolingDown())
            assertTrue(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))
            assertTrue(PoTokenGate.isPoTokenToMake(AppClient.TV, VIDEO_ID))

            attemptEnded(BOTGUARD_UNREACHABLE)

            assertTrue(TvPoTokenProvider.isCoolingDown())
            assertFalse(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))
            assertFalse(PoTokenGate.isPoTokenToMake(AppClient.TV, VIDEO_ID))
            assertNull(fetchPoToken())
            assertEquals("TV, ${PoTokenGate.TAKEN_NONE}: ${PoTokenGate.CAUSE_CANT_CONNECT} (TLS failed, interpreter www.google.com)",
                poTokenStage().detail)
        }
    }

    /**
     * About 10 min later, the token is made again in the background, as a refresh is: the fetches still don't wait for it
     */
    @Test
    fun theCooldownsRetryIsDueAfterItsTime() {
        attemptEnded(BOTGUARD_UNREACHABLE)
        attemptEnded(BOTGUARD_UNREACHABLE)
        assertFalse(TvPoTokenProvider.isCooldownRetryDue())
        assertFalse(PoTokenGate.isPoTokenToRetry(AppClient.TV))

        ShadowSystemClock.advanceBy(Duration.ofMillis(TvPoTokenProvider.COOLDOWN_MS - 1))
        assertFalse(TvPoTokenProvider.isCooldownRetryDue())

        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        assertTrue(TvPoTokenProvider.isCooldownRetryDue())
        assertTrue(PoTokenGate.isPoTokenToRetry(AppClient.TV))
        assertTrue(TvPoTokenProvider.isCoolingDown())
    }

    /**
     * Failures in a row only: one that isn't the connection's (BotGuard answered) starts the count over
     */
    @Test
    fun anotherFailureBetweenStartsTheCountOver() {
        attemptEnded(BOTGUARD_UNREACHABLE)
        attemptEnded(PoTokenException("webPoSignalOutput is empty"))
        attemptEnded(BOTGUARD_UNREACHABLE)
        assertFalse(TvPoTokenProvider.isCoolingDown())

        attemptEnded(BOTGUARD_UNREACHABLE)
        assertTrue(TvPoTokenProvider.isCoolingDown())
    }

    /**
     * Made (BotGuard reached its servers): the fetches wait for the token again
     */
    @Test
    fun aTokenMadeEndsTheCooldown() {
        withoutKeptTokens {
            attemptEnded(BOTGUARD_UNREACHABLE)
            attemptEnded(BOTGUARD_UNREACHABLE)
            assertTrue(TvPoTokenProvider.isCoolingDown())

            attemptEnded(null)

            assertFalse(TvPoTokenProvider.isCoolingDown())
            assertNull(TvPoTokenProvider.cooldownCause)
            assertTrue(PoTokenGate.isPoTokenToWaitFor(AppClient.TV))
        }
    }

    /**
     * An attempt with no network failed at once, and says nothing of BotGuard's servers: it neither counts nor starts the count over. A
     * cooldown started by it would keep the token from the fetches for 10 min once the network is back.
     */
    @Test
    fun anAttemptWithNoNetworkDoesntCount() {
        attemptEnded(BOTGUARD_UNREACHABLE)
        attemptEnded(NO_NETWORK)
        assertFalse(TvPoTokenProvider.isCoolingDown())

        attemptEnded(BOTGUARD_UNREACHABLE)
        assertTrue(TvPoTokenProvider.isCoolingDown())
    }

    /**
     * Offline during a cooldown, its retry is put off as by a failure: it isn't due at each fetch while offline. The cooldown goes on.
     */
    @Test
    fun anAttemptWithNoNetworkPutsTheCooldownsRetryOff() {
        attemptEnded(BOTGUARD_UNREACHABLE)
        attemptEnded(BOTGUARD_UNREACHABLE)
        ShadowSystemClock.advanceBy(Duration.ofMillis(TvPoTokenProvider.COOLDOWN_MS - 60_000))

        attemptEnded(NO_NETWORK)
        // Past the first retry's time
        ShadowSystemClock.advanceBy(Duration.ofMillis(120_000))

        assertTrue(TvPoTokenProvider.isCoolingDown())
        assertFalse(TvPoTokenProvider.isCooldownRetryDue())

        ShadowSystemClock.advanceBy(Duration.ofMillis(TvPoTokenProvider.COOLDOWN_MS - 120_000))
        assertTrue(TvPoTokenProvider.isCooldownRetryDue())
    }

    /**
     * Whether the device has a network can't be told before the app's prefs are set up (the context isn't): a name not resolved is
     * then BotGuard's host blocked, as with a network. Read outside its try, the context's IllegalStateException failed the attempt's end.
     */
    @Test
    fun aNameNotResolvedBeforeTheContextIsSetUpCounts() {
        val prefs = GlobalPreferences.sInstance
        GlobalPreferences.sInstance = null

        try {
            attemptEnded(BotGuardRequestException("interpreter www.google.com", UnknownHostException("www.google.com")))
            attemptEnded(BotGuardRequestException("interpreter www.google.com", UnknownHostException("www.google.com")))

            assertTrue(TvPoTokenProvider.isCoolingDown())
        } finally {
            GlobalPreferences.sInstance = prefs
        }
    }

    /**
     * As an attempt to make the TV token ends (see TvPoTokenProvider#onAttemptEnded)
     *
     * @param error what it threw, null for a token made
     */
    private fun attemptEnded(error: Throwable?) {
        TvPoTokenProvider::class.java.getDeclaredMethod("onAttemptEnded", Throwable::class.java)
            .apply { isAccessible = true }
            .invoke(TvPoTokenProvider, error)
    }

    /**
     * None kept by a run before to take: a fetch would wait for one to be made (see aFetchWaitsOnlyForATvPoTokenToBeMade)
     */
    private fun withoutKeptTokens(block: () -> Unit) {
        val mayTakeKept = providerField("mayTakeKept")
        val mayTakeKeptBefore = mayTakeKept.get(null)

        try {
            mayTakeKept.set(null, false)
            block()
        } finally {
            mayTakeKept.set(null, mayTakeKeptBefore)
        }
    }

    private companion object {
        const val VIDEO_ID = "dQw4w9WgXcQ"

        /**
         * The interpreter's script couldn't be got: EV8S1ENN's, likely, a CN path that reaches youtube.com but not www.google.com
         */
        val BOTGUARD_UNREACHABLE = BotGuardRequestException("interpreter www.google.com",
            SSLHandshakeException("Trust anchor for certification path not found."))

        /**
         * Cronet's ERR_INTERNET_DISCONNECTED: the device had no network (e.g. a TV that woke before its Wi-Fi did)
         */
        val NO_NETWORK: Throwable = IOException(object : NetworkException(
            "Exception in CronetUrlRequest: ErrorCode=${NetworkException.ERROR_INTERNET_DISCONNECTED}", null) {
            override fun getErrorCode(): Int = NetworkException.ERROR_INTERNET_DISCONNECTED

            override fun getCronetInternalErrorCode(): Int = 0

            override fun immediatelyRetryable(): Boolean = false
        })
    }

    private fun setTvPotRejected(rejected: Boolean) {
        tvPotRejectedField().setBoolean(null, rejected)
    }

    private fun isTvPotRejected(): Boolean = tvPotRejectedField().getBoolean(null)

    private fun gateField(name: String) = PoTokenGate::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun providerField(name: String) = TvPoTokenProvider::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun tvPotRejectedField() =
        PoTokenGate::class.java.getDeclaredField("mTvPotRejected").apply { isAccessible = true }
}
