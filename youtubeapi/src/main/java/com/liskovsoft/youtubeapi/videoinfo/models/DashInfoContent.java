package com.liskovsoft.youtubeapi.videoinfo.models;

import com.liskovsoft.sharedutils.helpers.Helpers;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A live stream's head as its newest segment tells it: the mp4 a format URL gives without a segment number, its init part and the
 * segment in one. Asked when the headers don't tell (see LiveHeadProbe#getSegment).<br/>
 * YouTube's own text in it has the number, and no longer the stream's duration ("Stream-Duration-Us"), so that's the media time the
 * segment begins at: what the headers give as X-Head-Time-Millis, to the millisecond. The number × the segment's "Target-Duration-Us"
 * is 102 s off on a stream of 301 days.
 */
public class DashInfoContent extends DashInfoBase {
    private static final Charset ONE_BYTE_CHARS = Charset.forName("ISO-8859-1");
    /**
     * Sequence-Number: 13011853
     */
    private static final Pattern SEGMENT_NUM = Pattern.compile("Sequence-Number: (\\d+)");
    /**
     * Ingestion-Walltime-Us: 1798855904999965
     */
    private static final Pattern SEGMENT_TIME_US = Pattern.compile("Ingestion-Walltime-Us: (\\d+)");
    /**
     * The box of the track's time units in a second, in the init part
     */
    private static final String TRACK_HEADER_BOX = "mdhd";
    /**
     * The box of the time the segment begins at, in the track's units
     */
    private static final String SEGMENT_TIME_BOX = "tfdt";
    private final int mLastSegmentNum;
    private final long mLastSegmentTimeMs;
    private final long mStreamDurationMs;

    /**
     * Of a segment without its number or its time (another container, an answer that isn't a segment), the durations are 0 or less,
     * and the dash info is asked again, not synced (see VideoInfo#sync). A NumberFormatException failed the fetch, as the zero duration
     * did (RFH1606Q #28).
     */
    public DashInfoContent(byte[] segment) {
        String text = new String(segment, ONE_BYTE_CHARS);
        long segmentTimeUs = Helpers.parseLong(find(SEGMENT_TIME_US, text));

        mLastSegmentNum = Helpers.parseInt(find(SEGMENT_NUM, text));
        mLastSegmentTimeMs = segmentTimeUs >= 0 ? segmentTimeUs / 1_000 : -1;
        mStreamDurationMs = getSegmentStartMs(segment, text);
    }

    @Override
    protected int getLastSegmentNum() {
        return mLastSegmentNum;
    }

    @Override
    protected long getLastSegmentTimeMs() {
        return mLastSegmentTimeMs;
    }

    @Override
    protected long getStreamDurationMs() {
        return mStreamDurationMs;
    }

    private static String find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);

        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * @param text the segment's bytes, one char each: an index in it is the segment's
     * @return 0 when the segment doesn't tell: -1 over a number that's -1 too would be a duration (see DashInfoBase)
     */
    private static long getSegmentStartMs(byte[] segment, String text) {
        // Both begin with their version, which says how long their times are, and 3 bytes of flags. Before the time units are the times
        // the track was made and changed.
        long unitsInSecond = readNumber(segment, text, TRACK_HEADER_BOX, 2, false);
        long startUnits = readNumber(segment, text, SEGMENT_TIME_BOX, 0, true);

        if (unitsInSecond <= 0 || startUnits < 0) {
            return 0;
        }

        return startUnits / unitsInSecond * 1_000 + startUnits % unitsInSecond * 1_000 / unitsInSecond;
    }

    /**
     * @param skipTimes the times before the number: 8 bytes each in a box of version 1, else 4
     * @param isTime the number is a time too, else 4 bytes in both
     * @return -1 when the segment doesn't have the box whole
     */
    private static long readNumber(byte[] segment, String text, String box, int skipTimes, boolean isTime) {
        int boxIndex = text.indexOf(box);
        int versionIndex = boxIndex + box.length();

        if (boxIndex == -1 || versionIndex >= segment.length) {
            return -1;
        }

        int timeSize = segment[versionIndex] == 1 ? 8 : 4;
        int numberIndex = versionIndex + 4 + skipTimes * timeSize;
        boolean isLong = isTime && timeSize == 8;

        if (numberIndex + (isLong ? 8 : 4) > segment.length) {
            return -1;
        }

        ByteBuffer buffer = ByteBuffer.wrap(segment);

        return isLong ? buffer.getLong(numberIndex) : buffer.getInt(numberIndex) & 0xFFFFFFFFL;
    }
}
