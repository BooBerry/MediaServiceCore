package com.liskovsoft.youtubeapi.app.potokennp2.misc

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.sharedutils.helpers.FileHelpers
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.okhttp.CallConnection
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenException
import com.liskovsoft.youtubeapi.app.potokennp2.core.responseCodeException
import com.liskovsoft.youtubeapi.videoinfo.LiveHeadProbe
import com.liskovsoft.youtubeapi.videoinfo.ProbeRace
import com.liskovsoft.youtubeapi.videoinfo.SabrLiveHead
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The BotGuard interpreter's script, which the challenge names by its URL. Its URL has its version (www.google.com/js/th/<hash>.js): the
 * script of one never changes, so the ones got are kept on disk, and each process doesn't download it again.
 *
 * One that has to be downloaded is asked for again alongside when it doesn't come in 1.2 s, each on a connection of its own, as the
 * player's script and a live stream's head are (see ProbeRace). N71QMDHZ's start took 11.3 s and HGQ3663D's 24.3 s, 10 s of each in this
 * one request, on networks where the next connection answers at once; PXTHMNRS alike.
 */
internal object InterpreterScript {
    private val TAG = InterpreterScript::class.java.simpleName
    /**
     * The first try alone, then both: 15 s in all, under the generator's 20 s (see TvPoTokenWebView4), as a slow line may need most of it
     */
    private const val FIRST_TRY_MS = 1_200L
    private const val TRY_MS = 13_800L
    private const val FILE_PREFIX = "bg_interpreter_"
    private const val FILE_SUFFIX = ".js"
    /**
     * The TV's and the web clients' challenges may name two, and each has a next version now and then
     */
    private const val MAX_FILES = 4
    /**
     * Read from disk or downloaded in this process (see forget). Guarded by itself.
     */
    private val usedFiles = mutableSetOf<File>()

    /**
     * The app's client, each call on a connection of its own: the second try isn't made on another of the pool's that may be as dead
     */
    private val newConnectionClient: OkHttpClient by lazy {
        OkHttpManager.instance().client.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()
    }

    /**
     * @property text null for an empty answer
     */
    class Script(val text: String?, val isFromDisk: Boolean)

    /**
     * On a background thread. Throws a PoTokenException for a server that answered with an error (see responseCodeException), and for a
     * connection that failed, or no answer in time, an exception that ConnectionErrors knows and that names the host.
     */
    fun get(url: String): Script {
        val file = getFile(url)
        read(file)?.let { return Script(it, true) }

        val text = download(url)

        if (text != null) {
            keep(file, text)
        }

        return Script(text, false)
    }

    /**
     * BotGuard's run failed: its script, which may be the reason, is downloaded for the next one
     */
    fun forget() {
        val files = synchronized(usedFiles) { usedFiles.toList().also { usedFiles.clear() } }

        files.forEach {
            Log.e(TAG, "BotGuard's run failed with a kept script: %s is downloaded again", it.name)
            it.delete()
        }
    }

    private fun download(url: String): String? {
        // The caller's, for what connections it took (see TvPoTokenWebView4#botGuardRequest): the tries run on other threads
        val connection = CallConnection.current()
        val first = toTry(url, connection) { OkHttpManager.instance().client }
        val second = toTry(url, connection) { newConnectionClient }
        val outcome = ProbeRace.run(first, second, FIRST_TRY_MS, TRY_MS, NO_STAGES, TEXTS)

        if (outcome.isAnswered) {
            return outcome.value
        }

        (outcome.error as? PoTokenException)?.let { throw it }

        throw LiveHeadProbe.noAnswer(url, outcome.isTimedOut, outcome.error)
    }

    private fun toTry(url: String, connection: CallConnection?, client: () -> OkHttpClient) =
        ProbeRace.Request<String> { limitMs, progress ->
            val previous = connection?.enter()

            try {
                download(url, client(), limitMs, progress)
            } finally {
                connection?.exit(previous)
            }
        }

    private fun download(url: String, client: OkHttpClient, limitMs: Long, progress: SabrLiveHead.Progress): String? {
        val call = client.newCall(Request.Builder().url(url).build())
        call.timeout().timeout(limitMs, TimeUnit.MILLISECONDS)
        progress.at(null, call.request().url.host)
        progress.setCancel { call.cancel() }

        return call.execute().use { response ->
            if (response.code != 200) {
                throw responseCodeException(response)
            }

            response.body?.string()?.takeIf { it.isNotEmpty() }
        }
    }

    /**
     * Null when the app has no context yet: nothing is kept then
     */
    private fun getFile(url: String): File? = try {
        FileHelpers.getFilesDir(AppService.instance().context)?.let { File(it, FILE_PREFIX + url.encodeUtf8().sha1().hex() + FILE_SUFFIX) }
    } catch (e: RuntimeException) {
        Log.e(TAG, "No place for BotGuard's script: %s", e.message)
        null
    }

    private fun read(file: File?): String? {
        if (file == null || !file.isFile) {
            return null
        }

        val text = FileHelpers.getFileContents(file)?.takeIf { it.isNotEmpty() } ?: return null
        synchronized(usedFiles) { usedFiles.add(file) }
        // The ones not used any more are the ones that go (see keep)
        file.setLastModified(System.currentTimeMillis())

        return text
    }

    private fun keep(file: File?, text: String) {
        if (file == null) {
            return
        }

        try {
            FileHelpers.stringToFileAtomic(text, file)
            synchronized(usedFiles) { usedFiles.add(file) }

            file.parentFile?.listFiles { _, name -> name.startsWith(FILE_PREFIX) && name.endsWith(FILE_SUFFIX) }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(MAX_FILES)
                ?.forEach { it.delete() }
        } catch (e: RuntimeException) {
            Log.e(TAG, "Can't keep BotGuard's script: %s", e.message)
        }
    }

    /**
     * Its time is one of BotGuard's steps, not a stage of its own
     */
    private val NO_STAGES = object : ProbeRace.Stages {
        override fun begin() = Unit
        override fun end(ending: String?) = Unit
    }

    private val TEXTS = object : ProbeRace.Texts {
        override fun ofError(error: Throwable): String = ConnectionErrors.describe(error) ?: error.message ?: error.javaClass.simpleName
        override fun isAnswer(error: Throwable): Boolean = error is PoTokenException
        override fun isBroken(error: Throwable): Boolean = LiveHeadProbe.isConnectionBroken(error)
        override fun ofNoValue(): String = "empty"
    }
}
