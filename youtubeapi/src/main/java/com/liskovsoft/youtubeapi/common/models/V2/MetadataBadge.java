package com.liskovsoft.youtubeapi.common.models.V2;

import androidx.annotation.Nullable;

import com.liskovsoft.googlecommon.common.converters.jsonpath.JsonPath;

import java.util.ArrayList;
import java.util.List;

/**
 * A badge of a card's line (metadataBadgeRenderer), e.g. "4K", "New" or "Members only"
 */
public class MetadataBadge {
    /**
     * Of a video only the channel's members watch, now or before everyone else: the label tells them apart ("Members only", "Members
     * first", translated), the style is the same and isn't translated
     */
    public static final String STYLE_MEMBERS = "BADGE_STYLE_TYPE_MEMBERS_ONLY";
    /**
     * A grey badge before the info, e.g. "4K", "New", "CC", "360°"
     */
    public static final String STYLE_SIMPLE = "BADGE_STYLE_TYPE_SIMPLE";

    @JsonPath("$.style")
    private String mStyle;

    @JsonPath("$.label")
    private String mLabel;

    public String getStyle() {
        return mStyle;
    }

    public String getLabel() {
        return mLabel;
    }

    /**
     * The label of the members' badge among them (see MediaItem#getMembersLabel): empty when it has none, null without the badge
     */
    @Nullable
    public static String findMembersLabel(@Nullable List<MetadataBadge> badges) {
        if (badges == null) {
            return null;
        }

        for (MetadataBadge badge : badges) {
            if (badge != null && STYLE_MEMBERS.equals(badge.mStyle)) {
                return badge.mLabel != null ? badge.mLabel : "";
            }
        }

        return null;
    }

    /**
     * The labels of the grey badges among them, in their order (see MediaItem#getDescBadges)
     */
    @Nullable
    public static List<String> findSimpleLabels(@Nullable List<MetadataBadge> badges) {
        if (badges == null) {
            return null;
        }

        List<String> result = new ArrayList<>();

        for (MetadataBadge badge : badges) {
            if (badge != null && STYLE_SIMPLE.equals(badge.mStyle) && badge.mLabel != null) {
                result.add(badge.mLabel);
            }
        }

        return result;
    }
}
