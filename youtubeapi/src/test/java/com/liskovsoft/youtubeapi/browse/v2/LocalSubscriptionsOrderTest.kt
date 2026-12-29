package com.liskovsoft.youtubeapi.browse.v2

import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.channelgroups.ChannelGroupServiceImpl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The channels subscribed to on this device (e.g. signed out) in the Channels section: Alphabetically sorts them by name, as YouTube
 * does its own (see BrowseService2Wrapper.getSubscribedChannelsByName). They came in the order they were subscribed to whatever the
 * sorting.
 */
@RunWith(RobolectricTestRunner::class)
class LocalSubscriptionsOrderTest {
    @Before
    fun setUp() {
        GlobalPreferences.instance(RuntimeEnvironment.getApplication())
        ChannelGroupServiceImpl.exportData("")

        // The latest first
        for (name in listOf("Zebra", "apple", "Éclair", "Mango")) {
            ChannelGroupServiceImpl.subscribe(true, "UC$name", name, "https://yt3.ggpht.com/$name")
        }
    }

    @After
    fun tearDown() {
        ChannelGroupServiceImpl.exportData("")
    }

    @Test
    fun alphabeticallyIsByName() {
        val channels = BrowseService2Wrapper.getCachedChannels(null, byName = true)?.mediaItems.orEmpty()

        // Of the language, not of the code points: É with the E's, a with the A's
        assertEquals(listOf("apple", "Éclair", "Mango", "Zebra"), channels.map { it.title })
        assertEquals(listOf("UCapple", "UCÉclair", "UCMango", "UCZebra"), channels.map { it.channelId })
    }

    @Test
    fun theOtherSortingsKeepTheOrderOfSubscribing() {
        val channels = BrowseService2Wrapper.getCachedChannels(null)?.mediaItems.orEmpty()

        assertEquals(listOf("Mango", "Éclair", "apple", "Zebra"), channels.map { it.title })
    }
}
