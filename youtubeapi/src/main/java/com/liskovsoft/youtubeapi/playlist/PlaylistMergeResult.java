package com.liskovsoft.youtubeapi.playlist;

import java.util.Collections;
import java.util.List;

/**
 * What merging a playlist kept on this device into one on YouTube did (see PlaylistServiceWrapper.mergeCachedPlaylist)
 */
public final class PlaylistMergeResult {
    private final List<String> mAddedVideoIds;
    private final int mExistingCount;
    private final int mFailedCount;

    PlaylistMergeResult(List<String> addedVideoIds, int existingCount, int failedCount) {
        mAddedVideoIds = Collections.unmodifiableList(addedVideoIds);
        mExistingCount = existingCount;
        mFailedCount = failedCount;
    }

    /**
     * The videos added to the playlist on YouTube, e.g. to mark them as in Watch later in the app right away
     */
    public List<String> getAddedVideoIds() {
        return mAddedVideoIds;
    }

    public int getAddedCount() {
        return mAddedVideoIds.size();
    }

    /**
     * The videos the playlist on YouTube had already: not added again
     */
    public int getExistingCount() {
        return mExistingCount;
    }

    /**
     * The videos YouTube refused, e.g. one deleted since, or the playlist is full (5000 videos at most)
     */
    public int getFailedCount() {
        return mFailedCount;
    }
}
