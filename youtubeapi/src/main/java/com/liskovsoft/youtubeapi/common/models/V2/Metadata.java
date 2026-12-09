package com.liskovsoft.youtubeapi.common.models.V2;

import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;
import com.liskovsoft.googlecommon.common.models.V2.TextItem;
import com.liskovsoft.sharedutils.helpers.Helpers;

import java.util.List;

public class Metadata {
    @JsonPath("$.title")
    private TextItem mTitle;
    @JsonPath("$.lines[0].lineRenderer.items[*].lineItemRenderer.text")
    private List<TextItem> mViewsAndDateText1;
    @JsonPath("$.lines[1].lineRenderer.items[*].lineItemRenderer.text")
    private List<TextItem> mViewsAndDateText2;
    @JsonPath("$.lines[*].lineRenderer.items[0].lineItemRenderer.badge.metadataBadgeRenderer.style")
    private List<String> mBadgeStyles;
    @JsonPath("$.lines[*].lineRenderer.items[0].lineItemRenderer.badge.metadataBadgeRenderer.label")
    private List<String> mBadgeLabels;
    /**
     * Of every item, not only the first: the members' badge may follow another (e.g. "New")
     */
    @JsonPath("$.lines[*].lineRenderer.items[*].lineItemRenderer.badge.metadataBadgeRenderer")
    private List<MetadataBadge> mBadges;

    public String getTitle() {
        return mTitle != null ? Helpers.toString(mTitle.getText()) : null;
    }

    public String getUserName() {
        return null; // no user name, just generic lines
    }

    public CharSequence getViewCountText() {
        return YouTubeHelper.createInfo(getViewCountText1(), getViewCountText2());
    }

    public String getPublishedTime() {
        return null; // should be null (views and dates is combined)
    }

    public List<String> getBadgeStyles() {
        return mBadgeStyles;
    }

    public List<String> getBadgeLabels() {
        return mBadgeLabels;
    }

    /**
     * See MediaItem#getMembersLabel
     */
    public String getMembersLabel() {
        return MetadataBadge.findMembersLabel(mBadges);
    }

    /**
     * See MediaItem#getDescBadges
     */
    public List<String> getDescBadges() {
        return MetadataBadge.findSimpleLabels(mBadges);
    }

    private CharSequence getViewCountText1() {
        return mViewsAndDateText1 != null ? ServiceHelper.combineItems(" ", mViewsAndDateText1.toArray(new Object[0])) : null;
    }

    private CharSequence getViewCountText2() {
        return mViewsAndDateText2 != null ? ServiceHelper.combineItems(" ", mViewsAndDateText2.toArray(new Object[0])) : null;
    }
}
