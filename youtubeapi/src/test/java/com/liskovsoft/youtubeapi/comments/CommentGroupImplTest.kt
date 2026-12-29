package com.liskovsoft.youtubeapi.comments

import com.liskovsoft.youtubeapi.comments.gen.CommentItemWrapper
import com.liskovsoft.youtubeapi.comments.gen.CommentRenderer
import com.liskovsoft.youtubeapi.comments.gen.CommentsResult
import com.liskovsoft.youtubeapi.comments.gen.CommentsResult.ContinuationContents
import com.liskovsoft.youtubeapi.comments.gen.CommentsResult.ContinuationContents.ItemSectionContinuation
import com.liskovsoft.youtubeapi.comments.impl.CommentGroupImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * An answer with no comment says what it lacked: NBFFQG45's panel said "Oops! Nothing here" over "130 comments", and nothing told an
 * answer YouTube had changed from a failed request
 */
class CommentGroupImplTest {
    @Test
    fun anAnswerWithCommentsLacksNothing() {
        assertNull(group(listOf(CommentItemWrapper(CommentItemWrapper.CommentThreadRenderer(
            CommentItemWrapper.CommentThreadRenderer.Comment(renderer())), null))).getEmptyReason())
    }

    @Test
    fun anEmptyAnswerSaysWhatItLacked() {
        assertEquals("no continuationContents", CommentGroupImpl(CommentsResult(null)).getEmptyReason())
        assertEquals("no continuationContents, onResponseReceivedEndpoints instead",
            CommentGroupImpl(CommentsResult(null, listOf(mapOf("reloadContinuationItemsCommand" to null)))).getEmptyReason())
        assertEquals("no itemSectionContinuation", CommentGroupImpl(CommentsResult(ContinuationContents(null))).getEmptyReason())
        assertEquals("no contents", group(null).getEmptyReason())
        assertEquals("2 items, none a comment", group(listOf(CommentItemWrapper(null, null), null)).getEmptyReason())
    }

    private fun group(contents: List<CommentItemWrapper?>?): CommentGroupImpl {
        return CommentGroupImpl(CommentsResult(ContinuationContents(ItemSectionContinuation(contents, null))))
    }

    private fun renderer(): CommentRenderer {
        return CommentRenderer("id", null, null, null, null, null, null, null, null, null)
    }
}
