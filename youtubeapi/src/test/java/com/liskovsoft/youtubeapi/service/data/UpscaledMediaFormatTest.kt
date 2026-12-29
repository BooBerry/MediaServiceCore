package com.liskovsoft.youtubeapi.service.data

import com.google.gson.Gson
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat
import com.liskovsoft.youtubeapi.formatbuilders.mpdbuilder.YouTubeMPDBuilder
import com.liskovsoft.youtubeapi.innertube.impl.MediaFormatImpl
import com.liskovsoft.youtubeapi.innertube.models.StreamingFormat
import com.liskovsoft.youtubeapi.videoinfo.models.formats.AdaptiveVideoFormat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val XTAGS_SR = "CgcKAnNyEgEx"
private const val XTAGS_DRC = "CggKA2RyYxIBMQ"
private const val URL = "https://rr1---sn-test.googlevideo.com/videoplayback?itag=248"

/**
 * A format upscaled by YouTube's servers (tF-P51YXjlU's 1080p, itag 248) is told by its xtags: the answer's, or its URL's
 */
@RunWith(RobolectricTestRunner::class)
class UpscaledMediaFormatTest {
    @Test
    fun byTheAnswersXtags() {
        assertIsSr(true, XTAGS_SR, null)
        assertIsSr(true, XTAGS_SR, URL)
        assertIsSr(false, XTAGS_DRC, null)
        assertIsSr(false, null, null)
    }

    @Test
    fun byTheUrlsXtags() {
        assertIsSr(true, null, "$URL&xtags=sr%3D1")
        assertIsSr(true, null, "$URL&xtags=acont%3Doriginal%3Asr%3D1&n=abc")
        assertIsSr(false, null, "$URL&xtags=drc%3D1")
        assertIsSr(false, null, URL)
    }

    /**
     * As the voice boost and DRC copies: the id of a manifest tells it from the real one of the itag
     */
    @Test
    fun theManifestMarksItInTheId() {
        assertEquals("248-sr", getRepresentationId(mediaFormat(XTAGS_SR, URL)))
        assertEquals("248", getRepresentationId(mediaFormat(null, URL)))
    }

    /**
     * Of both players' formats
     */
    private fun assertIsSr(expected: Boolean, xtags: String?, url: String?) {
        assertEquals(expected, mediaFormat(xtags, url).isSr)

        val json = Gson().toJson(mapOf("itag" to 248, "xtags" to xtags, "url" to url).filterValues { it != null })
        assertEquals(expected, MediaFormatImpl(Gson().fromJson(json, StreamingFormat::class.java)).isSr())
    }

    private fun mediaFormat(xtags: String?, url: String?): MediaFormat {
        val format = AdaptiveVideoFormat()
        format.setITag(248)
        format.xtags = xtags
        format.url = url

        return YouTubeMediaFormat.from(format)
    }

    private fun getRepresentationId(format: MediaFormat): String {
        val method = YouTubeMPDBuilder::class.java.getDeclaredMethod("createRepresentationId", MediaFormat::class.java)
        method.isAccessible = true

        return method.invoke(null, format) as String
    }
}
