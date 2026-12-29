package com.liskovsoft.youtubeapi.comments.gen

import com.liskovsoft.youtubeapi.next.v2.gen.ContinuationItem

internal data class CommentsResult(
    val continuationContents: ContinuationContents?,
    /**
     * The web's way of sending comments, not the TV's: read only to tell an answer that came that way (see
     * CommentGroupImpl#getEmptyReason)
     */
    val onResponseReceivedEndpoints: List<Any?>? = null
) {
    data class ContinuationContents(
        val itemSectionContinuation: ItemSectionContinuation?
    ) {
        data class ItemSectionContinuation(
            val contents: List<CommentItemWrapper?>?,
            val continuations: List<ContinuationItem?>?
        )
    }
}