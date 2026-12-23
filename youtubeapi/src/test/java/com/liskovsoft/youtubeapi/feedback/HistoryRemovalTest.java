package com.liskovsoft.youtubeapi.feedback;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Videos removed from History: with one request when YouTube says it took each of them, one at a time for the rest
 */
@RunWith(RobolectricTestRunner.class)
public class HistoryRemovalTest {
    private static final List<Boolean> UNSAID = null;
    private final List<List<String>> mSent = new ArrayList<>();
    // A list of results, null for an answer that doesn't say, or a RuntimeException thrown
    private final Deque<Answer> mAnswers = new ArrayDeque<>();

    private static final class Answer {
        final List<Boolean> results;
        final RuntimeException error;

        Answer(List<Boolean> results, RuntimeException error) {
            this.results = results;
            this.error = error;
        }
    }

    @Test
    public void severalAreRemovedWithOneRequest() {
        answer(Arrays.asList(true, true, true));

        assertEquals(Arrays.asList("a", "b", "c"), remove("a", "b", "c"));
        assertEquals(Collections.singletonList(Arrays.asList("a", "b", "c")), mSent);
    }

    /**
     * YouTube takes the first token only: the others aren't said to be removed until they are
     */
    @Test
    public void theOnesNotTakenTogetherAreSentAlone() {
        answer(Arrays.asList(true, false, false));
        answer(Collections.singletonList(true));
        answer(Collections.singletonList(false));

        assertEquals(Arrays.asList("a", "b"), remove("a", "b", "c"));
        assertEquals(Arrays.asList(Arrays.asList("a", "b", "c"), Collections.singletonList("b"), Collections.singletonList("c")), mSent);
    }

    /**
     * One answer for three tokens: it isn't known whose it is
     */
    @Test
    public void fewerAnswersThanTokensAreNotTrusted() {
        answer(Collections.singletonList(true));
        answer(Collections.singletonList(true));
        answer(Collections.singletonList(true));
        answer(Collections.singletonList(true));

        assertEquals(Arrays.asList("a", "b", "c"), remove("a", "b", "c"));
        assertEquals(4, mSent.size());
    }

    /**
     * E.g. several tokens refused as such (HTTP 400, see FeedbackService#sendFeedback)
     */
    @Test
    public void severalNotAnsweredAreSentAlone() {
        answer(UNSAID);
        answer(Collections.singletonList(true));
        answer(UNSAID);

        assertEquals(Arrays.asList("a", "b"), remove("a", "b"));
        assertEquals(Arrays.asList(Arrays.asList("a", "b"), Collections.singletonList("a"), Collections.singletonList("b")), mSent);
    }

    @Test
    public void oneIsRemovedUnlessYouTubeSaysItIsNot() {
        answer(Collections.singletonList(true));
        assertEquals(Collections.singletonList("a"), remove("a"));

        answer(UNSAID);
        assertEquals(Collections.singletonList("a"), remove("a"));

        answer(Collections.emptyList());
        assertEquals(Collections.singletonList("a"), remove("a"));

        answer(Collections.singletonList(false));
        assertEquals(Collections.emptyList(), remove("a"));

        // Not asked again
        assertEquals(4, mSent.size());
    }

    @Test
    public void aFailedRequestSaysWhy() {
        RuntimeException error = new IllegalStateException("HTTP 429 (www.youtube.com)");
        answer(error);

        try {
            remove("a", "b");
            fail("none is removed");
        } catch (IllegalStateException e) {
            assertSame(error, e);
        }

        // Not one at a time after it: those would fail too
        assertEquals(1, mSent.size());
    }

    /**
     * The ones already removed are told, the ones after the failure aren't sent
     */
    @Test
    public void aFailureMidwayKeepsTheOnesRemoved() {
        answer(UNSAID);
        answer(Collections.singletonList(true));
        answer(new IllegalStateException("HTTP 429 (www.youtube.com)"));

        assertEquals(Collections.singletonList("a"), remove("a", "b", "c"));
        assertEquals(3, mSent.size());
    }

    @Test
    public void aTokenIsSentOnce() {
        answer(Arrays.asList(true, true));

        assertEquals(Arrays.asList("a", "b"), remove("a", "b", "a"));
        assertEquals(Collections.singletonList(Arrays.asList("a", "b")), mSent);
    }

    @Test
    public void noTokensNoRequest() {
        assertTrue(remove().isEmpty());
        assertTrue(mSent.isEmpty());
    }

    @Test
    public void theRequestHasEveryToken() {
        assertEquals("\"feedbackTokens\":[\"a\"]", FeedbackApiHelper.getFeedbackData(Collections.singletonList("a")));
        assertEquals("\"feedbackTokens\":[\"a%3D\",\"b\"]", FeedbackApiHelper.getFeedbackData(Arrays.asList("a%3D", "b")));
    }

    private void answer(List<Boolean> results) {
        mAnswers.add(new Answer(results, null));
    }

    private void answer(RuntimeException error) {
        mAnswers.add(new Answer(null, error));
    }

    private List<String> remove(String... tokens) {
        return HistoryRemoval.remove(Arrays.asList(tokens), sent -> {
            mSent.add(new ArrayList<>(sent));
            Answer answer = mAnswers.remove();

            if (answer.error != null) {
                throw answer.error;
            }

            return answer.results;
        });
    }
}
