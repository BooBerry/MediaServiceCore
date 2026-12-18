package com.liskovsoft.youtubeapi.videoinfo.models;

import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;
import com.liskovsoft.googlecommon.common.models.items.Thumbnail;

import java.util.List;

public class VideoDetails {
    @JsonPath("$.lengthSeconds")
    private String mLengthSeconds;
    @JsonPath("$.title")
    private String mTitle;
    @JsonPath("$.channelId")
    private String mChannelId;
    @JsonPath("$.videoId")
    private String mVideoId;
    @JsonPath("$.shortDescription")
    private String mShortDescription;
    @JsonPath("$.viewCount")
    private String mViewCount;
    @JsonPath("$.author")
    private String mAuthor;
    @JsonPath("$.isLive")
    private boolean mIsLive;
    @JsonPath("$.isLiveContent")
    private boolean mIsLiveContent;
    @JsonPath("$.isOwnerViewing")
    private boolean mIsOwnerViewing;
    @JsonPath("$.thumbnail.thumbnails[*]")
    private List<Thumbnail> mThumbnails;
    @JsonPath("$.isLowLatencyLiveStream")
    private boolean mIsLowLatencyLiveStream;
    /**
     * Of a live stream. Null when the answer doesn't say (e.g. a video's).
     */
    @JsonPath("$.isLiveDvrEnabled")
    private Boolean mIsLiveDvrEnabled;
    /**
     * Of a live stream, e.g. MDE_STREAM_OPTIMIZATIONS_RENDERER_LATENCY_NORMAL, _LOW or _ULTRA_LOW. Null when the answer doesn't say
     * (e.g. a video's).
     */
    @JsonPath("$.latencyClass")
    private String mLatencyClass;

    public String getLengthSeconds() {
        return mLengthSeconds;
    }

    public String getTitle() {
        return mTitle;
    }

    public String getChannelId() {
        return mChannelId;
    }

    public String getVideoId() {
        return mVideoId;
    }

    public String getShortDescription() {
        return mShortDescription;
    }

    public String getViewCount() {
        return mViewCount;
    }

    public String getAuthor() {
        return mAuthor;
    }

    /**
     * Live content != live translation
     */
    public boolean isLiveContent() {
        return mIsLiveContent;
    }

    /**
     * Live translation
     */
    public boolean isLive() {
        return mIsLive;
    }

    /**
     * Personal videos
     */
    public boolean isOwnerViewing() {
        return mIsOwnerViewing;
    }

    public List<Thumbnail> getThumbnails() {
        return mThumbnails;
    }

    public boolean isLowLatencyLiveStream() {
        return mIsLowLatencyLiveStream;
    }

    /**
     * A live stream with its DVR turned off (YouTube's "Station" is one): YouTube plays it at one position only, behind its head, and
     * answers a request for any other time with that one, so it can't be rewound (see MediaItemFormatInfo#isLiveDvrDisabled). Only
     * when the answer says so: one that doesn't say is taken for a stream that can be.
     */
    public boolean isLiveDvrDisabled() {
        return mIsLive && Boolean.FALSE.equals(mIsLiveDvrEnabled);
    }

    /**
     * How close to its head a live stream is made to be played, as the answer has it (see MediaItemFormatInfo#getLiveLatencyClass).
     * Null when it doesn't say.
     */
    public String getLatencyClass() {
        return mLatencyClass;
    }
}
