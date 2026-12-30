package com.liskovsoft.youtubeapi.next.v2.gen

/**
 * YouTube's /oembed answer for a video
 * @property author_name the name of the channel that uploaded it: of a collaboration the uploader's alone
 */
internal data class UnlocalizedTitleResult(
    val title: String?,
    val author_name: String?
)
