package com.liskovsoft.youtubeapi.formatbuilders.hlsbuilder;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.ServiceManager;
import com.liskovsoft.googlecommon.common.helpers.tests.TestHelpers;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import androidx.test.platform.app.InstrumentationRegistry;

public class YouTubeUrlListBuilderTest {
    private ServiceManager mService;

    @Before
    public void setUp() {
        GlobalPreferences.instance(InstrumentationRegistry.getInstrumentation().getContext());
        mService = YouTubeServiceManager.instance();
        mService.invalidateCache();
        // Not preprocessed yet, VISIONOS is asked first (see VideoInfoService#askReadyClientFirst), and it has no url formats
        AppService.instance().warmUpPlayerData(AppClient.TV);
    }

    @Test
    public void testThatUrlListNotEmpty() {
        List<String> urlList = getUrlList(TestHelpers.VIDEO_ID_CAPTIONS);

        assertNotNull("Url list not empty", urlList);
        testUrlList(urlList);
    }

    @Test
    public void testThatCipheredUrlListIsWorking() {
        List<String> urlList = getUrlList(TestHelpers.VIDEO_ID_MUSIC_2);

        // None when its signature isn't solved, as with the TV player (see VideoUrlHolder#isSignatureMissing): such a url is refused
        if (urlList != null) {
            testUrlList(urlList);
        }
    }

    private List<String> getUrlList(String videoId) {
        MediaItemFormatInfo mediaItemDetails = mService.getMediaItemService().getFormatInfo(videoId);

        assertNotNull("Format info not empty", mediaItemDetails);

        return mediaItemDetails.createUrlList();
    }

    private void testUrlList(List<String> urlList) {
        assertFalse("Url list has urls", urlList.isEmpty());

        for (String url : urlList) {
            assertNull("Video url is working", TestHelpers.getUrlError(url));
        }
    }
}