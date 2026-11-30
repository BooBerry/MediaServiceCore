package com.liskovsoft.youtubeapi.videoinfo.V2;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A live stream whose head the dash info didn't tell is played from the iOS client's HLS (see VideoInfoService#applyLiveStartFix):
 * F9X2KJM4 #1-#3 switched the client twice for it, each next one's formats refused the same way
 */
public class LiveStartFixTest {
    @Test
    public void aLiveStreamWithNoStartTimeAndNoManifestNeedsIt() {
        assertTrue(VideoInfoService.isLiveStartFixNeeded(true, false, 0, false, false, true));
    }

    @Test
    public void aLiveStreamWithAStartTimeOrAManifestDoesnt() {
        assertFalse(VideoInfoService.isLiveStartFixNeeded(true, false, 1_795_000_000_000L, false, false, true));
        assertFalse(VideoInfoService.isLiveStartFixNeeded(true, false, 0, true, false, true));
        assertFalse(VideoInfoService.isLiveStartFixNeeded(true, false, 0, false, true, true));
    }

    @Test
    public void aVideoAnUnplayableOneOrOneWithNoFormatsDoesnt() {
        assertFalse(VideoInfoService.isLiveStartFixNeeded(false, false, 0, false, false, true));
        assertFalse(VideoInfoService.isLiveStartFixNeeded(true, true, 0, false, false, true));
        // Not started yet: nothing to play, the app waits for it (see VideoLoaderController#isUpcoming)
        assertFalse(VideoInfoService.isLiveStartFixNeeded(true, false, 0, false, false, false));
    }
}
