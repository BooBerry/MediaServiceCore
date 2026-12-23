package com.liskovsoft.youtubeapi.service.internal

import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy

/**
 * The formats kept are of the account they were fetched as (see FormatInfoCache): a video focused as one account, then opened signed out,
 * was played with that account's (Android_TV_4K, 2026-12-22)
 */
@RunWith(RobolectricTestRunner::class)
class AccountChangeFormatsTest {
    private val manager = YouTubeAccountManager.instance(YouTubeSignInService.instance())
    private val cache = FormatInfoWrapper.javaClass.getDeclaredField("mCache").apply { isAccessible = true }.get(FormatInfoWrapper) as FormatInfoCache
    private val first = account("First", true)
    private val second = account("Second", false)

    @Before
    fun setUp() {
        manager.init() // else the stored ones may replace these
        accounts().clear()
        accounts().addAll(listOf(first, second))
        cache.clear()
        cache.put(formatInfo("playing"))
        cache.prefetch("focused") { cache.put(formatInfo("focused")) }
        assertTrue(cache.contains("playing"))
        assertTrue(cache.contains("focused"))
    }

    @After
    fun tearDown() {
        accounts().clear()
        cache.clear()
    }

    @Test
    fun signedOutTakesNoneOfTheAccounts() {
        manager.selectAccount(null)

        assertNull(manager.selectedAccount)
        assertNoneKept()
    }

    @Test
    fun anotherAccountTakesNoneOfTheOneBefore() {
        manager.selectAccount(second)

        assertTrue(second.isSelected)
        assertNoneKept()
    }

    /**
     * Began as the account before: it ends after the switch, and keeps nothing
     */
    @Test
    fun aFetchAheadRunningThroughTheSwitchKeepsNothing() {
        cache.prefetch("next") {
            manager.selectAccount(null)
            cache.put(formatInfo("next"))
        }

        assertFalse(cache.contains("next"))
        assertNoneKept()
    }

    /**
     * No switch: they're still its own
     */
    @Test
    fun theSameAccountPickedAgainKeepsThem() {
        manager.selectAccount(first)

        assertTrue(cache.contains("playing"))
        assertTrue(cache.contains("focused"))
    }

    private fun assertNoneKept() {
        assertFalse(cache.contains("playing"))
        assertFalse(cache.contains("focused"))
    }

    @Suppress("UNCHECKED_CAST")
    private fun accounts(): MutableList<Account> =
        YouTubeAccountManager::class.java.getDeclaredField("mAccounts").apply { isAccessible = true }.get(manager) as MutableList<Account>

    private fun account(name: String, isSelected: Boolean): YouTubeAccount =
        YouTubeAccount.from(Helpers.mergeData(0, name, null, isSelected, "token-$name", "$name@example.com", true, null, name))

    private fun formatInfo(videoId: String): MediaItemFormatInfo =
        Proxy.newProxyInstance(MediaItemFormatInfo::class.java.classLoader, arrayOf(MediaItemFormatInfo::class.java)) { _, method, _ ->
            when (method.name) {
                "getVideoId" -> videoId
                "isCacheActual" -> true
                else -> if (method.returnType == Boolean::class.javaPrimitiveType) false else null
            }
        } as MediaItemFormatInfo
}
