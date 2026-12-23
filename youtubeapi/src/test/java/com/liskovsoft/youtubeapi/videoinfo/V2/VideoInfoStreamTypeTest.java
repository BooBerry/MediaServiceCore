package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The stream type a video's formats are asked for (see VideoInfoService#isStreamTypeWanted): SABR or DASH picked for it in the player, or
 * DASH for a live stream with "Prefer DASH for live streams" on. A live stream's SABR can't be rewound when its DVR is off (electriceel
 * #244: Polimer News, hDr4o_j1k7A, TV's answer SABR only, VISIONOS's with URLs).
 */
@RunWith(RobolectricTestRunner.class)
public class VideoInfoStreamTypeTest {
    private static final String VIDEO_ID = "hDr4o_j1k7A";

    @After
    public void tearDown() {
        VideoInfoService.instance().clearPickedStreamType();
        VideoInfoService.instance().resetClient();
    }

    /**
     * TV's answer of the live stream: its formats have no URLs
     */
    @Test
    public void formatsWithoutUrlsAreSabrOnly() {
        VideoInfo info = read(answer(true, false, true));

        assertTrue(info.hasSabrFormats());
        assertFalse(info.hasDashFormats());
    }

    /**
     * VISIONOS's: URLs, no SABR
     */
    @Test
    public void formatsWithUrlsAreDashOnly() {
        VideoInfo info = read(answer(true, true, false));

        assertTrue(info.hasDashFormats());
        assertFalse(info.hasSabrFormats());
    }

    /**
     * URLs, and SABR's URL and config besides: either
     */
    @Test
    public void formatsWithUrlsAndSabrAreBoth() {
        VideoInfo info = read(answer(false, true, true));

        assertTrue(info.hasDashFormats());
        assertTrue(info.hasSabrFormats());
    }

    /**
     * Nothing picked, the setting off: the first playable answer, as before
     */
    @Test
    public void byDefaultAnyStreamTypeIsWanted() {
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(true, false, true)), 0, false));
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(true, true, false)), 0, false));
    }

    /**
     * The setting on: a live stream's SABR-only answer is passed over, one with URLs taken
     */
    @Test
    public void aLiveStreamWantsDashWithTheSettingOn() {
        assertFalse(VideoInfoService.isStreamTypeWanted(read(answer(true, false, true)), 0, true));
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(true, true, false)), 0, true));
    }

    /**
     * The setting is of live streams only: a video's SABR-only answer is taken
     */
    @Test
    public void aVideoWantsAnyWithTheSettingOn() {
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(false, false, true)), 0, true));
    }

    /**
     * DASH picked: of a video too
     */
    @Test
    public void dashPickedWantsUrls() {
        assertFalse(VideoInfoService.isStreamTypeWanted(read(answer(false, false, true)), ServiceManager.STREAM_TYPE_DASH, false));
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(false, true, false)), ServiceManager.STREAM_TYPE_DASH, false));
    }

    /**
     * SABR picked: on a live stream with the setting on too, the pick goes first
     */
    @Test
    public void sabrPickedWantsSabr() {
        assertFalse(VideoInfoService.isStreamTypeWanted(read(answer(true, true, false)), ServiceManager.STREAM_TYPE_SABR, true));
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(true, false, true)), ServiceManager.STREAM_TYPE_SABR, true));
        assertTrue(VideoInfoService.isStreamTypeWanted(read(answer(false, true, true)), ServiceManager.STREAM_TYPE_SABR, false));
    }

    /**
     * A live stream with nothing to play it from doesn't play: it's no answer to fall back to (see firstPlayable)
     */
    @Test
    public void aLiveStreamWithNoMediaIsntPlayable() {
        VideoInfo info = read("{\"playabilityStatus\": {\"status\": \"OK\"}, \"videoDetails\": {\"videoId\": \"" + VIDEO_ID
                + "\", \"lengthSeconds\": \"0\", \"isLive\": true}}");

        assertFalse(VideoInfoService.isPlayable(info));
        assertTrue(VideoInfoService.isPlayable(read(answer(true, false, true))));
    }

    /**
     * Of one video: another one is asked for any
     */
    @Test
    public void thePickIsTheVideosOnly() {
        VideoInfoService.instance().pickStreamType(VIDEO_ID, ServiceManager.STREAM_TYPE_DASH);

        assertEquals(ServiceManager.STREAM_TYPE_DASH, VideoInfoService.instance().getPickedStreamType(VIDEO_ID));
        assertEquals(0, VideoInfoService.instance().getPickedStreamType("dQw4w9WgXcQ"));
        assertEquals(0, VideoInfoService.instance().getPickedStreamType(null));
    }

    @Test
    public void anUnknownTypeClearsThePick() {
        VideoInfoService.instance().pickStreamType(VIDEO_ID, ServiceManager.STREAM_TYPE_SABR);
        VideoInfoService.instance().pickStreamType(VIDEO_ID, 7);

        assertEquals(0, VideoInfoService.instance().getPickedStreamType(VIDEO_ID));
    }

    @Test
    public void aClearedPickIsGone() {
        VideoInfoService.instance().pickStreamType(VIDEO_ID, ServiceManager.STREAM_TYPE_SABR);
        VideoInfoService.instance().clearPickedStreamType();

        assertEquals(0, VideoInfoService.instance().getPickedStreamType(VIDEO_ID));
    }

    /**
     * The client of the type failed and is switched past: the others may have the other type only
     */
    @Test
    public void aSwitchOfTheClientDropsThePick() {
        VideoInfoService.instance().pickStreamType(VIDEO_ID, ServiceManager.STREAM_TYPE_DASH);
        VideoInfoService.instance().switchNextFormat(true);

        assertEquals(0, VideoInfoService.instance().getPickedStreamType(VIDEO_ID));
    }

    /**
     * A playable answer with one 1080p format
     *
     * @param hasUrls its format has a URL (DASH), else none (SABR's)
     * @param hasSabrUrl the answer has SABR's URL and config
     */
    private static String answer(boolean isLive, boolean hasUrls, boolean hasSabrUrl) {
        String format = "{\"itag\": 137, \"mimeType\": \"video/mp4; codecs=\\\"avc1.4D4028\\\"\", \"qualityLabel\": \"1080p\""
                + (hasUrls ? ", \"url\": \"https://rr1---sn-abc.googlevideo.com/videoplayback?itag=137\"" : "") + "}";
        String streamingData = "\"streamingData\": {\"adaptiveFormats\": [" + format + "]"
                + (hasSabrUrl ? ", \"serverAbrStreamingUrl\": \"https://rr1---sn-abc.googlevideo.com/videoplayback?sabr=1\"" : "") + "}";
        String playerConfig = hasSabrUrl ? ", \"playerConfig\": {\"mediaCommonConfig\": {\"mediaUstreamerRequestConfig\": "
                + "{\"videoPlaybackUstreamerConfig\": \"CgQIARAB\"}}}" : "";

        return "{\"playabilityStatus\": {\"status\": \"OK\"}, \"videoDetails\": {\"videoId\": \"" + VIDEO_ID + "\", \"lengthSeconds\": \""
                + (isLive ? "0" : "600") + "\", \"isLive\": " + isLive + ", \"isLiveContent\": " + isLive + "}, " + streamingData
                + playerConfig + "}";
    }

    private static VideoInfo read(String json) {
        return newAdapter().read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * As the requests read their responses (see JsonPathConverterFactory)
     */
    private static JsonPathTypeAdapter<VideoInfo> newAdapter() {
        Configuration conf = Configuration
                .builder()
                .mappingProvider(new GsonMappingProvider())
                .jsonProvider(new GsonJsonProvider())
                .build();

        return new JsonPathTypeAdapter<>(JsonPath.using(conf), VideoInfo.class);
    }
}
