package com.liskovsoft.mediaserviceinterfaces.data;

import java.util.List;

/**
 * YouTube's "Most replayed" graph of a video: how much each part of it is watched again. Popular videos have one, videos with few
 * views have none.
 */
public interface Heatmap {
    /**
     * The parts of the video, in order, end to end (YouTube gives 100)
     */
    List<Part> getParts();

    /**
     * The height YouTube draws a part with a score of 0 at, as a share of the highest part's (e.g. 4 dp of 28 dp: 0.14)
     */
    float getMinHeight();

    interface Part {
        long getStartMs();
        long getDurationMs();
        /**
         * How much the part is watched again: 0 for the least replayed part of the video, 1 for the most
         */
        float getScore();
    }
}
