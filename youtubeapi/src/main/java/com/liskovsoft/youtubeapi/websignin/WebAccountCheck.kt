package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper

/**
 * Whether the browser was signed in to the account of the app, and not to another one of the household: a Hype would be another person's
 */
internal object WebAccountCheck {
    private val EMAIL = Regex("[^@\\s()<>]+@[^@\\s()<>]+\\.[^@\\s()<>]+")

    // A brand account has one of this kind for its email (e.g. first-3330@pages.plusgoogle.com): no one signs in with it
    private const val BRAND_ACCOUNT_DOMAIN = "@pages.plusgoogle.com"

    fun isEmail(text: String): Boolean = EMAIL.matches(text) && !text.endsWith(BRAND_ACCOUNT_DOMAIN, ignoreCase = true)

    /**
     * By the page of a brand account, else by the email or the handle of the sign-in's own channel, whichever both sides have
     *
     * @param email of the account, null when not known
     * @param handle of the account's channel, e.g. @name, null when not known
     * @param pageId of a brand account, null for the Google account's own channel
     * @param accounts the answer of account/accounts_list with the sign-in's cookies
     * @throws IllegalStateException for another account's sign-in, and when the answer doesn't tell whose it is: a Hype can't be undone
     */
    fun check(email: String?, handle: String?, pageId: String?, accounts: JsonObject) {
        val found = Found()
        collect(accounts, found)

        val accountEmail = ServiceHelper.removeDirectionMarks(email)
        val accountHandle = ServiceHelper.removeDirectionMarks(handle)

        val isFound = if (pageId != null) {
            pageId in found.pageIds
        } else {
            found.emails.any { it.equals(accountEmail, ignoreCase = true) } || found.handles.any { it.equals(accountHandle, ignoreCase = true) }
        }

        if (isFound) {
            return
        }

        val signedIn = found.emails.ifEmpty { found.handles }.joinToString(", ")

        throw IllegalStateException(when {
            signedIn.isEmpty() -> RetrofitHelper.withHost("YouTube didn't say which account the web was signed in to", "www.youtube.com")
            pageId != null -> String.format("The web sign-in (%s) doesn't have this channel", signedIn)
            else -> String.format("The web was signed in to %s, not %s", signedIn, accountEmail ?: accountHandle ?: "this account")
        })
    }

    private class Found {
        val pageIds = mutableListOf<String>()
        val emails = linkedSetOf<String>()
        val handles = linkedSetOf<String>()
    }

    private fun collect(element: JsonElement, found: Found) {
        when {
            element.isJsonArray -> element.asJsonArray.forEach { collect(it, found) }
            element.isJsonObject -> {
                val pageCount = found.pageIds.size
                var handle: String? = null

                for ((name, value) in element.asJsonObject.entrySet()) {
                    when (name) {
                        "pageId" -> getText(value)?.let { found.pageIds.add(it) }
                        "channelHandle" -> handle = getText(value)
                        else -> collect(value, found)
                    }
                }

                // Not of a channel with a page: maybe another person's, which this one manages. Without the page a Hype isn't from it.
                if (found.pageIds.size == pageCount) {
                    handle?.let { found.handles.add(it) }
                }
            }
            else -> getText(element)?.takeIf { isEmail(it) }?.let { found.emails.add(it) }
        }
    }

    /**
     * A string, or a text object of one
     */
    private fun getText(element: JsonElement): String? {
        val text = (element as? JsonObject)?.get("simpleText") ?: element

        return if (text.isJsonPrimitive && text.asJsonPrimitive.isString) text.asString.trim().ifEmpty { null } else null
    }
}
