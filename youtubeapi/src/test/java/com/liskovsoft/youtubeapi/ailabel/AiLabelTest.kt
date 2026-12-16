package com.liskovsoft.youtubeapi.ailabel

import com.google.gson.Gson
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResult
import com.liskovsoft.youtubeapi.next.v2.gen.isAiLabelled
import com.liskovsoft.youtubeapi.next.v2.impl.MediaItemMetadataImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * YouTube's "made with AI" label, from the parts read of the TV client's responses of 2026-12-15:
 * the /next of an opened video and the reel_item_watch of a card's (see AiLabelService)
 */
@RunWith(RobolectricTestRunner::class)
class AiLabelTest {
    /**
     * "I Asked AI To Make..." (PBs91FtQVVM): the notice opens the description at "How this was made"
     */
    @Test
    fun labelledVideoIsToldByWhereItsNoticeOpens() {
        val metadata = metadata(next(disclosure("AI", HOW_THIS_WAS_MADE_ENDPOINT),
            section("How this was made", "Made with AI", "Sounds or visuals were altered or fully generated.")))

        assertTrue(metadata.isAiLabelled)
        assertEquals("Made with AI", metadata.aiLabelNotice)
        assertEquals("How this was made\nMade with AI\nSounds or visuals were altered or fully generated.", metadata.howThisWasMade)
    }

    /**
     * The same video asked in German: the texts follow the language, the part of the description the notice opens doesn't
     */
    @Test
    fun labelIsToldInEveryLanguage() {
        val metadata = metadata(next(disclosure("KI", HOW_THIS_WAS_MADE_ENDPOINT), section("Wie wurde dieser Inhalt erstellt?",
            "Mit KI erstellt", "Audioinhalte oder visuelle Inhalte wurden verändert oder vollständig mithilfe von KI generiert.")))

        assertTrue(metadata.isAiLabelled)
        assertEquals("Mit KI erstellt", metadata.aiLabelNotice)
    }

    /**
     * An auto-dubbed short (a0DoHU5gAAk) has the section of the description and no notice: it isn't labelled
     */
    @Test
    fun autoDubbedVideoIsNotLabelled() {
        val metadata = metadata(next(null,
            section("How this was made", "Auto-dubbed", "Audio tracks for some languages were automatically generated.")))

        assertFalse(metadata.isAiLabelled)
        assertNull(metadata.aiLabelNotice)
        assertEquals("How this was made\nAuto-dubbed\nAudio tracks for some languages were automatically generated.", metadata.howThisWasMade)
    }

    /**
     * A PBS video (1jVVms-6TVM) has the same kind of notice, which opens nothing
     */
    @Test
    fun anotherNoticeIsNotTheLabel() {
        val metadata = metadata(next(disclosure("PBS is an American public broadcast service.", null), null))

        assertFalse(metadata.isAiLabelled)
        assertNull(metadata.aiLabelNotice)
        assertNull(metadata.howThisWasMade)
    }

    @Test
    fun noticeThatOpensAnotherPartIsNotTheLabel() {
        assertFalse(result(next(disclosure("Info", endpoint("another-section")), null)).isAiLabelled())
    }

    @Test
    fun videoWithoutNoticeIsNotLabelled() {
        val metadata = metadata(next(null, null))

        assertFalse(metadata.isAiLabelled)
        assertNull(metadata.aiLabelNotice)
        assertNull(metadata.howThisWasMade)
    }

    /**
     * Nothing tells which of two sections is the label's: the notice's own word is used
     */
    @Test
    fun noticeOfLabelledVideoWithTwoSectionsIsItsOwnText() {
        val metadata = metadata(next(disclosure("AI", HOW_THIS_WAS_MADE_ENDPOINT),
            section("How this was made", "Made with AI", "Sounds or visuals were altered or fully generated.") + "," +
                    section("How this was made", "Auto-dubbed", "Audio tracks for some languages were automatically generated.")))

        assertTrue(metadata.isAiLabelled)
        assertEquals("AI", metadata.aiLabelNotice)
        assertEquals("How this was made\nMade with AI\nSounds or visuals were altered or fully generated.\n" +
                "Auto-dubbed\nAudio tracks for some languages were automatically generated.", metadata.howThisWasMade)
    }

    /**
     * The badge of the same labelled video's reel_item_watch, asked in English
     */
    @Test
    fun cardIsLabelledByItsAiBadge() {
        assertEquals(true, label(reel(badge("INFO", "AI"))))
    }

