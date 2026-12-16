package com.liskovsoft.youtubeapi.ailabel

/**
 * The part of the TV client's reel_item_watch response that holds the badge over a video's title: "AI" on a video YouTube labels
 * as made with AI, or another notice (e.g. "Includes paid promotion"). Asked of any video, not only a short.
 */
internal data class AiLabelResult(
    val status: String?, // e.g. "REEL_ITEM_WATCH_STATUS_SUCCEEDED"
    val overlay: Overlay? // missing when there's no such video
) {
    data class Overlay(
        val reelPlayerOverlayRenderer: ReelPlayerOverlayRenderer?
    )

    data class ReelPlayerOverlayRenderer(
        val badge: Badge?
    )

    data class Badge(
        val metadataBadgeRenderer: MetadataBadgeRenderer?
    )

    data class MetadataBadgeRenderer(
        val icon: Icon?,
        val label: String? // in the language asked for
    )

    data class Icon(
        val iconType: String? // "INFO" on the AI badge, "MONEY_HAND" on paid promotion
    )
}
