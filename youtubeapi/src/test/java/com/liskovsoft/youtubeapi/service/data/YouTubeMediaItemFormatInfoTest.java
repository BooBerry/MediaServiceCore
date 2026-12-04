package com.liskovsoft.youtubeapi.service.data;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * How long a stream URL works, as the server says: its expire time less when it was made, both its own clock's
 */
public class YouTubeMediaItemFormatInfoTest {
    private static final String SABR_URL = "https://rr1---sn-4gxb5u-qo3l.googlevideo.com/videoplayback?expire=1762756396"
            + "&ei=zDIRadm8Of7Q6dsPp-unGQ&source=youtube&requiressl=yes&met=1762734796%2C&mh=iw&mm=31%2C29";

    /**
     * DPR56WAW #2: a live stream's formats of 19m48s before were reused, and its start took 26.8 s. Not a video's.
     */
    @Test
    public void aLiveStreamsFormatsAreReusedForAFewMinutes() {
        long now = System.currentTimeMillis();

        assertFalse(YouTubeMediaItemFormatInfo.isLiveCacheStale(true, now - 60_000));
        assertTrue(YouTubeMediaItemFormatInfo.isLiveCacheStale(true, now - YouTubeMediaItemFormatInfo.LIVE_CACHE_MS));
        assertTrue(YouTubeMediaItemFormatInfo.isLiveCacheStale(true, now - (19 * 60 + 48) * 1_000));
        assertFalse(YouTubeMediaItemFormatInfo.isLiveCacheStale(false, now - (19 * 60 + 48) * 1_000));
    }

    @Test
    public void aStreamUrlSaysHowLongItWorks() {
        assertEquals(6 * 60 * 60 * 1_000, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs(SABR_URL));
    }

    /**
     * A manifest's has them in its path
     */
    @Test
    public void aManifestsPathSaysItToo() {
        String url = "https://manifest.googlevideo.com/api/manifest/dash/expire/1762756396/ei/zDIRadm8/met/1762753696,/sparams/expire";

        assertEquals(45 * 60 * 1_000, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs(url));
    }

    @Test
    public void withoutWhenItWasMadeItsUnknown() {
        assertEquals(-1, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs("https://x.googlevideo.com/videoplayback?expire=1762756396"));
        assertEquals(-1, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs("https://x.googlevideo.com/videoplayback?met=1762734796"));
        assertEquals(-1, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs(null));
    }

    /**
     * Not a parameter that only ends like one, nor an expire time before it was made
     */
    @Test
    public void onlyItsOwnParametersCount() {
        assertEquals(-1, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs(
                "https://x.googlevideo.com/videoplayback?noexpire=1762756396&met=1762734796"));
        assertEquals(-1, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs(
                "https://x.googlevideo.com/videoplayback?expire=1762734796&met=1762756396"));
        assertEquals(-1, YouTubeMediaItemFormatInfo.getStreamsLifetimeMs(
                "https://x.googlevideo.com/videoplayback?expire=99999999999999999999999&met=1762734796"));
    }
}
