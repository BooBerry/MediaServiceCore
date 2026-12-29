package com.liskovsoft.youtubeapi.videoinfo.models;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.youtubeapi.videoinfo.RequestCountry;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A video not played in the request's country is told by fields that aren't translated: the countries it plays in, and the country of
 * the request in the answer's visitor data (fixgeo 2026-12-17, WEB's answers of 21ex9zU6iWg and jNQXAC9IVRw from the US)
 */
@RunWith(RobolectricTestRunner.class)
public class VideoInfoRegionTest {
    /**
     * WEB's, from the US, of 21ex9zU6iWg; its padding URL-encoded as the answer has it
     */
    private static final String VISITOR_US = "CgtKUzhYdzZleXI1MCiRy5HZBjIKCgJVUxIEGgAgHg%3D%3D";
    /**
     * IOS's, from the US, longer: the region's message has more fields
     */
    private static final String VISITOR_US_IOS = "CgtsbEpMU09fQW0yZyiTy5HZBjIRCgJVUxILGgAgVVIFCMoEEGc6AggBSAE";

    @Test
    public void aVideoOnlyPlayedElsewhereIsRegionBlocked() {
        VideoInfo info = read(answer("\"AU\"", VISITOR_US));

        assertTrue(info.isUnplayable());
        assertTrue(info.isRegionBlocked());
    }

    @Test
    public void aVideoPlayedInTheRequestsCountryIsnt() {
        assertFalse(read(answer("\"AD\", \"AU\", \"US\", \"ZW\"", VISITOR_US)).isRegionBlocked());
    }

    /**
     * Either not known: not told so. TV's, IOS's and ANDROID_VR's answers have no list.
     */
    @Test
    public void withoutTheListOrTheCountryItIsnt() {
        assertFalse(read("{\"playabilityStatus\": {\"status\": \"UNPLAYABLE\", \"reason\": \"The uploader has not made this video "
                + "available in your country\"}, \"responseContext\": {\"visitorData\": \"" + VISITOR_US + "\"}}").isRegionBlocked());
        assertFalse(read(answer("\"AU\"", "not base64!")).isRegionBlocked());
        assertFalse(read("{\"playabilityStatus\": {\"status\": \"UNPLAYABLE\"}, \"microformat\": {\"playerMicroformatRenderer\": "
                + "{\"availableCountries\": [\"AU\"]}}}").isRegionBlocked());
    }

    @Test
    public void theRequestsCountryIsReadFromTheVisitorData() {
        assertEquals("US", RequestCountry.of(VISITOR_US));
        assertEquals("US", RequestCountry.of(VISITOR_US.replace("%3D", "=")));
        assertEquals("US", RequestCountry.of(VISITOR_US_IOS));
        assertNull(RequestCountry.of(null));
        assertNull(RequestCountry.of(""));
        assertNull(RequestCountry.of("not base64!"));
        // A message with no region field: the visitor id and the time alone
        assertNull(RequestCountry.of("CgtKUzhYdzZleXI1MCiRy5HZBg"));
        // Cut short inside the region field
        assertNull(RequestCountry.of("CgtKUzhYdzZleXI1MCiRy5HZBjIKCgJV"));
    }

    private static String answer(String countries, String visitorData) {
        return "{\"playabilityStatus\": {\"status\": \"UNPLAYABLE\", \"reason\": \"Video unavailable\"}, \"microformat\": "
                + "{\"playerMicroformatRenderer\": {\"availableCountries\": [" + countries + "]}}, \"responseContext\": {\"visitorData\": \""
                + visitorData + "\"}}";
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
