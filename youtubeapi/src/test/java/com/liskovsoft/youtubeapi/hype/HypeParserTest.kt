package com.liskovsoft.youtubeapi.hype

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The answers are written after other clients' parsers, not captured: none is signed in here
 */
class HypeParserTest {
    @Test
    fun offerInTheVideosMenu() {
        val next = parse("""{"contents": {"videoPrimaryInfoRenderer": {"videoActions": {"menuRenderer": {"items": [
            {"menuServiceItemRenderer": {"icon": {"iconType": "MONEY_HEART"},
                "serviceEndpoint": {"getPdgBuyFlowCommand": {"params": "thanks"}}}},
            {"menuServiceItemRenderer": {"icon": {"iconType": "STAR_SHOOTING"},
                "serviceEndpoint": {"getPdgBuyFlowCommand": {"params": "hype"}}}}]}}}}}""")

        assertEquals("hype", HypeParser.findOffer(next))
    }

    @Test
    fun offerOnTheMobileCard() {
        val next = parse("""{"items": [{"hypeTeaserCarouselItemViewModel": {"hypeAgainButton": {"buttonViewModel": {
            "title": "Hype", "onTap": {"innertubeCommand": {"getPdgBuyFlowCommand": {"params": "hype"}}}}}}}]}""")

        assertEquals("hype", HypeParser.findOffer(next))
    }

    /**
     * The same command, and it's paid
     */
    @Test
    fun superThanksIsNotAnOffer() {
        val next = parse("""{"items": [{"menuServiceItemRenderer": {"icon": {"iconType": "MONEY_HEART"},
            "serviceEndpoint": {"getPdgBuyFlowCommand": {"params": "thanks"}}}},
            {"hypeJewelsButton": {"getPdgBuyFlowCommand": {"params": "jewels"}}}]}""")

        assertNull(HypeParser.findOffer(next))
    }

    /**
     * A Hype can't be taken back: never of a video beside the one asked for
     */
    @Test
    fun anotherVideosOfferIsNotTaken() {
        val offer = """{"menuServiceItemRenderer": {"icon": {"iconType": "STAR_SHOOTING"},
            "serviceEndpoint": {"getPdgBuyFlowCommand": {"params": "other"}}}}"""

        assertNull(HypeParser.findOffer(parse("""{"secondaryResults": {"results": [$offer]}}""")))
        assertNull(HypeParser.findOffer(parse("""{"items": [{"videoWithContextRenderer": {"menu": $offer}}]}""")))
    }

    /**
     * A hyped video's badge and points, as a guest gets them too
     */
    @Test
    fun hypedVideoWithoutTheButtonHasNoOffer() {
        val next = parse("""{"badges": [{"badgeViewModel": {"iconName": "STAR_SHOOTING", "badgeText": "Hyped"}}],
            "hypePointsEntity": {"compactRollToNumber": {"text": "1.2K"}}}""")

        assertNull(HypeParser.findOffer(next))
        assertEquals(setOf("hypePointsEntity"), HypeParser.findHypeNames(next))
    }

    @Test
    fun awardHasThePoints() {
        val award = HypeParser.parseAward(parse("""{"panel": {"hypeBuyFlowViewModel": {
            "rollingNumberTitle": {"rollToNumber": {"text": "1,250"}}, "subtitle": {"content": "You added 250 points"}},
            "footer": {"hypeBuyFlowFooterViewModel": {"belowButtonText": {"content": "2 hypes left"}}}}}"""))

        assertTrue(award.isSent)
        assertEquals("1,250. You added 250 points. 2 hypes left", award.text)
    }

    @Test
    fun refusalIsYouTubesText() {
        val award = HypeParser.parseAward(parse("""{"actions": [{"openPopupAction": {"popup": {"notificationActionRenderer": {
            "responseText": {"runs": [{"text": "No hypes "}, {"text": "left this week"}]}}}}}]}"""))

        assertFalse(award.isSent)
        assertEquals("No hypes left this week", award.message)
    }

    /**
     * The points the video had already
     */
    @Test
    fun refusalWithTheVideosPointsIsNotSent() {
        val award = HypeParser.parseAward(parse("""{"hypePointsEntity": {"compactRollToNumber": {"text": "1.2K"}},
            "alertRenderer": {"text": {"simpleText": "Try again later"}}}"""))

        assertFalse(award.isSent)
        assertEquals("Try again later", award.message)
    }

    @Test
    fun unknownAnswerIsNotTakenAsSent() {
        val award = HypeParser.parseAward(parse("""{"responseContext": {}}"""))

        assertFalse(award.isSent)
        assertNull(award.message)
    }

    private fun parse(json: String): JsonObject = JsonParser.parseString(json).asJsonObject
}
