package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages.Stage;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoDetails;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;
import com.liskovsoft.youtubeapi.videoinfo.models.formats.AdaptiveVideoFormat;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;

import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The high bitrate formats come in the iOS client's HLS manifest, which the player plays only merged with DASH formats: with SABR
 * formats, its request was waited for and unused, 83-606 ms on many starts and 12.2 s once (RFH1606Q jZ5fuS2R0eE, 4A6ZHHRE, AX3FKJJ1,
 * X1VT1GQG). See VideoInfoService#applyFixesIfNeeded.
 */
@RunWith(RobolectricTestRunner.class)
public class SabrHlsFixTest {
    private static final String VIDEO_ID = "sabrHlsFix1";

    @After
    public void tearDown() {
        FetchStages.close();
        FetchStages.take(VIDEO_ID);
    }

    /**
     * A 1080p answer with no HLS manifest, the extended HLS formats on: only its formats being SABR's keeps the request from being made
     */
    @Test
    public void sabrFormatsAskForNoHlsFix() throws Exception {
        VideoInfo info = fullHdInfo();
        assertTrue(info.isSabrFormats());
        assertTrue(info.isExtendedHlsFormatsBroken());
        assertTrue(MediaServiceData.instance().isFormatEnabled(MediaServiceData.FORMATS_EXTENDED_HLS));

        FetchStages.open(VIDEO_ID);

        try {
            applyFixesIfNeeded(info);
        } finally {
            FetchStages.close();
        }

        assertNull(info.getHlsManifestUrl());

        for (Stage stage : FetchStages.take(VIDEO_ID)) {
            assertNotEquals("HLS fix", stage.name);
        }
    }

    private static void applyFixesIfNeeded(VideoInfo info) throws Exception {
        Method method = VideoInfoService.class.getDeclaredMethod("applyFixesIfNeeded", VideoInfo.class, String.class, String.class);
        method.setAccessible(true);
        method.invoke(VideoInfoService.instance(), info, VIDEO_ID, null);
    }

    /**
     * A video's (not a stream's) answer of SABR formats only, 1080p first, with its seek previews and without subtitles: nothing else
     * for the fixes to get
     */
    private static VideoInfo fullHdInfo() throws Exception {
        AdaptiveVideoFormat format = new AdaptiveVideoFormat();
        set(format, "mMimeType", "video/webm; codecs=\"vp9\"");
        set(format, "mQualityLabel", "1080p");
        set(format, "mIndex", "221-7064");
        VideoInfo info = new VideoInfo();
        set(info, "mVideoDetails", new VideoDetails());
        set(info, "mAdaptiveFormats", Collections.singletonList(format));
        set(info, "mStoryboardSpec", "https://i.ytimg.com/sb/" + VIDEO_ID + "/storyboard3_L$L/$N.jpg|48#27#100#10#10#0#default#rs$test");

        return info;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Class<?> type = target.getClass();

        while (true) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                type = type.getSuperclass();

                if (type == null) {
                    throw e;
                }
            }
        }
    }
}
