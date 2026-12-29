package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Each client asked for a video has a playback nonce of its own (see VideoInfoService#firstInfoWith), and the history goes with the
 * nonce of the request that gave what's played (see TrackingService#updateWatchTime).
 */
@RunWith(RobolectricTestRunner.class)
public class PlaybackNonceTest {
    @After
    public void tearDown() {
        AppService.instance().setClientPlaybackNonce(null);
    }

    /**
     * The first round's answer is played by the second (see VideoInfoService#firstPlayable), after other clients were asked: the
     * playback's nonce is the one its request went with, not the last client's
     */
    @Test
    public void anAnswerPlayedLaterHasItsOwnNonce() {
        AppService appService = AppService.instance();
        VideoInfo first = new VideoInfo();
        VideoInfo second = new VideoInfo();

        appService.setClientPlaybackNonce("first");
        VideoInfoService.keepPlaybackNonce(first);

        // The next client's request: its own
        appService.resetClientPlaybackNonce();
        assertNull(appService.peekClientPlaybackNonce());
        appService.setClientPlaybackNonce("second");
        VideoInfoService.keepPlaybackNonce(second);

        VideoInfoService.usePlaybackNonceOf(first);

        assertEquals("first", appService.peekClientPlaybackNonce());
        assertEquals("second", second.getPlaybackNonce());
    }

    /**
     * A client that gave no answer has nothing to keep one with
     */
    @Test
    public void noAnswerKeepsNone() {
        AppService.instance().setClientPlaybackNonce("kept");

        VideoInfoService.keepPlaybackNonce(null);

        assertEquals("kept", AppService.instance().peekClientPlaybackNonce());
    }
}
