package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class WebAccountCheckTest {
    @Test
    fun sameAccountIsTaken() {
        WebAccountCheck.check("First@Example.com", null, null, ACCOUNTS)
        WebAccountCheck.check("first@example.com", "@first", null, ACCOUNTS)
    }

    /**
     * An address changed since the TV sign-in, or one the app never had
     */
    @Test
    fun sameChannelIsTaken() {
        WebAccountCheck.check("old@example.com", "@First", null, ACCOUNTS)
        WebAccountCheck.check(null, "@first", null, ACCOUNTS)
    }

    /**
     * The website's channel switcher: its answer has no email
     */
    @Test
    fun answerWithoutAnEmailIsComparedByTheChannel() {
        WebAccountCheck.check("first@example.com", "@first", null, CHANNEL_SWITCHER)
        assertRefused("The web was signed in to @first, not second@example.com", "second@example.com", "@second", null, CHANNEL_SWITCHER)
    }

    /**
     * A Hype would be another person's
     */
    @Test
    fun anotherAccountIsRefused() {
        assertRefused("The web was signed in to first@example.com, not second@example.com", "second@example.com", "@second", null, ACCOUNTS)
        assertRefused("The web was signed in to first@example.com, not @second", null, "@second", null, ACCOUNTS)
    }

    @Test
    fun brandAccountIsFoundByItsPage() {
        WebAccountCheck.check("@brand", null, "page1", ACCOUNTS)
        // Not by the email of the Google account it's in
        assertRefused("The web sign-in (first@example.com) doesn't have this channel", "first@example.com", "@first", "page2", ACCOUNTS)
    }

    @Test
    fun unknownAccountIsRefused() {
        assertRefused("The web was signed in to first@example.com, not this account", null, null, null, ACCOUNTS)
        assertRefused("YouTube didn't say which account the web was signed in to (www.youtube.com)", "first@example.com", "@first", null, JsonObject())
        assertRefused("YouTube didn't say which account the web was signed in to (www.youtube.com)", "@brand", null, "page1", JsonObject())
    }

    private fun assertRefused(message: String, email: String?, handle: String?, pageId: String?, accounts: JsonObject) {
        try {
            WebAccountCheck.check(email, handle, pageId, accounts)
        } catch (e: IllegalStateException) {
            assertEquals(message, e.message)
            return
        }

        fail("Another account's web sign-in was taken")
    }

    private companion object {
        /**
         * As the website answers accountReadMask
         */
        val ACCOUNTS: JsonObject = JsonParser.parseString("""{"actions": [{"getMultiPageMenuAction": {"menu": {"multiPageMenuRenderer": {
            "sections": [{"accountSectionListRenderer": {
                "contents": [{"accountItemSectionRenderer": {"contents": [
                    {"accountItem": {"accountName": {"simpleText": "First"}, "isSelected": true, "hasChannel": true,
                        "accountByline": {"simpleText": "12 subscribers"}, "channelHandle": {"simpleText": "@first"},
                        "serviceEndpoint": {"selectActiveIdentityEndpoint": {"supportedTokens": [
                            {"accountStateToken": {"hasChannel": true, "isMerged": true, "obfuscatedGaiaId": "111"}}]}}}},
                    {"accountItem": {"accountName": {"simpleText": "Brand"}, "serviceEndpoint": {"selectActiveIdentityEndpoint": {
                        "supportedTokens": [{"pageIdToken": {"pageId": "page1"}}]}}}},
                    {"compactLinkRenderer": {"title": {"simpleText": "View all channels"}}}
                ]}}],
                "header": {"googleAccountHeaderRenderer": {"name": {"simpleText": "First"}, "email": {"simpleText": "first@example.com"}}}
            }}]}}}}]}""").asJsonObject

        /**
         * As the website answers ACCOUNTS_LIST_REQUEST_TYPE_CHANNEL_SWITCHER
         */
        val CHANNEL_SWITCHER: JsonObject = JsonParser.parseString("""{"actions": [{"updateChannelSwitcherPageAction": {"page": {
            "channelSwitcherPageRenderer": {"contents": [
                {"accountItemRenderer": {"accountName": {"simpleText": "First"}, "isSelected": true,
                    "accountByline": {"simpleText": "12 subscribers"}, "channelHandle": {"simpleText": "@first"}}}
            ]}}}}]}""").asJsonObject
    }
}
