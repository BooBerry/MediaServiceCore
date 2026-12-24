package com.liskovsoft.youtubeapi.formatbuilders.utils

import com.liskovsoft.youtubeapi.common.helpers.ProtoReader
import okio.ByteString.Companion.decodeBase64

private const val FIELD_PAIR = 1
private const val FIELD_KEY = 1
private const val FIELD_VALUE = 2
private const val KEY_SR = "sr"

/**
 * A format's xtags: the key/value pairs that tell the copies of an itag apart, e.g. sr=1 (upscaled by YouTube's servers from a lower
 * resolution, "super resolution"), drc=1, vb=1, lang=en-US, acont=original. A format may have several.
 */
internal object XTags {
    /**
     * @param xtags the format's in the player answer (see #fromAnswer)
     * @param urlXtags the ones of its stream's URL (see #fromUrl)
     */
    @JvmStatic
    fun isSr(xtags: String?, urlXtags: String?): Boolean {
        return fromAnswer(xtags)[KEY_SR] == "1" || fromUrl(urlXtags)[KEY_SR] == "1"
    }

    /**
     * The player answer has them as a protobuf in base64, e.g. "CgcKAnNyEgEx" is sr=1. None when it can't be read.
     */
    fun fromAnswer(xtags: String?): Map<String, String> {
        val reader = xtags?.decodeBase64()?.let { ProtoReader(it.toByteArray()) } ?: return emptyMap()

        return generateSequence { reader.readMessage(FIELD_PAIR) }
            .mapNotNull { pair ->
                val key = pair.readString(FIELD_KEY)
                val value = pair.readString(FIELD_VALUE)
                if (key != null && value != null) key to value else null
            }
            .toMap()
    }

    /**
     * A stream's URL has them as text, e.g. "acont=dubbed:lang=ar"
     */
    fun fromUrl(xtags: String?): Map<String, String> {
        return xtags.orEmpty().split(":")
            .filter { it.contains("=") }
            .associate { it.substringBefore("=") to it.substringAfter("=") }
    }
}
