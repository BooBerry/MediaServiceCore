package com.liskovsoft.youtubeapi.common.models.impl

import com.liskovsoft.mediaserviceinterfaces.data.ChannelHeader
import com.liskovsoft.youtubeapi.browse.v2.gen.ChannelHeaderRenderer
import com.liskovsoft.youtubeapi.browse.v2.gen.getAvatarUrl
import com.liskovsoft.youtubeapi.browse.v2.gen.getDescription
import com.liskovsoft.youtubeapi.browse.v2.gen.getDescriptionTitle
import com.liskovsoft.youtubeapi.browse.v2.gen.getFullDescription
import com.liskovsoft.youtubeapi.browse.v2.gen.getInfo
import com.liskovsoft.youtubeapi.browse.v2.gen.getSubtitle
import com.liskovsoft.youtubeapi.browse.v2.gen.getTitle

/**
 * The header of a channel's TV page (see BrowseHelper.getChannelHeaderInfo)
 */
internal class ChannelHeaderImpl(private val header: ChannelHeaderRenderer): ChannelHeader {
    private val titleItem by lazy { header.getTitle() }
    private val avatarUrlItem by lazy { header.getAvatarUrl() }
    private val subtitleItem by lazy { header.getSubtitle() }
    private val descriptionItem by lazy { header.getDescription() }
    private val descriptionTitleItem by lazy { header.getDescriptionTitle() }
    private val fullDescriptionItem by lazy { header.getFullDescription() }
    private val infoItem by lazy { header.getInfo() }

    override fun getTitle(): String? = titleItem

    override fun getAvatarUrl(): String? = avatarUrlItem

    override fun getSubtitle(): String? = subtitleItem

    override fun getDescription(): String? = descriptionItem

    override fun getDescriptionTitle(): String? = descriptionTitleItem

    override fun getFullDescription(): String? = fullDescriptionItem

    override fun getInfo(): List<String>? = infoItem
}
