package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages.Stage;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * A player request's time was the server's, the network's and the parse's in one: a 0.4-3.1 s TV player request couldn't be told apart
 * (4A6ZHHRE, Q9Z128AF). The read of its response's body and its parse are stages of their own, under the request's (see
 * JsonPathTypeAdapter#read).
 */
@RunWith(RobolectricTestRunner.class)
public class PlayerRequestStagesTest {
    private static final String VIDEO_ID = "requestStages1";
    /**
     * About 2.5 KB: its body's stage says "3 KB"
     */
    private static final String RESPONSE = "{\"playabilityStatus\": {\"status\": \"OK\"}, \"videoDetails\": {\"videoId\": \"" + VIDEO_ID
            + "\", \"title\": \"" + new String(new char[2_400]).replace('\0', 'a') + "\", \"lengthSeconds\": \"212\"}}";
    /**
     * Each read of the clock is 10 ms later: each stage has a time of its own
     */
    private final AtomicLong mNow = new AtomicLong(1_000);

    @Before
    public void setUp() {
        FetchStages.resetForTesting(() -> mNow.getAndAdd(10));
    }

    @After
    public void tearDown() {
        FetchStages.resetForTesting(null);
    }

    @Test
    public void aResponsesBodyAndParseAreStagesOfItsRequest() {
        FetchStages.open(VIDEO_ID);
        VideoInfo info;

        try {
            info = FetchStages.time("request", null, () -> read(RESPONSE));
        } finally {
            FetchStages.close();
        }

        assertNotNull(info);
        List<Stage> stages = FetchStages.take(VIDEO_ID);
        assertEquals(3, stages.size());
        Stage request = stages.get(0);
        Stage body = stages.get(1);
        Stage parse = stages.get(2);

        assertEquals("request", request.name);
        assertEquals("body", body.name);
        assertEquals("parse", parse.name);
        assertEquals(request.depth + 1, body.depth);
        assertEquals(request.depth + 1, parse.depth);
        // The body's size, read before the parse, both within the request. The parse says where its time went: its document's tree,
        // the parts of it written out and parsed again for the classes of fields, and the fields' paths read (NBFFQG45: 100-110 KB
        // took 0.8-1.0 s)
        assertEquals("3 KB", body.detail);
        assertTrue(parse.detail, parse.detail.matches("document \\d+ ms, \\d+ parts \\d+ ms \\(\\d+ KB\\), \\d+ paths \\d+ ms \\(\\d+ missing\\)"));
        assertTrue(body.endMs <= parse.startMs);
        assertTrue(request.startMs < body.startMs);
        assertTrue(parse.endMs < request.endMs);
    }

    /**
     * Up to six stages a request since its body and parse are: a fetch that asks all 11 clients (N888ND4C's geo block) went past 64, and
     * the stages dropped were the last to end, the fetch's own among them
     */
    @Test
    public void aFetchOfElevenClientsKeepsAllItsStages() {
        FetchStages.Span fetch = FetchStages.open(VIDEO_ID);

        for (int client = 0; client < 11; client++) {
            FetchStages.Span attempt = FetchStages.begin("client" + client + " attempt");
            FetchStages.mark("poToken", null);
            FetchStages.Span request = FetchStages.begin("request");
            FetchStages.mark("body", "4 KB");
            FetchStages.mark("parse", null);
            request.end(null);
            FetchStages.mark("decipher", null);
            attempt.end("unplayable");
        }

        fetch.end(null);
        FetchStages.close();

        List<Stage> stages = FetchStages.take(VIDEO_ID);
        assertEquals(11 * 6 + 1, stages.size());
        assertEquals("fetch", stages.get(0).name);
    }

    private static VideoInfo read(String json) {
        Configuration conf = Configuration
                .builder()
                .mappingProvider(new GsonMappingProvider())
                .jsonProvider(new GsonJsonProvider())
                .build();

        JsonPathTypeAdapter<VideoInfo> adapter = new JsonPathTypeAdapter<>(JsonPath.using(conf), VideoInfo.class);

        return adapter.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}
