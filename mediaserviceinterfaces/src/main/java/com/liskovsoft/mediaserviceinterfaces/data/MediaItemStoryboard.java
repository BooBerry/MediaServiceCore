package com.liskovsoft.mediaserviceinterfaces.data;

public interface MediaItemStoryboard {
    int getGroupDurationMS();
    Size getGroupSize();
    /**
     * @param imgNum of the sheet with the storyboard's frames from imgNum x (rows x columns) on
     */
    String getGroupUrl(int imgNum);
    interface Size {
        int getDurationEachMS();
        /**
         * As getDurationEachMS, not rounded: a live stream has a frame for each of its segments, e.g. of 4.9967 s, 17 thousand a day
         */
        long getDurationEachUs();
        /**
         * The number of the frame at position 0. Not 0 for a live stream that began before that position: its frames are counted from
         * its beginning.
         */
        int getStartNum();
        int getWidth();
        int getHeight();
        int getRowCount();
        int getColCount();
    }
}
