package com.liskovsoft.mediaserviceinterfaces.data;

import java.util.List;

/**
 * The header of a channel's page, as YouTube has it (see MediaGroup#getChannelHeader). Each part null when the page has none.
 */
public interface ChannelHeader {
    /**
     * The channel's name
     */
    String getTitle();
    /**
     * The channel's own avatar (not the image of a video it was opened from)
     */
    String getAvatarUrl();
    /**
     * The line under its name, e.g. <b>"@handle • 8.66K subscribers"</b> (just the handle when it hides its count)
     */
    String getSubtitle();
    /**
     * Its description as YouTube shortens it, <b>" ...more"</b> at the end
     */
    String getDescription();
    /**
     * The title of the panel of the whole description, e.g. <b>"Description"</b>
     */
    String getDescriptionTitle();
    /**
     * The whole description. Without its panel, the shortened one without its <b>" ...more"</b>
     */
    String getFullDescription();
    /**
     * Its info under the whole description, e.g. <b>"Australia"</b>, <b>"Joined Jun 24, 2019"</b>, <b>"8.66K subscribers"</b>,
     * <b>"230 videos"</b>, <b>"15,598,367 views"</b>
     */
    List<String> getInfo();
}
