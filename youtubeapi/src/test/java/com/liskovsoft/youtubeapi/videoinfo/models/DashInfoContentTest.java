package com.liskovsoft.youtubeapi.videoinfo.models;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The head a live stream's newest segment tells (see LiveHeadProbe#getSegment): its number from YouTube's text, its time from the mp4's
 * own boxes. One that doesn't tell is no head, not an exception that fails the fetch (RFH1606Q #28): its durations are 0 or less, and
 * the dash info is asked again (see DashInfoBase#getStartSegmentNum, VideoInfo#sync).
 */
public class DashInfoContentTest {
    /**
     * As a 24/7 stream's segment had them (d8Oc90QevaI, 2027-01-02), 301 days after it began. Its headers gave 26023810600 ms for the
     * next segment, 2 s after this one.
     */
    private static final String TEXT = "Sequence-Number: 13011853\r\nIngestion-Walltime-Us: 1798855904999965\r\n"
            + "Ingestion-Uncertainty-Us: 78\r\nTarget-Duration-Us: 2000000\r\nStreamable: T\r\n";
    private static final long TIME = 1_147_649_958_912L;
    private static final int TIME_UNITS = 44_100;
    private static final long TIME_MS = 26_023_808_592L;

    @Test
    public void aSegmentTellsTheHead() {
        DashInfoContent info = new DashInfoContent(segment(trackHeader(0, TIME_UNITS), TEXT, segmentTime(1, TIME)));

        assertEquals(13_011_853, info.getLastSegmentNum());
        assertEquals(TIME_MS, info.getStreamDurationMs());
        assertEquals(1_798_855_904_999L, info.getLastSegmentTimeMs());
        // 2 s each, and the rewind starts a day before (see DashInfoBase)
        assertEquals(2_000_000, info.getSegmentDurationUs(), 1_000d);
        assertEquals(13_011_853 - 43_200, info.getStartSegmentNum(), 50d);
        assertEquals((TIME_MS - 86_400_000) * 1_000, info.getStartSegmentTimeUs(), 2_000_000d);
    }

    /**
     * Both boxes have a short and a long version: the short segment time of a stream that began not long ago, the long track header
     */
    @Test
    public void bothVersionsOfTheBoxesAreRead() {
        DashInfoContent info = new DashInfoContent(segment(trackHeader(1, 90_000), TEXT, segmentTime(0, 4_000_000_000L)));

        assertEquals(44_444_444, info.getStreamDurationMs());
    }

    @Test
    public void anAnswerThatIsntASegmentFailsNothing() {
        assertNoHead(new DashInfoContent(new byte[0]));
        assertNoHead(new DashInfoContent("<html>Sorry</html>".getBytes(StandardCharsets.ISO_8859_1)));
    }

    /**
     * Each of the three it's told by, left out
     */
    @Test
    public void aSegmentWithoutOneOfItsFieldsFailsNothing() {
        assertNoHead(new DashInfoContent(segment(trackHeader(0, TIME_UNITS), "Streamable: T\r\n", segmentTime(1, TIME))));
        assertNoHead(new DashInfoContent(segment(new byte[0], TEXT, segmentTime(1, TIME))));
        assertNoHead(new DashInfoContent(segment(trackHeader(0, TIME_UNITS), TEXT, new byte[0])));
    }

    @Test
    public void numbersThatCantBeReadFailNothing() {
        // No digits, and too many
        assertNoHead(new DashInfoContent(segment(trackHeader(0, TIME_UNITS),
                "Sequence-Number: \r\nIngestion-Walltime-Us: \r\n", segmentTime(1, TIME))));
        assertNoHead(new DashInfoContent(segment(trackHeader(0, TIME_UNITS),
                "Sequence-Number: 99999999999999999999\r\nIngestion-Walltime-Us: 99999999999999999999\r\n", segmentTime(1, TIME))));
        // No units in a second, which the time is divided by, and a time past a long's
        assertNoHead(new DashInfoContent(segment(trackHeader(0, 0), TEXT, segmentTime(1, TIME))));
        assertNoHead(new DashInfoContent(segment(trackHeader(0, TIME_UNITS), TEXT, segmentTime(1, -1))));
    }

    /**
     * The connection ended in the middle of it
     */
    @Test
    public void aSegmentCutAnywhereFailsNothing() {
        byte[] whole = segment(trackHeader(0, TIME_UNITS), TEXT, segmentTime(1, TIME));

        for (int length = 0; length < whole.length; length++) {
            assertNoHead(new DashInfoContent(Arrays.copyOf(whole, length)));
        }
    }

    private static void assertNoHead(DashInfoContent info) {
        assertTrue("duration " + info.getSegmentDurationUs(), info.getSegmentDurationUs() <= 0);
        assertEquals(-1, info.getStartSegmentNum());
        info.getStartSegmentTimeUs(); // doesn't throw
    }

    /**
     * In the order of YouTube's: the init part, its text, the segment's own boxes
     */
    private static byte[] segment(byte[] trackHeader, String text, byte[] segmentTime) {
        ByteArrayOutputStream segment = new ByteArrayOutputStream();

        for (byte[] part : new byte[][] {trackHeader, text.getBytes(StandardCharsets.ISO_8859_1), segmentTime}) {
            segment.write(part, 0, part.length);
        }

        return segment.toByteArray();
    }

    /**
     * An mdhd box: the times the track was made and changed, its units in a second, its duration and language
     */
    private static byte[] trackHeader(int version, int unitsInSecond) {
        int timeSize = version == 1 ? 8 : 4;
        ByteBuffer box = box("mdhd", version, 3 * timeSize + 8);
        box.position(box.position() + 2 * timeSize);
        box.putInt(unitsInSecond);

        return box.array();
    }

    private static byte[] segmentTime(int version, long time) {
        ByteBuffer box = box("tfdt", version, version == 1 ? 8 : 4);

        if (version == 1) {
            box.putLong(time);
        } else {
            box.putInt((int) time);
        }

        return box.array();
    }

    /**
     * Its size, its name, its version and 3 bytes of flags
     */
    private static ByteBuffer box(String name, int version, int contentSize) {
        ByteBuffer box = ByteBuffer.allocate(12 + contentSize);
        box.putInt(box.capacity());
        box.put(name.getBytes(StandardCharsets.ISO_8859_1));
        box.putInt(version << 24);

        return box;
    }
}
