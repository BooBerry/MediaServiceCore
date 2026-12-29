package com.liskovsoft.youtubeapi.formatbuilders.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XTagsTest {
    @Test
    fun aPairAlone() {
        assertEquals(mapOf("sr" to "1"), XTags.fromAnswer("CgcKAnNyEgEx"))
        assertEquals(mapOf("drc" to "1"), XTags.fromAnswer("CggKA2RyYxIBMQ"))
        assertEquals(mapOf("vb" to "1"), XTags.fromAnswer("CgcKAnZiEgEx"))
    }

    /**
     * As the player answers have them (player/web/2025.11.10_player_sabr_only.json)
     */
    @Test
    fun severalPairs() {
        assertEquals(mapOf("acont" to "original", "drc" to "1", "lang" to "ru"),
            XTags.fromAnswer("ChEKBWFjb250EghvcmlnaW5hbAoICgNkcmMSATEKCgoEbGFuZxICcnU"))
        assertEquals(mapOf("acont" to "original", "lang" to "ru", "vb" to "1"),
            XTags.fromAnswer("ChEKBWFjb250EghvcmlnaW5hbAoKCgRsYW5nEgJydQoHCgJ2YhIBMQ"))
    }

    @Test
    fun srIsFoundAmongOtherPairs() {
        assertTrue(XTags.isSr("CgcKAnNyEgEx", null))
        assertTrue(XTags.isSr("ChEKBWFjb250EghvcmlnaW5hbAoNCgRsYW5nEgVlbi1VUwoHCgJzchIBMQ", null)) // acont, lang, sr
        assertTrue(XTags.isSr("CgcKAnNyEgExCgcKAnZiEgEx", null)) // sr, vb
    }

    /**
     * Nor sr=0, nor Serbian's lang=sr
     */
    @Test
    fun otherPairsAreNotSr() {
        assertFalse(XTags.isSr("CggKA2RyYxIBMQ", null))
        assertFalse(XTags.isSr("CgcKAnZiEgEx", null))
        assertFalse(XTags.isSr("CgcKAnNyEgEw", null))
        assertFalse(XTags.isSr("CgoKBGxhbmcSAnNy", null))
    }

    /**
     * The last ones: not base64, "hello world", a pair cut short, a pair longer than the message
     */
    @Test
    fun emptyOrGarbageHasNone() {
        for (xtags in listOf(null, "", " ", "sr=1", "%%%", "aGVsbG8gd29ybGQ", "CgcKAnNy", "Cv8BCgJzchIBMQ")) {
            assertEquals("$xtags", emptyMap<String, String>(), XTags.fromAnswer(xtags))
            assertFalse("$xtags", XTags.isSr(xtags, null))
        }
    }

    @Test
    fun ofAUrl() {
        assertEquals(mapOf("acont" to "dubbed", "lang" to "ar"), XTags.fromUrl("acont=dubbed:lang=ar"))
        assertTrue(XTags.isSr(null, "sr=1"))
        assertTrue(XTags.isSr(null, "acont=original:lang=en-US:sr=1"))
        assertFalse(XTags.isSr(null, "drc=1"))
        assertFalse(XTags.isSr(null, "lang=sr"))
        assertFalse(XTags.isSr(null, "sr=0"))
        assertFalse(XTags.isSr(null, "sr"))
        assertFalse(XTags.isSr(null, ""))
        assertFalse(XTags.isSr(null, null))
    }
}
