package com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;
import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The fields' paths that aren't in a response are told without JsonPath's throw (see SimpleJsonPath, JsonPathTypeAdapter#readPath),
 * and the classes come out as they did: a field's next path is read after one that's missing, a value keeps its type, an object or a
 * list is still JsonPath's to read. 3ZDV41CQ: 1132 paths, 537 of them missing, took 1278 ms of a cold TV player parse.
 */
@RunWith(RobolectricTestRunner.class)
public class JsonPathTypeAdapterPathsTest {
    private static final String VIDEO_ID = "jsonPaths01";
    private static final String RESPONSE = "{"
            + "\"videoDetails\": {\"title\": \"A title\", \"isLive\": true, \"lengthSeconds\": \"212\", \"viewCount\": null},"
            + "\"streamingData\": {"
            + "\"adaptiveFormats\": ["
            + "{\"itag\": 140, \"url\": \"https://rr1---sn-test.googlevideo.com/a\", \"loudnessDb\": -7.5, \"lastModified\": 1700000000000},"
            + "{\"itag\": 251, \"cipher\": \"s=abc\"}],"
            + "\"formats\": [{\"itag\": 18, \"url\": \"https://rr1---sn-test.googlevideo.com/f\"}]}"
            + "}";

    public static class Format {
        @JsonPath("$.itag")
        private int mItag = -1;
        // The first two aren't there for a format with a URL: the third is read
        @JsonPath({"$.signatureCipher", "$.cipher", "$.url"})
        private String mUrl;
        @JsonPath("$.loudnessDb")
        private float mLoudnessDb;
        @JsonPath("$.lastModified")
        private int mLastModified;
    }

    public static class Answer {
        // A path through objects that aren't there, then the one that is
        @JsonPath({"$.playerResponse.videoDetails.title", "$.videoDetails.title"})
        private String mTitle;
        @JsonPath("$.videoDetails.isLive")
        private boolean mIsLive;
        @JsonPath("$.videoDetails.lengthSeconds")
        private String mLengthSeconds;
        // There, null: nothing set, as before
        @JsonPath("$.videoDetails.viewCount")
        private String mViewCount;
        @JsonPath("$.videoDetails.latencyClass")
        private String mLatencyClass;
        // A wildcard: JsonPath's to read
        @JsonPath("$.streamingData.adaptiveFormats[*]")
        private List<Format> mAdaptiveFormats;
        // An object at a path of names and indexes: found without JsonPath, read by it
        @JsonPath("$.streamingData.formats[0]")
        private Format mFirstFormat;
        @JsonPath("$.streamingData.formats[1]")
        private Format mSecondFormat;
        @JsonPath("$.captions.playerCaptionsTracklistRenderer.captionTracks[*]")
        private List<Format> mCaptionTracks;
    }

    @Test
    public void theClassesComeOutAsBefore() {
        Answer answer = read(RESPONSE);

        assertNotNull(answer);
        assertEquals("A title", answer.mTitle);
        assertTrue(answer.mIsLive);
        assertEquals("212", answer.mLengthSeconds);
        assertNull(answer.mViewCount);
        assertNull(answer.mLatencyClass);
        assertNull(answer.mSecondFormat);
        assertNull(answer.mCaptionTracks);

        assertEquals(2, answer.mAdaptiveFormats.size());
        Format audio = answer.mAdaptiveFormats.get(0);
        assertEquals(140, audio.mItag);
        assertEquals("https://rr1---sn-test.googlevideo.com/a", audio.mUrl);
        assertEquals(-7.5f, audio.mLoudnessDb, 0f);
        // Past an int: cut as it was
        assertEquals((int) 1_700_000_000_000L, audio.mLastModified);

        Format ciphered = answer.mAdaptiveFormats.get(1);
        assertEquals(251, ciphered.mItag);
        assertEquals("s=abc", ciphered.mUrl);
        assertEquals(0f, ciphered.mLoudnessDb, 0f);

        assertEquals(18, answer.mFirstFormat.mItag);
        assertEquals("https://rr1---sn-test.googlevideo.com/f", answer.mFirstFormat.mUrl);
    }

    /**
     * The parse's stage still counts each path read and each one not there (see FetchStages)
     */
    @Test
    public void theParseSaysHowManyPathsItReadAndMissed() {
        FetchStages.open(VIDEO_ID);

        try {
            assertNotNull(read(RESPONSE));
        } finally {
            FetchStages.close();
        }

        String detail = null;

        for (FetchStages.Stage stage : FetchStages.take(VIDEO_ID)) {
            if ("parse".equals(stage.name)) {
                detail = stage.detail;
            }
        }

        // The answer's: title 2 (1 missing), isLive, lengthSeconds, viewCount, latencyClass (missing), the formats' list, formats[0],
        // formats[1] (missing), the captions' list (missing): 10 paths, 4 missing. Format 140: itag, three for its URL (2 missing),
        // loudnessDb, lastModified: 6, 2 missing. Format 251: itag, two for its URL (1 missing), loudnessDb and lastModified (missing):
        // 5, 3 missing. Format 18: itag, three for its URL (2 missing), loudnessDb and lastModified (missing): 6, 4 missing.
        assertNotNull(detail);
        assertTrue(detail, detail.contains("27 paths "));
        assertTrue(detail, detail.contains("(13 missing)"));
    }

    @Test
    public void anAnswerWithNoneOfThePathsIsNoObject() {
        assertNull(read("{\"other\": 1}"));
        assertFalse(read("{\"videoDetails\": {\"isLive\": false}}").mIsLive);
    }

    private static Answer read(String json) {
        Configuration conf = Configuration
                .builder()
                .mappingProvider(new GsonMappingProvider())
                .jsonProvider(new GsonJsonProvider())
                .build();
        JsonPathTypeAdapter<Answer> adapter = new JsonPathTypeAdapter<>(com.jayway.jsonpath.JsonPath.using(conf), Answer.class);

        return adapter.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }
}
