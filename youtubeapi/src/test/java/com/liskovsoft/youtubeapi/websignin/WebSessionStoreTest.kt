package com.liskovsoft.youtubeapi.websignin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class) // Android's log
class WebSessionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "web.json") }

    @Test
    fun sessionIsKeptForItsProfileOnly() {
        val session = WebSession("SAPISID=abc; PREF=\"a\"", "Browser", null)
        createStore().put("Nathan", session)

        val restored = createStore()

        assertEquals(session, restored.get("Nathan"))
        assertNull(restored.get("Nathan#2"))
    }

    @Test
    fun removedSessionIsGoneFromTheFile() {
        createStore().run {
            put("first", WebSession("SAPISID=secret1", "Browser", "visitor"))
            put("second", WebSession("SAPISID=secret2", "Browser", "visitor"))
            remove("first")
        }

        assertNull(createStore().get("first"))
        assertEquals("SAPISID=secret2", createStore().get("second")?.cookies)
        assertFalse(file.readText().contains("secret1"))
    }

    @Test
    fun damagedFileIsNoSignIn() {
        file.writeText("{\"Nathan\":")

        assertNull(createStore().get("Nathan"))
    }

    /**
     * Asked before the app has its Context: not taken as signed out for good
     */
    @Test
    fun fileIsReadOnceThereIsOne() {
        createStore().put("Nathan", WebSession("SAPISID=abc", "Browser", null))
        var isReady = false
        val store = WebSessionStore { if (isReady) file else null }

        assertNull(store.get("Nathan"))
        isReady = true
        assertEquals("SAPISID=abc", store.get("Nathan")?.cookies)
    }

    @Test
    fun sessionThatCannotBeWrittenIsAnError() {
        val store = WebSessionStore { File(folder.root, "missing/web.json") }

        try {
            store.put("Nathan", WebSession("SAPISID=abc", "Browser", null))
            fail("A sign-in that wasn't written was taken as kept")
        } catch (e: IllegalStateException) {
            assertNull(store.get("Nathan"))
        }
    }

    private fun createStore() = WebSessionStore { file }
}
