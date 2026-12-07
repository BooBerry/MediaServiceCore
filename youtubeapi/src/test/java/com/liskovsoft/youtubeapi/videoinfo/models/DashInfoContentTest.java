package com.liskovsoft.youtubeapi.videoinfo.models;

import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A live segment's headers, as their patterns matched them (see VideoInfoServiceBase#getCumulativeDashInfo): a field a segment doesn't
 * have, or an empty number, is -1, not a NumberFormatException that fails the fetch (RFH1606Q #28). Its durations are then 0 or less, and
 * the dash info is asked again (see DashInfoBase#getStartSegmentNum, VideoInfo#sync).
 */
public class DashInfoContentTest {
    /**
     * None of the patterns matched (another segment's headers)
     */
    @Test
    public void aSegmentWithoutItsFieldsFailsNothing() throws Exception {
        DashInfoContent info = content(null, null, null);

        assertTrue(info.getSegmentDurationUs() <= 0);
        assertEquals(-1, info.getStartSegmentNum());
        info.getStartSegmentTimeUs(); // doesn't throw
    }

    /**
     * Each pattern takes "(\d*)": a header of no digits matches as ""
     */
    @Test
    public void emptyNumbersFailNothing() throws Exception {
        DashInfoContent info = content("", "", "");

        assertTrue(info.getSegmentDurationUs() <= 0);
        assertEquals(-1, info.getStartSegmentNum());
    }

    /**
     * The head's number given, its time not: no duration
     */
    @Test
    public void aSegmentWithoutItsStreamDurationHasNone() throws Exception {
        DashInfoContent info = content("309188", "1664281048614296", "");

        assertTrue(info.getSegmentDurationUs() <= 0);
        assertEquals(-1, info.getStartSegmentNum());
    }

    /**
     * Digits alone, too many for a long
     */
    @Test
    public void aNumberOutOfRangeFailsNothing() throws Exception {
        DashInfoContent info = content("309188", "99999999999999999999", "99999999999999999999");

        assertTrue(info.getSegmentDurationUs() <= 0);
        assertEquals(-1, info.getStartSegmentNum());
    }

    /**
     * As the converter sets them (see RegExp)
     */
    private static DashInfoContent content(String lastSegmentNum, String lastSegmentTimeUs, String streamDurationUs) throws Exception {
        DashInfoContent info = new DashInfoContent();
        set(info, "mLastSegmentNumStr", lastSegmentNum);
        set(info, "mLastSegmentTimeUs", lastSegmentTimeUs);
        set(info, "mStreamDurationUs", streamDurationUs);

        return info;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
