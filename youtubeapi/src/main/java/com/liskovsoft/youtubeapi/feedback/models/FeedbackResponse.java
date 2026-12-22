package com.liskovsoft.youtubeapi.feedback.models;

import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;
import com.liskovsoft.googlecommon.common.models.V2.TextItem;

import java.util.ArrayList;
import java.util.List;

public class FeedbackResponse {
    @JsonPath("$.feedbackResponses[0].isProcessed")
    private boolean mIsProcessed;

    @JsonPath("$.feedbackResponses[0].followUpDialog.dismissalFollowUpRenderer.reasons")
    private List<FeedbackReason> mReasons;

    @JsonPath("$.feedbackResponses[0].followUpDialog.dismissalFollowUpRenderer.dismissalReasonsPrompt")
    private TextItem mTitle;

    @JsonPath("$.feedbackResponses")
    private List<FeedbackResult> mResults;

    public boolean isProcessed() {
        return mIsProcessed;
    }

    /**
     * Of a request of several tokens: whether each one was taken, in their order. An answer that doesn't say is left out, so there can
     * be fewer than the tokens sent.
     */
    public List<Boolean> getProcessed() {
        List<Boolean> processed = new ArrayList<>();

        if (mResults != null) {
            for (FeedbackResult result : mResults) {
                processed.add(result.isProcessed());
            }
        }

        return processed;
    }

    public List<FeedbackReason> getReasons() {
        return mReasons;
    }

    public String getTitle() {
        return mTitle != null ? mTitle.toString() : null;
    }
}
