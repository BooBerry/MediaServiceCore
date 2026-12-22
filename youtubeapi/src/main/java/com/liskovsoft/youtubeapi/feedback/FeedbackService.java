package com.liskovsoft.youtubeapi.feedback;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.helpers.NoAnswerException;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackReasons;
import com.liskovsoft.mediaserviceinterfaces.data.FeedbackReasons.FeedbackItem;
import com.liskovsoft.youtubeapi.feedback.models.FeedbackReason;
import com.liskovsoft.youtubeapi.feedback.models.FeedbackResponse;
import com.liskovsoft.youtubeapi.track.TrackingService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import retrofit2.Call;
import retrofit2.Response;

public class FeedbackService {
    private static FeedbackService sInstance;
    private final FeedbackApi mFeedbackApi;

    private FeedbackService() {
        mFeedbackApi = RetrofitHelper.create(FeedbackApi.class);
    }

    public static FeedbackService instance() {
        if (sInstance == null) {
            sInstance = new FeedbackService();
        }

        return sInstance;
    }

    public void markAsNotInterested(String feedbackToken) {
        Call<FeedbackResponse> wrapper = mFeedbackApi.setNotInterested(
                FeedbackApiHelper.getNotInterestedQuery(feedbackToken));
        RetrofitHelper.get(wrapper); // ignore result

        TrackingService.instance().clearCache(); // fix when a user removed video from history and then play it immediately
    }

    /**
     * Removes the videos of the tokens from History (see HistoryRemoval)
     * @return the tokens of the videos removed
     * @throws IllegalStateException the request failed, with why and from where, and none was removed
     */
    public List<String> removeFromHistory(List<String> feedbackTokens) {
        List<String> removed = HistoryRemoval.remove(feedbackTokens, this::sendFeedback);

        TrackingService.instance().clearCache(); // see markAsNotInterested

        return removed;
    }

    /**
     * See HistoryRemoval.Sender
     */
    @Nullable
    private List<Boolean> sendFeedback(List<String> feedbackTokens) {
        Call<FeedbackResponse> wrapper = mFeedbackApi.setNotInterested(FeedbackApiHelper.getFeedbackQuery(feedbackTokens));
        Response<FeedbackResponse> response = RetrofitHelper.getResponse(wrapper);

        // Refused for what it asks, not a request that failed: for several tokens, for all of them or for one of them (e.g. expired),
        // so they're sent one at a time, and the one refused then doesn't stop the others
        if (response != null && response.code() == 400) {
            return feedbackTokens.size() > 1 ? null : Collections.singletonList(false);
        }

        if (response == null || !response.isSuccessful()) {
            throw new NoAnswerException(RetrofitHelper.takeNoAnswerReason());
        }

        FeedbackResponse answer = response.body();

        return answer != null ? answer.getProcessed() : null;
    }

    public FeedbackReasons getReasons(String feedbackToken) {
        Call<FeedbackResponse> wrapper = mFeedbackApi.setNotInterested(
                FeedbackApiHelper.getNotInterestedQuery(feedbackToken));
        FeedbackResponse feedbackResponse = RetrofitHelper.get(wrapper);

        return getFeedbackReasons(feedbackResponse);
    }

    private static FeedbackReasons getFeedbackReasons(FeedbackResponse feedbackResponse) {
        if (feedbackResponse == null || feedbackResponse.getReasons() == null || feedbackResponse.getReasons().isEmpty()) {
            return emptyReasons();
        }

        List<FeedbackItem> feedbackItems = getFeedbackItems(feedbackResponse);

        return new FeedbackReasons() {
            @Override
            public String getTitle() {
                return feedbackResponse.getTitle();
            }

            @Override
            public List<FeedbackItem> getItems() {
                return feedbackItems;
            }
        };
    }
    
    private static List<FeedbackItem> getFeedbackItems(FeedbackResponse feedbackResponse) {
        List<FeedbackItem> feedbackItems = new ArrayList<>();
        for (FeedbackReason reason : feedbackResponse.getReasons()) {
            feedbackItems.add(new FeedbackItem() {
                @Override
                public String getTitle() {
                    return reason.getTitle();
                }

                @Override
                public String getToken() {
                    return reason.getToken();
                }
            });
        }
        return feedbackItems;
    }

    private static FeedbackReasons emptyReasons() {
        return new FeedbackReasons() {
            @Override
            public String getTitle() {
                return null;
            }

            @Override
            public List<FeedbackItem> getItems() {
                return null;
            }
        };
    }
}
