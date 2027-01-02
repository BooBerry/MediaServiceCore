package com.liskovsoft.youtubeapi.videoinfo;

import android.text.TextUtils;

import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.common.helpers.tests.TestHelpers;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

/**
 * NOTE: testing with Duktape (native libs)!!!
 */
public class VideoInfoApiUnsignedTest extends BaseVideoInfoApiTest {
    @Before
    public void setUp() throws Exception {
        initBase();
        RetrofitOkHttpHelper.setDisableCompression(true);
        RetrofitOkHttpHelper.getAuthHeaders().clear();
    }

    /**
     * Not played signed out, by any client: the app is told that it's the age, and why in words (signed in, it plays: see
     * VideoInfoApiSignedTest)
     */
    @Test
    public void testThatAgeRestrictedVideoIsToldAsOne() {
        for (AppClient client : new AppClient[] {AppClient.ANDROID_VR, AppClient.VISIONOS, AppClient.TV}) {
            VideoInfo videoInfo = getVideoInfo(client, TestHelpers.VIDEO_ID_AGE_RESTRICTED);

            Assert.assertNotNull(client + " answers", videoInfo);
            Assert.assertTrue(client + " doesn't play it", videoInfo.isUnplayable());
            Assert.assertTrue(client + " asks to sign in", videoInfo.isAgeRestricted());
            Assert.assertTrue(client + " says it's the age", videoInfo.isAgeGated());
            Assert.assertFalse(client + " says why", TextUtils.isEmpty(videoInfo.getPlayabilityStatus()));
        }
    }

    @Test
    public void testThatUnavailableVideoContainsRequiredFields() {
        testThatNonLiveVideoInfoContainsRequiredFields(getVideoInfo(TestHelpers.VIDEO_ID_UNAVAILABLE));
    }

    @Test
    public void testThatLiveVideoContainsSpecificFields() {
        testThatLiveVideoContainsSpecificFields(getVideoInfo(TestHelpers.VIDEO_ID_LIVE));
    }

    @Test
    public void testThatVideoWithCaptionsContainsRequiredFields() {
        testThatVideoWithCaptionsContainsRequiredFields(getVideoInfo(TestHelpers.VIDEO_ID_CAPTIONS));
    }

    @Test
    public void testSabrFormats() {
        VideoInfo videoInfo = getVideoInfo(AppClient.WEB, TestHelpers.VIDEO_ID_MUSIC_2);
        decipherFormats(videoInfo);
        Assert.assertNull("Sabr format exists", TestHelpers.getUrlError(videoInfo.getServerAbrStreamingUrl()));
    }
}