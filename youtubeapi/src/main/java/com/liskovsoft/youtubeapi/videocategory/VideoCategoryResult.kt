package com.liskovsoft.youtubeapi.videocategory

import com.google.gson.annotations.SerializedName

/**
 * The part of the player response that holds the category, the publish date, whether the video is a live stream, its title, its
 * channel's name and its view count, and whether it was refused
 */
internal data class VideoCategoryResult(
    val microformat: Microformat?,
    val videoDetails: VideoDetails? = null,
    val playabilityStatus: PlayabilityStatus? = null
) {
    data class Microformat(
        @SerializedName("playerMicroformatRenderer", alternate = ["microformatDataRenderer"]) // the second is WEB_MUSIC's
        val playerMicroformatRenderer: PlayerMicroformatRenderer?
    )

    data class PlayerMicroformatRenderer(
        val category: String?, // e.g. "Music", in English whatever the language
        val publishDate: String?, // e.g. "2026-09-27T09:00:14-07:00". WEB_MUSIC has 1970 for a live or upcoming stream.
        val uploadDate: String?,
        val pageOwnerDetails: PageOwnerDetails? = null // WEB_MUSIC's
    )

    data class PageOwnerDetails(
        val name: String? // the channel's name, e.g. "BigSeanVEVO", where WEB_MUSIC's author is the artist's, "Big Sean"
    )

    data class VideoDetails(
        val isLiveContent: Boolean?, // a live stream, live or ended. A premiere isn't one.
        val isUpcoming: Boolean?,
        val isLive: Boolean? = null, // live now
        val author: String? = null, // the channel's name
        val viewCount: String? = null, // a number in a string, e.g. "1234567"
        val title: String? = null // as the channel wrote it, whatever the language
    )

    data class PlayabilityStatus(
        val status: String?, // e.g. "OK", "LOGIN_REQUIRED"
        val messages: List<String?>? = null // e.g. a private video's
    )
}
