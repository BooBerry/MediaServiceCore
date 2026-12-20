package com.liskovsoft.youtubeapi.next.v2.impl

import com.liskovsoft.mediaserviceinterfaces.data.Heatmap
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResult.FrameworkUpdates.EntityBatchUpdate.Mutation.Payload.MacroMarkersListEntity.MarkersList

/**
 * The most replayed graph of a video, from its markers in the watch reply (see WatchNextResult.getHeatmapMarkers)
 */
internal class HeatmapImpl private constructor(private val parts: List<Heatmap.Part>, private val minHeight: Float) : Heatmap {
    override fun getParts(): List<Heatmap.Part> = parts
    override fun getMinHeight(): Float = minHeight

    private class PartImpl(private val startMs: Long, private val durationMs: Long, private val score: Float) : Heatmap.Part {
        override fun getStartMs(): Long = startMs
        override fun getDurationMs(): Long = durationMs
        override fun getScore(): Float = score
    }

    companion object {
        /**
         * Null when it has no part that can be read. The scores come from 0 to 1 (2026-10-05): spread to that here all the same, so a
         * reply with others still draws its peak at the top.
         */
        fun from(list: MarkersList): HeatmapImpl? {
            val markers = list.markers?.mapNotNull { marker ->
                val startMs = marker?.startMillis?.toLongOrNull()
                val durationMs = marker?.durationMillis?.toLongOrNull()
                val score = marker?.intensityScoreNormalized

                if (startMs != null && startMs >= 0 && durationMs != null && durationMs > 0 && score != null && !score.isNaN())
                    Triple(startMs, durationMs, score) else null
            }?.sortedBy { it.first }

            if (markers.isNullOrEmpty()) {
                return null
            }

            val low = markers.minOf { it.third }
            val range = markers.maxOf { it.third } - low
            val parts = markers.map { (startMs, durationMs, score) ->
                PartImpl(startMs, durationMs, if (range > 0) ((score - low) / range).toFloat() else 0f)
            }

            val heights = list.markersMetadata?.heatmapMetadata
            val maxHeight = heights?.maxHeightDp ?: 0
            val minHeight = if (maxHeight > 0) ((heights?.minHeightDp ?: 0).toFloat() / maxHeight).coerceIn(0f, 1f) else 0f

            return HeatmapImpl(parts, minHeight)
        }
    }
}
