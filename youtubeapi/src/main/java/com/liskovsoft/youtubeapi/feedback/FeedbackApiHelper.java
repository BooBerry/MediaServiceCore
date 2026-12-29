package com.liskovsoft.youtubeapi.feedback;

import com.liskovsoft.youtubeapi.common.helpers.PostDataHelper;

import java.util.Collections;
import java.util.List;

public class FeedbackApiHelper {
    private static final String NOT_INTERESTED_QUERY = "\"feedbackTokens\":[%s]";

    public static String getNotInterestedQuery(String feedbackToken) {
        return getFeedbackQuery(Collections.singletonList(feedbackToken));
    }

    /**
     * Several tokens in one request (see HistoryRemoval)
     */
    public static String getFeedbackQuery(List<String> feedbackTokens) {
        return PostDataHelper.createQueryTV(getFeedbackData(feedbackTokens));
    }

    static String getFeedbackData(List<String> feedbackTokens) {
        StringBuilder tokens = new StringBuilder();

        for (String token : feedbackTokens) {
            if (tokens.length() > 0) {
                tokens.append(',');
            }

            tokens.append('"').append(token).append('"');
        }

        return String.format(NOT_INTERESTED_QUERY, tokens);
    }
}
