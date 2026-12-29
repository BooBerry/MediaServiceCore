package com.liskovsoft.youtubeapi.channelgroups.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A video of a playlist kept on this device without an image (e.g. added from the player, whose metadata has none) showed blank, and
 * so did its playlist's card in the Playlists section
 */
class ItemImplTest {
    @Test
    fun videoWithoutAnImageHasItsThumbnail() {
        val image = "https://i.ytimg.com/vi/9bZkp7q19f0/hq720.jpg?sqp=abc"

        assertEquals("https://i.ytimg.com/vi/9bZkp7q19f0/hqdefault.jpg", ItemImpl(videoId = "9bZkp7q19f0", title = "Video").getIconUrl())
        assertEquals(image, ItemImpl(videoId = "9bZkp7q19f0", iconUrl = image).getIconUrl())
        // A channel (of a subscription group) has no video to take one from
        assertNull(ItemImpl(channelId = "UCchannel", title = "Channel").getIconUrl())
    }
}
