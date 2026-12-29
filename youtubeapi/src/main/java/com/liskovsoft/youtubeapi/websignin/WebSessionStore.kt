package com.liskovsoft.youtubeapi.websignin

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.liskovsoft.sharedutils.mylogger.Log
import java.io.File
import java.io.IOException

/**
 * The web sign-ins by their account (see WebSignInService#getKey), in a file of their own. Not with the account's other
 * tokens, whose file goes in the app's backups and its settings sync: a browser's cookies are the account itself, on this device only.
 *
 * @param getFile null while there's no Context yet
 */
internal class WebSessionStore(private val getFile: () -> File?) {
    private var sessions: Map<String, WebSession>? = null

    @Synchronized
    fun get(key: String): WebSession? = load()[key]

    /**
     * @throws IllegalStateException when it can't be written: the sign-in would be gone on the next start
     */
    @Synchronized
    fun put(key: String, session: WebSession) {
        save(load() + (key to session))
    }

    @Synchronized
    fun remove(key: String) {
        val current = load()

        if (key !in current) {
            return
        }

        try {
            save(current - key)
        } catch (e: IllegalStateException) {
            // Signed out all the same: the other accounts sign in again
            Log.e(TAG, "%s", e.message)
            getFile()?.delete()
            sessions = emptyMap()
        }
    }

    private fun load(): Map<String, WebSession> {
        sessions?.let { return it }

        val file = getFile() ?: return emptyMap()
        val loaded = mutableMapOf<String, WebSession>()

        if (file.exists()) {
            try {
                for ((key, value) in JsonParser.parseString(file.readText()).asJsonObject.entrySet()) {
                    val session = value.asJsonObject
                    loaded[key] = WebSession(session.get(COOKIES).asString, session.get(USER_AGENT).asString,
                        session.get(VISITOR_DATA)?.asString)
                }
            } catch (e: Exception) {
                // Its message may have a part of the file
                Log.e(TAG, "Can't read the web sign-ins: %s", e.javaClass.simpleName)
            }
        }

        sessions = loaded

        return loaded
    }

    private fun save(newSessions: Map<String, WebSession>) {
        val file = getFile() ?: throw IllegalStateException("Can't keep the web sign-in: the app isn't ready")
        val json = JsonObject()

        for ((key, session) in newSessions) {
            json.add(key, JsonObject().apply {
                addProperty(COOKIES, session.cookies)
                addProperty(USER_AGENT, session.userAgent)
                session.visitorData?.let { addProperty(VISITOR_DATA, it) }
            })
        }

        // Whole or not at all: the app may be stopped while it writes
        val newFile = File(file.path + ".new")

        try {
            newFile.writeText(json.toString())

            if (!newFile.renameTo(file)) {
                throw IOException("rename failed")
            }
        } catch (e: IOException) {
            newFile.delete()
            throw IllegalStateException("Can't keep the web sign-in: " + e.message)
        }

        sessions = newSessions
    }

    private companion object {
        val TAG: String = WebSessionStore::class.java.simpleName
        const val COOKIES = "cookies"
        const val USER_AGENT = "userAgent"
        const val VISITOR_DATA = "visitorData"
    }
}
