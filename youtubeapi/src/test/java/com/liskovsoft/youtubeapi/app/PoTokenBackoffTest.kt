package com.liskovsoft.youtubeapi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoTokenBackoffTest {
    private var now = 1_000L
    private val backoff = PoTokenBackoff { now }
    private val failure = IllegalStateException("Interrupted OkHttp request to https://www.google.com/js/th/x.js")

    /**
     * A minute, then longer each time it fails again, up to half an hour
     */
    @Test
    fun theBackoffGrowsWithEachFailureInARow() {
        val expected = listOf(1, 2, 5, 10, 30, 30).map { it * 60_000L }

        for (backoffMs in expected) {
            backoff.onFailed("TLS failed (www.google.com)", failure)

            now += backoffMs - 1
            assertTrue(backoff.isOn())
            now += 1
            assertFalse(backoff.isOn())
        }

        assertEquals("TLS failed (www.google.com)", backoff.cause)
        assertNull(backoff.errorIfOn())
    }

    /**
     * A token made: the next failure backs off a minute again
     */
    @Test
    fun aTokenMadeEndsIt() {
        backoff.onFailed("timeout", failure)
        backoff.onFailed("timeout", failure)
        backoff.onMade()

        assertFalse(backoff.isOn())
        assertNull(backoff.cause)

        backoff.onFailed("timeout", failure)
        now += 60_000
        assertFalse(backoff.isOn())
    }

    @Test
    fun noneBeforeAFailure() {
        assertFalse(backoff.isOn())
        assertNull(backoff.cause)
    }
}