    /**
     * Other badges of the same place: Q5ub4OhBFro "Includes paid promotion", and "Earns commission" without an icon
     */
    @Test
    fun otherBadgesAreNotTheLabel() {
        assertEquals(false, label(reel(badge("MONEY_HAND", "Includes paid promotion"))))
        assertEquals(false, label(reel(""""badge": {"metadataBadgeRenderer": {"label": "Earns commission",
            "style": "BADGE_STYLE_TYPE_SHORTS_PLAYER"}}""")))
        // The info icon alone isn't enough: the text says what it's about
        assertEquals(false, label(reel(badge("INFO", "Includes paid promotion"))))
    }

    /**
     * "Me at the zoo" (jNQXAC9IVRw) has no badge
     */
    @Test
    fun cardWithoutBadgeIsNotLabelled() {
        assertEquals(false, label(reel(""""reelPlayerHeaderSupportedRenderers": {}""")))
    }

    /**
     * A video that isn't there answers with the status alone: nothing to label, and nothing to ask again
     */
    @Test
    fun missingVideoIsNotLabelled() {
        assertEquals(false, label("""{"status": "REEL_ITEM_WATCH_STATUS_SUCCEEDED", "loopBehavior": "REEL_LOOP_BEHAVIOR_SINGLE_PLAY"}"""))
    }

    /**
     * Left to the next lookup
     */
    @Test
    fun responseThatDoesNotTellIsUnknown() {
        assertNull(label("{}"))
        assertNull(label("""{"status": "REEL_ITEM_WATCH_STATUS_FAILED"}"""))
    }

    private fun label(json: String): Boolean? {
        return AiLabelService.isAiLabelled(Gson().fromJson(json, AiLabelResult::class.java))
    }

    private fun reel(overlay: String): String {
        return """{"status": "REEL_ITEM_WATCH_STATUS_SUCCEEDED", "overlay": {"reelPlayerOverlayRenderer": {$overlay}}}"""
    }

    private fun badge(iconType: String, label: String): String {
        return """"badge": {"metadataBadgeRenderer": {"icon": {"iconType": "$iconType"}, "style": "BADGE_STYLE_TYPE_SHORTS_PLAYER",
            "label": "$label", "accessibilityData": {"label": "$label"}}}"""
    }

    private fun metadata(json: String): MediaItemMetadataImpl {
        return MediaItemMetadataImpl(result(json))
    }

    private fun result(json: String): WatchNextResult {
        return Gson().fromJson(json, WatchNextResult::class.java)
    }

    /**
     * @param disclosure the notice over the player or null
     * @param sections the "How this was made" sections of the description or null
     */
    private fun next(disclosure: String?, sections: String?): String {
        return """{"playerOverlays": {"playerOverlayRenderer": {"isAutoplayEnabled": true${disclosure?.let { ", $it" } ?: ""}}},
            "engagementPanels": [{"engagementPanelSectionListRenderer": {"panelIdentifier": "video-description-ep-identifier",
            "content": {"structuredDescriptionContentRenderer": {"items": [
            {"expandableVideoDescriptionBodyRenderer": {"descriptionBodyText": {"simpleText": "The description"}}}
            ${sections?.let { ", $it" } ?: ""}]}}}}]}"""
    }

    private fun disclosure(text: String, endpoint: String?): String {
        return """"playerDisclosure": {"paidContentOverlayRenderer": {"text": {"simpleText": "$text"}, "durationMs": "10000",
            ${endpoint?.let { "$it," } ?: ""} "icon": {"iconType": "INFO_OUTLINE"}}}"""
    }

    private fun section(title: String, header: String, text: String): String {
        return """{"howThisWasMadeSectionViewModel": {"sectionTitle": {"content": "$title"}, "bodyText": {"content": "$text"},
            "bodyHeader": {"content": "$header"}, "attributionText": {}, "shouldRemoveBottomPadding": false}}"""
    }

    private companion object {
        fun endpoint(section: String): String {
            return """"navigationEndpoint": {"showEngagementPanelEndpoint": {"panelIdentifier": "video-description-ep-identifier",
                "forcePortrait": false, "engagementPanelExtras": {"sectionListEngagementPanelExtras":
                {"scrollToItemSectionIdentifier": "$section"}}}}"""
        }

        val HOW_THIS_WAS_MADE_ENDPOINT = endpoint("how-this-was-made-section-item-section")
    }
}
