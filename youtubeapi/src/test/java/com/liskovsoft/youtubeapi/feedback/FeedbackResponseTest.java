package com.liskovsoft.youtubeapi.feedback;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.youtubeapi.feedback.models.FeedbackResponse;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Whether YouTube took each token of a request (see FeedbackResponse#getProcessed)
 */
@RunWith(RobolectricTestRunner.class)
public class FeedbackResponseTest {
    @Test
    public void eachTokenHasItsAnswerInOrder() {
        FeedbackResponse response = read("{\"feedbackResponses\": [{\"isProcessed\": true}, {\"isProcessed\": false}, {\"isProcessed\": true}]}");

        assertEquals(Arrays.asList(true, false, true), response.getProcessed());
        assertTrue(response.isProcessed());
    }

    /**
     * Fewer than the tokens then: it isn't known whose they are (see HistoryRemoval)
     */
    @Test
    public void anAnswerThatDoesntSayIsLeftOut() {
        FeedbackResponse response = read("{\"feedbackResponses\": [{\"isProcessed\": true}, {\"followUp\": {}}]}");

        assertEquals(Collections.singletonList(true), response.getProcessed());
    }

    @Test
    public void noAnswersAreNone() {
        assertEquals(Collections.emptyList(), new FeedbackResponse().getProcessed());
    }

    /**
     * As the requests read their responses (see JsonPathConverterFactory)
     */
    private static FeedbackResponse read(String json) {
        Configuration configuration = Configuration.builder()
                .mappingProvider(new GsonMappingProvider()).jsonProvider(new GsonJsonProvider()).build();

        return new JsonPathTypeAdapter<FeedbackResponse>(JsonPath.using(configuration), FeedbackResponse.class)
                .read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}
