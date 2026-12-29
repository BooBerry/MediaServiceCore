package com.liskovsoft.youtubeapi.hype

import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Hype in the website's answers. Its command is the one of the paid extras too (e.g. Super Thanks): one counts only as a part of
 * something YouTube marks as Hype, by its icon or its name.
 */
internal object HypeParser {
    private const val COMMAND = "getPdgBuyFlowCommand"
    private const val HYPE_ICON = "STAR_SHOOTING" // and STAR_SHOOTING_OUTLINE

    /**
     * Other videos of the page, with menus of their own
     */
    private val OTHER_VIDEOS = setOf("secondaryResults", "lockupViewModel", "compactVideoRenderer", "videoWithContextRenderer",
        "reelShelfRenderer", "shortsLockupViewModel", "playerOverlays")

    /**
     * What a Hype sent gave
     *
     * @param isSent points came with it
     * @param text the points
     * @param message what YouTube says, e.g. that no Hype is left this week. Null for nothing.
     */
    data class Award(val isSent: Boolean, val text: String, val message: String?)

    /**
     * @param next the answer of /next
     * @return the params of the video's Hype button, null when it has none
     */
    fun findOffer(next: JsonObject): String? = findOffer(next, false)

    private fun findOffer(element: JsonElement, isHype: Boolean): String? {
        if (element.isJsonArray) {
            return element.asJsonArray.firstNotNullOfOrNull { findOffer(it, isHype) }
        }

        if (!element.isJsonObject) {
            return null
        }

        val item = element.asJsonObject
        val isHypeItem = isHype || hasHypeIcon(item)

        if (isHypeItem) {
            item.getObject(COMMAND)?.getText("params")?.let { return it }
        }

        return item.entrySet().firstNotNullOfOrNull { (name, value) ->
            if (name in OTHER_VIDEOS) null else findOffer(value, isHypeItem || isHypeName(name))
        }
    }

    /**
     * On the item itself (a menu item, a button), not somewhere in it
     */
    private fun hasHypeIcon(item: JsonObject): Boolean {
        val icons = listOf(item.getObject("icon")?.getText("iconType"), item.getText("iconName")) +
                item.getObject("leadingImage")?.get("sources")?.takeIf { it.isJsonArray }?.asJsonArray?.toList().orEmpty()
                    .map { source -> source.takeIf { it.isJsonObject }?.asJsonObject?.getObject("clientResource")?.getText("imageName") }

        return icons.any { it != null && it.startsWith(HYPE_ICON) }
    }

    /**
     * E.g. hypeButton, hypeTeaserCarouselItemViewModel. Not of the paid gifts (Jewels).
     */
    private fun isHypeName(name: String): Boolean = name.startsWith("hype") && !name.contains("jewel", ignoreCase = true)

    /**
     * The names of the Hype parts of the answer, for the log of a video without an offer. Names only: the values are the account's.
     */
    fun findHypeNames(element: JsonElement): Set<String> {
        val names = sortedSetOf<String>()
        forEachObject(element) { item ->
            item.keySet().filterTo(names) { it.contains("hype", ignoreCase = true) || it == COMMAND }
        }

        return names
    }

    /**
     * @param answer of pdg/get_pdg_buy_flow
     */
    fun parseAward(answer: JsonObject): Award {
        var total: String? = null
        var added: String? = null
        var left: String? = null
        var message: String? = null

        forEachObject(answer) { item ->
            item.getObject("hypeBuyFlowViewModel")?.let { flow ->
                total = flow.getObject("rollingNumberTitle")?.getText("rollToNumber") ?: total
                added = flow.getText("subtitle") ?: added
            }
            item.getObject("hypePointsEntity")?.let { points ->
                total = total ?: points.getText("compactRollToNumber") ?: points.getText("expandedRollToNumber")
            }
            left = item.getObject("hypeBuyFlowFooterViewModel")?.getText("belowButtonText") ?: left
            message = message ?: item.getObject("notificationActionRenderer")?.getText("responseText")
                    ?: item.getObject("alertRenderer")?.getText("text")
        }

        // The video's points alone may come with a refusal too: then it's what YouTube says that counts
        val isSent = added != null || (total != null && message == null)

        return Award(isSent, if (isSent) listOfNotNull(total, added, left).joinToString(". ") else "", message)
    }

    private fun forEachObject(element: JsonElement, action: (JsonObject) -> Unit) {
        if (element.isJsonArray) {
            element.asJsonArray.forEach { forEachObject(it, action) }
        } else if (element.isJsonObject) {
            action(element.asJsonObject)
            element.asJsonObject.entrySet().forEach { forEachObject(it.value, action) }
        }
    }

    private fun JsonObject.getObject(name: String): JsonObject? = get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    /**
     * A text in any of YouTube's forms: "text", {"simpleText"}, {"content"}, {"text"} or {"runs": [{"text"}]}
     */
    private fun JsonObject.getText(name: String): String? = toText(get(name))?.trim()

    private fun toText(value: JsonElement?): String? {
        val text = when {
            value == null -> null
            // Untrimmed: the runs of a text have the spaces between them
            value.isJsonPrimitive -> value.asString
            value.isJsonObject -> {
                val item = value.asJsonObject
                toText(item.get("simpleText")) ?: toText(item.get("content")) ?: toText(item.get("text")) ?: toText(item.get("runs"))
            }
            value.isJsonArray -> value.asJsonArray.mapNotNull { toText(it) }.joinToString("")
            else -> null
        }

        return text?.takeIf { it.isNotBlank() }
    }
}
