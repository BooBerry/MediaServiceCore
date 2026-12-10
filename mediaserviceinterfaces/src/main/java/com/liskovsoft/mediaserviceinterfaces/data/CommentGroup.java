package com.liskovsoft.mediaserviceinterfaces.data;

import androidx.annotation.Nullable;

import java.util.List;

public interface CommentGroup {
    @Nullable
    List<CommentItem> getComments();
    @Nullable
    String getNextCommentsKey();

    /**
     * Of an answer with no comment in it: what it lacked, e.g. "no itemSectionContinuation", "20 items, none a comment". Null when it has
     * some, or when not known.
     */
    @Nullable
    default String getEmptyReason() {
        return null;
    }
}
