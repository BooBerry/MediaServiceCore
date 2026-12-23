package com.liskovsoft.youtubeapi.formatbuilders.storyboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItemStoryboard;
import com.liskovsoft.youtubeapi.service.data.YouTubeMediaItemStoryboard;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLog;

@RunWith(RobolectricTestRunner.class)
public class YouTubeStoryParserTest {
    private static final String REGULAR_VIDEO_SB = "https://i.ytimg.com/sb/Pk2oW4SDDxY/storyboard3_L$L/$N.jpg|48#27#100#10#10#0#default#vpw4l5h3xmm2AkCT6nMZbvFIyJw|80#45#90#10#10#2000#M$M#hCWDvBSbgeV52mPYmOHjgdLFI1o|160#90#90#5#5#2000#M$M#ys1MKEnwYXA1QAcFiugAA_cZ81Q";
    private static final String LARGE_VIDEO_SB = "https://i.ytimg.com/sb/9Umm2MAKsMc/storyboard3_L$L/$N.jpg?sqp=abc|48#27#100#10#10#0#default#rs$sig0|80#45#355#10#10#10000#M$M#rs$sig1|160#90#355#5#5#10000#M$M#rs$sig2|320#180#355#3#3#10000#M$M#rs$sig3";
    private static final String SHORTS_SB = "https://i.ytimg.com/sb/a_cx43WeYM8/storyboard3_L$L/$N.jpg?sqp=abc|48#27#100#10#10#0#default#rs$sig0|25#45#83#10#10#1000#M$M#rs$sig1|50#90#83#5#5#1000#M$M#rs$sig2";
    private static final String LIVE_VIDEO_SB = "https://i.ytimg.com/sb/CFsd4UxzpLo/storyboard_live_90_3x3_b1/M$M.jpg?rs=AOn4CLAa9egpicnNt15TtgKW270vNRy5Bw#159#90#3#3";

    @Before
    public void setUp() {
        // fix issue: No password supplied for PKCS#12 KeyStore
        // https://github.com/robolectric/robolectric/issues/5115
        System.setProperty("javax.net.ssl.trustStoreType", "JKS");

        ShadowLog.stream = System.out; // catch Log class output
    }

    @Test
    public void testRegularVideoSB() {
        YouTubeStoryParser.Storyboard storyboard = YouTubeStoryParser.from(REGULAR_VIDEO_SB).extractStory();

        assertNotNull("Has group size", storyboard.getGroupSize());
        assertTrue("Has group duration", storyboard.getGroupDurationMS() > 0);
    }

    @Test
    public void testLargestLevelIsUsed() {
        YouTubeStoryParser.Storyboard storyboard = YouTubeStoryParser.from(LARGE_VIDEO_SB).extractStory();

        assertLevel(storyboard, 320, 180, 3);
        assertEquals("9 frames of 10 sec", 90_000, storyboard.getGroupDurationMS());
        assertEquals("https://i.ytimg.com/sb/9Umm2MAKsMc/storyboard3_L3/M7.jpg?sqp=abc&sigh=rs$sig3", storyboard.getGroupUrl(7));
    }

    @Test
    public void testNoLargestLevel() {
        YouTubeStoryParser.Storyboard storyboard = YouTubeStoryParser.from(REGULAR_VIDEO_SB).extractStory();

        assertLevel(storyboard, 160, 90, 5);
        assertEquals("25 frames of 2 sec", 50_000, storyboard.getGroupDurationMS());
        assertEquals("https://i.ytimg.com/sb/Pk2oW4SDDxY/storyboard3_L2/M7.jpg?sigh=ys1MKEnwYXA1QAcFiugAA_cZ81Q", storyboard.getGroupUrl(7));
    }

    @Test
    public void testShortsSB() {
        YouTubeStoryParser.Storyboard storyboard = YouTubeStoryParser.from(SHORTS_SB).extractStory();

        assertLevel(storyboard, 50, 90, 5);
        assertEquals("25 frames of 1 sec", 25_000, storyboard.getGroupDurationMS());
    }

    @Test
    public void testLiveVideoSB() {
        YouTubeStoryParser storyParser = YouTubeStoryParser.from(LIVE_VIDEO_SB);
        storyParser.setSegmentDurationUs(1_000_000);
        YouTubeStoryParser.Storyboard storyboard = storyParser.extractStory();

        assertNotNull("Has group size", storyboard.getGroupSize());
        assertTrue("Has group duration", storyboard.getGroupDurationMS() > 0);
        assertLevel(storyboard, 159, 90, 3);
        assertEquals("9 frames of 1 sec", 9_000, storyboard.getGroupDurationMS());
    }

    /**
     * The sheets of a stream older than what's played of it are numbered from its beginning, 9 segments each: the start segment's number
     * was added to the sheet's, and every sheet answered 404
     */
    @Test
    public void testLiveVideoStartedLongAgo() {
        YouTubeStoryParser storyParser = YouTubeStoryParser.from(LIVE_VIDEO_SB);
        storyParser.setSegmentDurationUs(4_996_650);
        storyParser.setStartSegmentNum(4_907_082);
        MediaItemStoryboard storyboard = YouTubeMediaItemStoryboard.from(storyParser.extractStory());

        assertEquals(4_907_082, storyboard.getGroupSize().getStartNum());
        assertEquals("Not rounded: 17 thousand a day", 4_996_650, storyboard.getGroupSize().getDurationEachUs());
        assertEquals(4_996, storyboard.getGroupSize().getDurationEachMS());
        assertEquals("https://i.ytimg.com/sb/CFsd4UxzpLo/storyboard_live_90_3x3_b1/M547133.jpg?rs=AOn4CLAa9egpicnNt15TtgKW270vNRy5Bw",
                storyboard.getGroupUrl(547_133));
    }

    private static void assertLevel(YouTubeStoryParser.Storyboard storyboard, int width, int height, int columns) {
        YouTubeStoryParser.Size size = storyboard.getGroupSize();

        assertEquals("Width of a frame", width, size.getWidth());
        assertEquals("Height of a frame", height, size.getHeight());
        assertEquals("Columns of a sheet", columns, size.getColCount());
        assertEquals("Rows of a sheet", columns, size.getRowCount());
    }
}
