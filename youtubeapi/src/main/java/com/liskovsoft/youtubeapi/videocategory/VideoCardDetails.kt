package com.liskovsoft.youtubeapi.videocategory

/**
 * What the card of a video tells besides its title, as it is now (see VideoCategoryService.getVideoCardDetails)
 */
internal data class VideoCardDetails(
    val channelName: String?,
    val viewCount: Long?,
    /**
     * The publish time (ms), null when the video has none (e.g. private)
     */
    val publishedMs: Long?
)
