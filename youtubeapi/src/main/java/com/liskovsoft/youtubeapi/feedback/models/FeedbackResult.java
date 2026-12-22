package com.liskovsoft.youtubeapi.feedback.models;

import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;

/**
 * The answer to one token of a request (see FeedbackResponse#getProcessed)
 */
public class FeedbackResult {
    @JsonPath("$.isProcessed")
    private Boolean mIsProcessed;

    public boolean isProcessed() {
        return mIsProcessed != null && mIsProcessed;
    }
}
