package com.liskovsoft.youtubeapi.app.potokennp2.generators

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.annotation.MainThread
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors
import com.liskovsoft.googlecommon.common.helpers.DefaultHeaders
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.sharedutils.okhttp.CallConnection
import com.liskovsoft.sharedutils.okhttp.OkHttpManager
import com.liskovsoft.youtubeapi.app.potokennp2.core.BadWebViewException
import com.liskovsoft.youtubeapi.app.potokennp2.core.BotGuardRequestException
import com.liskovsoft.youtubeapi.app.potokennp2.core.EMPTY_RUN
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenException
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenGenerator
import com.liskovsoft.youtubeapi.app.potokennp2.core.RendererGoneException
import com.liskovsoft.youtubeapi.app.potokennp2.core.buildExceptionForJsError
import com.liskovsoft.youtubeapi.app.potokennp2.core.responseCodeException
import com.liskovsoft.youtubeapi.app.potokennp2.misc.destroyBotGuard
import com.liskovsoft.youtubeapi.app.potokennp2.misc.InterpreterScript
import com.liskovsoft.youtubeapi.app.potokennp2.misc.evaluateJavascriptLegacy
import com.liskovsoft.youtubeapi.app.potokennp2.misc.checkNotInBackground
import com.liskovsoft.youtubeapi.app.potokennp2.misc.hasThermalServiceBug
import com.liskovsoft.youtubeapi.app.potokennp2.misc.hasUsbServiceBug
import com.liskovsoft.youtubeapi.app.potokennp2.misc.onRendererGone
import com.liskovsoft.youtubeapi.app.potokennp2.misc.parseDescrambledChallengeData
import com.liskovsoft.youtubeapi.app.potokennp2.misc.parseIntegrityTokenData
import com.liskovsoft.youtubeapi.app.potokennp2.misc.parseLooseJSON
import com.liskovsoft.youtubeapi.app.potokennp2.misc.potLibPrefix
import com.liskovsoft.youtubeapi.app.potokennp2.misc.runOnMainThread
import com.liskovsoft.youtubeapi.app.potokennp2.misc.runOnMainThreadWhenIdle
import com.liskovsoft.youtubeapi.service.internal.FormatInfoWrapper
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import com.liskovsoft.youtubeapi.app.potokennp2.misc.stringToU8
import com.liskovsoft.youtubeapi.app.potokennp2.misc.u8ToBase64
import com.liskovsoft.youtubeapi.common.helpers.AppClient
import io.reactivex.SingleEmitter
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern

/**
 * V2 version of https://github.com/Brainicism/bgutil-ytdlp-pot-provider generator with my changes that fix request hanging.
 *
 * The changes compared to V1: https://github.com/Brainicism/bgutil-ytdlp-pot-provider/pull/243/changes
 */
internal class TvPoTokenWebView4 private constructor(
    context: Context,
    /**
     * Got when it's needed, by GenerateIT: e.g. fetched meanwhile. Throws when there's none.
     */
    private val requestKey: () -> String,
    private val presetChallenge: String?,
    private val attClient: AppClient?,
    private var onInitDone: () -> Unit
) : PoTokenGenerator {
    private val webView = WebView(context)
    private val poTokenEmitters = mutableListOf<Pair<String, (String) -> Unit>>()
    @Volatile
    var initError: Throwable? = null
    override var expirationMs: Long = -1
        private set
    /**
     * Its renderer died: the WebView can only be destroyed (see destroyBotGuard). Of the main thread, like close.
     */
    private var isRendererGone = false
    /**
     * Closed by an error, then by its owner: once
     */
    private var isClosed = false
    /**
     * The BotGuard request going on, e.g. "interpreter www.google.com" (see botGuardRequest), null for none: one still going when the
     * generator's time runs out is what it waited for (see newPoTokenGenerator)
     */
    @Volatile
    private var request: String? = null
    /**
     * What connections it takes, null for none going
     */
    @Volatile
    private var requestConnection: CallConnection? = null
    /**
     * BotGuard's steps as they went, each with its time, e.g. "att/get www.youtube.com 420 ms", "interpreter www.google.com 3900 ms",
     * "run 800 ms", "GenerateIT www.youtube.com 610 ms": told with the generator's moment (see describeInit). M90SRQ58, 07GRPCHC,
     * KPPJA1QV: the warm-up's poToken took 13-16 s on one Russian line, and nothing told the WebView's part from BotGuard's requests
     * or its run (the WebView's is told since).
     */
    private val steps: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /**
     * When BotGuard's script was given to the WebView to run, elapsed realtime, -1 for not yet
     */
    @Volatile
    private var runStartMs = -1L

    //region Initialization
    init {
        val webViewSettings = webView.settings
        //noinspection SetJavaScriptEnabled we want to use JavaScript!
        webViewSettings.javaScriptEnabled = true
        // MOD: fix AbstractMethodError (Android 8/9)
        setSafeBrowsingEnabled(webViewSettings, false)

        webViewSettings.userAgentString = USER_AGENT
        webViewSettings.blockNetworkLoads = true // the WebView does not need internet access
        // BotGuard sees a page that has its storage, as a browser's has
        webViewSettings.domStorageEnabled = true

        // so that we can run async functions and get back the result
        webView.addJavascriptInterface(this, JS_INTERFACE)

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.message().contains("Uncaught")) {
                    // There should not be any uncaught errors while executing the code, because
                    // everything that can fail is guarded by try-catch. Therefore, this likely
                    // indicates that there was a syntax error in the code, i.e. the WebView only
                    // supports a really old version of JS.

                    val message = m.message()
                        .removePrefix("Uncaught (in promise) ")
                    val fmt = "\"$message\", source: ${m.sourceId()} (${m.lineNumber()})"
                    Log.e(TAG, "This WebView implementation is broken: $fmt")

                    InterpreterScript.forget()
                    // Next line cause crashes
                    onInitializationErrorCloseAndCancel(BadWebViewException(fmt))
                }
                return super.onConsoleMessage(m)
            }
        }

        // Its renderer dying would take the app down with it (see onRendererGone)
        webView.onRendererGone { didCrash ->
            isRendererGone = true
            Log.e(TAG, "The WebView's renderer is gone, crashed: %s", didCrash)

            // What failed before stays the error: the renderer may have died of it
            if (initError == null) onInitializationErrorCloseAndCancel(RendererGoneException(didCrash)) else close()
        }

        layOutAtScreenSize(context)
    }

    /**
     * BotGuard reads the page's size: a WebView in no window, never laid out, has none (0x0). Laid out at the size of the screen, out of
     * any window, its page has that size.
     */
    @MainThread
    @Suppress("DEPRECATION") // getRealMetrics: the one that gives the whole screen down to API 24
    private fun layOutAtScreenSize(context: Context) {
        val metrics = DisplayMetrics()
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)

        // The whole screen, the system bars too: an application context's display metrics don't have them
        if (display != null) display.getRealMetrics(metrics) else metrics.setTo(context.resources.displayMetrics)

        webView.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY)
        )
        webView.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    private fun setSafeBrowsingEnabled(settings: WebSettings, enabled: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            try {
                WebSettingsCompat.setSafeBrowsingEnabled(settings, enabled)
            } catch (e: AbstractMethodError) { // Sometimes happens on Android 8/9
                e.printStackTrace()
                //getAdapter(settings).setSafeBrowsingEnabled(enabled); // try alt approach from WebSettingsCompat
            }
        }
    }

    /**
     * Must be called right after instantiating [TvPoTokenWebView4] to perform the actual
     * initialization. This will asynchronously go through all the steps needed to load BotGuard,
     * run it, and obtain an `integrityToken`.
     */
    private fun loadHtmlAndObtainBotguard(context: Context) {
        Log.d(TAG, "loadHtmlAndObtainBotguard() called")

        val html = context.assets.open("${potLibPrefix}po_token2.html").bufferedReader()
            .use { it.readText() }

        webView.loadDataWithBaseURL(
            "https://www.youtube.com",
            html.replaceFirst(
                "</script>",
                // calls downloadAndRunBotguard() when the page has finished loading
                "\n$JS_INTERFACE.downloadAndRunBotguard()</script>"
            ),
            "text/html",
            "utf-8",
            null,
        )
    }

    /**
     * Called during initialization by the JavaScript snippet appended to the HTML page content in
     * [loadHtmlAndObtainBotguard] after the WebView content has been loaded.
     */
    @JavascriptInterface
    fun downloadAndRunBotguard() {
        keepInitError { downloadAndRunBotguardInt() }
    }

    private fun downloadAndRunBotguardInt() {
        Log.d(TAG, "downloadAndRunBotguard() called")

        // PATCH(unstem 2026-08): always mint from the homepage's
        // (ytcfg, ytAtN) pair — plugin-passed challenges lack their
        // page's ytcfg/EVENT_ID and /att/get tokens are rejected.
        // BotGuard reads yt.config_.EVENT_ID
        // NOTE: with ytcfg pot becomes smaller: 120 chars instead of regular 124
        // NOTE: if there is no preset challenge but the client is given, the program is taken from /att/get for that client
        val (parsedChallengeData, ytcfg) = presetChallenge?.let { Pair(parseChallengeData(it), null) }
            ?: attClient?.let { getLegacyChallengeData(it) ?: return }
            ?: getChallengeFromHomepage() ?: getLegacyChallengeData() ?: return

        runOnMainThread {
            runStartMs = SystemClock.elapsedRealtime()
            webView.evaluateJavascriptLegacy(
                """try {
                    if ($ytcfg)
                        yt = { config_: $ytcfg }
                    runBotGuard($parsedChallengeData).then(function (result) {
                        webPoSignalOutput = result.webPoSignalOutput
                        if (!webPoSignalOutput.length)
                            $JS_INTERFACE.onJsInitializationError("$EMPTY_RUN")
                        else
                            $JS_INTERFACE.onRunBotguardResult(result.botguardResponse)
                    }, function (error) {
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    })
                } catch (error) {
                    $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                }""",
                null
            )
        }
    }

    /**
     * ```text
     * PATCH(unstem 2026-08): fetch the YT homepage (through the caller's
     * proxy) and extract a self-consistent (ytcfg, ytAtN challenge) pair.
     * Injects yt.config_ into the BotGuard global object so the snapshot
     * sees EVENT_ID. Returns undefined on any failure (caller falls back).
     * ```
     */
    private fun getChallengeFromHomepage(): Pair<String, String?>? {
        val pageHtml = makeBotguardServiceRequest(
            STEP_HOMEPAGE,
            "https://www.youtube.com",
            null,
            mapOf(
                "accept" to "*/*",
                "accept-language" to "en-US,en;q=0.7",
                "user-agent" to USER_AGENT,
            )
        ) ?: return null

        val ytcfgPattern = Pattern.compile("""ytcfg\.set\((\{.+?\})\);""", Pattern.DOTALL)
        val ytcfgMatcher = ytcfgPattern.matcher(pageHtml)
        val ytcfg: String?

        if (ytcfgMatcher.find()) {
            // NOTE: with ytcfg pot becomes smaller: 120 chars instead of regular 124
            ytcfg = ytcfgMatcher.group(1)!!

            // Usage example in node.js:
            // const ytObj = { config_: JSON.parse(ytcfgMatch[1] as string) };
            // const g: any = globalThis as any;
            // g.yt = ytObj; // BotGuard reads yt.config_.EVENT_ID
            // if (g.window) g.window.yt = ytObj;
        } else {
            ytcfg = null
            Log.w(TAG, "homepage-challenge: no ytcfg found (EVENT_ID missing)")
        }

        val attPattern = Pattern.compile("""window\.ytAtN\(\s*(\{[\s\S]*?\})\s*\)""")
        val attMatcher = attPattern.matcher(pageHtml)

        if (!attMatcher.find()) {
            Log.w(TAG, "homepage-challenge: no ytAtN challenge in page")
            return null // In Kotlin, use null instead of undefined
        }

        val attData = parseLooseJSON(attMatcher.group(1)!!)

        val rawChallengeData = attData["R"]

        if (rawChallengeData == null || !rawChallengeData.contains("bgChallenge")
            || !rawChallengeData.contains("program")
            || !rawChallengeData.contains("interpreterUrl")) {
            Log.w(TAG, "homepage-challenge: ytAtN payload missing bgChallenge")
            return null
        }

        Log.d(TAG, "Using challenge from the homepage (patched)")

        return Pair(parseChallengeData(rawChallengeData), ytcfg)
    }

    /**
     * Using challenge from /att/get (legacy fallback)
     */
    private fun getLegacyChallengeData(client: AppClient = AppClient.WEB): Pair<String, String?>? {
        val responseBody = makeBotguardServiceRequest(
            STEP_ATT_GET,
            "https://www.youtube.com/youtubei/v1/att/get?prettyPrint=false",
            """
                {
                            context: {
                                client: {
                                    clientName: "${client.clientName}",
                                    clientVersion: "${client.clientVersion}",
                                },
                            },
                            engagementType: "ENGAGEMENT_TYPE_UNBOUND",
                 }
            """,
            mapOf(
                "Content-Type" to "application/json"
            )
        ) ?: return null

        Log.d(TAG, "Using challenge from /att/get (legacy fallback)")

        return Pair(parseChallengeData(responseBody), null)
    }

    /**
     * The challenge, with its interpreter's script downloaded as a BotGuard request of its own (see botGuardRequest): on a network
     * that reaches youtube.com, its host may be the one that fails (www.google.com, EV8S1ENN, N888ND4C)
     */
    private fun parseChallengeData(rawChallengeData: String): String = parseDescrambledChallengeData(rawChallengeData, ::getInterpreter)

    private fun getInterpreter(url: String): String? {
        var isFromDisk = false

        return botGuardRequest(STEP_INTERPRETER, url, { if (isFromDisk) "from disk" else null }) {
            try {
                InterpreterScript.get(url).also { isFromDisk = it.isFromDisk }.text
            } catch (e: PoTokenException) {
                // The server answered with an error: told as the other requests' are (see makeBotguardServiceRequest), not as a broken
                // WebView, which running the error's page as the script was
                val error = BotGuardRequestException(describeRequest(STEP_INTERPRETER, url), e)
                onInitializationErrorCloseAndCancel(error)
                throw error
            }
        }
    }

    /**
     * Called during initialization by the JavaScript snippets from either
     * [downloadAndRunBotguard] or [onRunBotguardResult].
     */
    @JavascriptInterface
    fun onJsInitializationError(error: String) {
        Log.e(TAG, error)
        InterpreterScript.forget()
        onInitializationErrorCloseAndCancel(buildExceptionForJsError(error))
    }

    /**
     * Called during initialization by the JavaScript snippet from [downloadAndRunBotguard] after
     * obtaining the BotGuard execution output [botguardResponse].
     */
    @JavascriptInterface
    fun onRunBotguardResult(botguardResponse: String) {
        keepInitError { onRunBotguardResultInt(botguardResponse) }
    }

    private fun onRunBotguardResultInt(botguardResponse: String) {
        Log.d(TAG, "botguardResponse: $botguardResponse")

        if (runStartMs >= 0) {
            steps.add("run ${SystemClock.elapsedRealtime() - runStartMs} ms")
        }

        // NOTE: both urls can be used to get botguard response.
        // The first on produces more reliable token (without 403 error) but may hang upon request.
        // "$BASE_URL/\$rpc/google.internal.waa.v1.Waa/GenerateIT"
        // "https://www.youtube.com/api/jnn/v1/GenerateIT"
        val keyStartMs = SystemClock.elapsedRealtime()
        val key = try {
            requestKey()
        } catch (e: Exception) {
            onInitializationErrorCloseAndCancel(e)
            return
        }
        val keyMs = SystemClock.elapsedRealtime() - keyStartMs

        // The request key comes with the TV's config (see TvPoTokenProvider#makeNext), asked for alongside: told when it was waited for
        if (keyMs >= KEY_WAIT_TOLD_MS) {
            steps.add("request key $keyMs ms")
        }

        val responseBody = makeBotguardServiceRequest(
            STEP_GENERATE_IT,
            "https://www.youtube.com/api/jnn/v1/GenerateIT",
            "[ \"${key}\", \"$botguardResponse\" ]",
        ) ?: return

        Log.d(TAG, "GenerateIT response: $responseBody")
        // No integrity token in the answer: BotGuard's run wasn't trusted. Told as it is: under keepInitError it would be a broken
        // WebView, which this isn't
        val (integrityToken, expirationTimeInSeconds) = try {
            parseIntegrityTokenData(responseBody)
        } catch (e: PoTokenException) {
            onInitializationErrorCloseAndCancel(e)
            return
        }

        // MOD: backport Instant.now().plusSeconds
        // leave 10 minutes of margin just to be sure
        expirationMs = System.currentTimeMillis() + ((expirationTimeInSeconds - 600) * 1_000)

        runOnMainThread {
            webView.evaluateJavascriptLegacy(
                """try {
                        getMinter = webPoSignalOutput[0]
                        mintCallback = getMinter($integrityToken)
                        if (typeof mintCallback === 'undefined')
                            $JS_INTERFACE.onJsInitializationError("mintCallback is not defined")
                        ${JS_INTERFACE}.onJsInitializationDone($expirationTimeInSeconds)
                        webPoSignalOutput = null
                        getMinter = null
                    } catch (error) {
                        ${JS_INTERFACE}.onJsInitializationError(error + "\n" + error.stack)
                    }""",
                null
            )
        }
    }

    @JavascriptInterface
    fun onJsInitializationDone(expirationTimeInSeconds: Long) {
        Log.d(TAG, "initialization finished, expiration=${expirationTimeInSeconds}s")
        onInitDone()
    }
    //endregion

    //region Obtaining poTokens
    override fun generatePoToken(identifier: String): String {
        Log.d(TAG, "generatePoToken() called with identifier $identifier")

        // Closed by an error since it was made (e.g. its renderer was killed between two videos): no token would come, its owner
        // makes another generator
        initError?.let { throw it }

        val latch = CountDownLatch(1)
        lateinit var pot: String

        addPoTokenEmitter(identifier) {
            pot = it
            latch.countDown()
        }

        val u8Identifier = stringToU8(identifier)

        runOnMainThread {
            webView.evaluateJavascriptLegacy(
                """try {
                        poTokenU8 = obtainPoToken($u8Identifier)
                        poTokenU8String = ""
                        for (i = 0; i < poTokenU8.length; i++) {
                            if (i != 0) poTokenU8String += ","
                            poTokenU8String += poTokenU8[i]
                        }
                        $JS_INTERFACE.onObtainPoTokenResult("$identifier", poTokenU8String)
                        poTokenU8 = null
                        poTokenU8String = null
                    } catch (error) {
                        $JS_INTERFACE.onObtainPoTokenError("$identifier", error + "\n" + error.stack)
                    }""",
                null
            )
        }

        latch.await(10, TimeUnit.SECONDS)

        initError?.let { throw it }

        return pot
    }

    /**
     * Called by the JavaScript snippet from [generatePoToken] when an error occurs in calling the
     * JavaScript `obtainPoToken()` function.
     */
    @JavascriptInterface
    fun onObtainPoTokenError(identifier: String, error: String) {
        val msg = "onObtainPoTokenError: identifier=$identifier error=$error"
        Log.e(TAG, msg)
        onInitializationErrorCloseAndCancel(buildExceptionForJsError(msg))
    }

    /**
     * Called by the JavaScript snippet from [generatePoToken] with the original identifier and the
     * result of the JavaScript `obtainPoToken()` function.
     */
    @JavascriptInterface
    fun onObtainPoTokenResult(identifier: String, poTokenU8: String) {
        Log.d(TAG, "Generated poToken (before decoding): identifier=$identifier poTokenU8=$poTokenU8")
        val poToken = u8ToBase64(poTokenU8)

        Log.d(TAG, "Generated poToken: identifier=$identifier poToken=$poToken")
        popPoTokenEmitter(identifier)?.invoke(poToken)
    }

    //endregion

    //region Handling multiple emitters
    /**
     * Adds the ([identifier], [emitter]) pair to the [poTokenEmitters] list. This makes it so that
     * multiple poToken requests can be generated invparallel, and the results will be notified to
     * the right emitters.
     */
    private fun addPoTokenEmitter(identifier: String, emitter: (String) -> Unit) {
        synchronized(poTokenEmitters) {
            poTokenEmitters.add(Pair(identifier, emitter))
        }
    }

    /**
     * Extracts and removes from the [poTokenEmitters] list a [SingleEmitter] based on its
     * [identifier]. The emitter is supposed to be used immediately after to either signal a success
     * or an error.
     */
    private fun popPoTokenEmitter(identifier: String): ((String) -> Unit)? {
        return synchronized(poTokenEmitters) {
            poTokenEmitters.indexOfFirst { it.first == identifier }.takeIf { it >= 0 }?.let {
                poTokenEmitters.removeAt(it).second
            }
        }
    }

    /**
     * Clears [poTokenEmitters] and returns its previous contents. The emitters are supposed to be
     * used immediately after to either signal a success or an error.
     */
    private fun popAllPoTokenEmitters(): List<Pair<String, (String) -> Unit>> {
        return synchronized(poTokenEmitters) {
            val result = poTokenEmitters.toList()
            poTokenEmitters.clear()
            result
        }
    }
    //endregion

    //region Utils
    /**
     * Makes a POST request to [url] with the given [data] by setting the correct headers. Calls
     * [onInitializationErrorCloseAndCancel] in case of any network errors and also if the response
     * does not have HTTP code 200, therefore this is supposed to be used only during
     * initialization. Calls [handleResponseBody] with the response body if the response is
     * successful. The request is performed in the background and a disposable is added to
     * [disposables].
     *
     * @param step which of BotGuard's requests it is (see the STEP_ constants), told with its host when it fails
     */
    private fun makeBotguardServiceRequest(
        step: String,
        url: String,
        data: String?,
        headers: Map<String, String> = emptyMap()
    ): String? = botGuardRequest(step, url) {
        val response = OkHttpManager.instance().doRequest(
            url,
            mapOf(
                // replace the downloader user agent
                "User-Agent" to USER_AGENT,
                "Accept" to "application/json",
                "Content-Type" to "application/json+protobuf",
                "x-goog-api-key" to GOOGLE_API_KEY,
                "x-user-agent" to "grpc-web-javascript/0.1",
            ) + headers,
            data,
            null
        )

        val httpCode = response.code

        if (httpCode != 200) {
            // Told with the request it answered, e.g. "http_429, GenerateIT www.youtube.com" (see describePoTokenFailure)
            onInitializationErrorCloseAndCancel(BotGuardRequestException(describeRequest(step, url), responseCodeException(response)))
            // Its body isn't read as an answer: an error's may be an array too, which GenerateIT's caller would tell as "no integrity
            // token" in place of this one
            response.close()
            return@botGuardRequest null
        }

        if (response.body == null) {
            onInitializationErrorCloseAndCancel(PoTokenException("Response body is empty. Response code: $httpCode"))
        }

        response.body?.string()
    }

    /**
     * One of BotGuard's requests, said to be going on while it runs (see request). One that fails on its connection throws a
     * BotGuardRequestException that names it, e.g. "interpreter www.google.com": its failure alone ("TLS failed") didn't say which of
     * them failed (EV8S1ENN, N888ND4C, see describePoTokenFailure).
     *
     * @param step see the STEP_ constants
     * @param describeSource where its answer came from when it wasn't the network, null for the network
     */
    private fun <T> botGuardRequest(step: String, url: String, describeSource: () -> String? = { null }, block: () -> T): T {
        val name = describeRequest(step, url)
        request = name
        val startMs = SystemClock.elapsedRealtime()
        // What connections it takes, for one that's slow or fails: N71QMDHZ's interpreter took 10 s, and nothing told whether one
        // connection hung or several were tried
        val connection = CallConnection()
        val previousConnection = connection.enter()
        requestConnection = connection
        var isFailed = true

        try {
            val result = block()
            isFailed = false
            return result
        } catch (e: Exception) {
            // Not only OkHttpManager's IllegalStateException: an IOException of the body's read too
            throw if (ConnectionErrors.isConnectionError(e)) BotGuardRequestException(name, e) else e
        } finally {
            connection.exit(previousConnection)
            request = null
            requestConnection = null
            val ms = SystemClock.elapsedRealtime() - startMs
            val source = describeSource() ?: if (isFailed || ms >= SLOW_REQUEST_MS) connection.describe() else null
            // Its time, for the generator's moment (see steps)
            steps.add("$name $ms ms" + (if (source != null) " ($source)" else "") + if (isFailed) ", failed" else "")
        }
    }

    /**
     * BotGuard's steps so far (see steps), the request still going among them, null for none
     */
    private fun describeSteps(): String? {
        val going = request?.let { name -> "$name still going" + (requestConnection?.let { " (${it.describe()})" } ?: "") }
        val told = synchronized(steps) { steps.toList() } + listOfNotNull(going)

        return if (told.isEmpty()) null else told.joinToString(", ")
    }

    /**
     * E.g. "interpreter www.google.com"
     */
    private fun describeRequest(step: String, url: String): String = "$step ${url.toHttpUrlOrNull()?.host ?: url}"

    /**
     * What a method the page's script calls threw is the init error. Thrown back into the WebView, it was only "Error invoking
     * downloadAndRunBotguard: Java exception was raised during method invocation" (FARAJV5R #60), whatever failed: e.g. a request
     * that couldn't connect, which OkHttpManager throws with its IOException as the cause. An error told before (e.g. a response
     * code) is kept: what failed after it followed from it.
     */
    private inline fun keepInitError(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Log.e(TAG, "Initialization failed: $e")

            if (initError == null) {
                // A request that couldn't connect is the network's, not the WebView's: the variant isn't switched for it, and the
                // fix of the video knows it. Anything else is told as before, with what failed as its cause. A BotGuard request's
                // names it (see botGuardRequest).
                onInitializationErrorCloseAndCancel(if (ConnectionErrors.isConnectionError(e)) e
                    else BadWebViewException("${e::class.simpleName}: ${e.message}", e))
            }
        }
    }

    /**
     * Handles any error happening during initialization, releasing resources and sending the error
     * to [generatorEmitter].
     */
    private fun onInitializationErrorCloseAndCancel(error: Throwable) {
        initError = error
        // The tokens being made wake now and throw the error (see generatePoToken), not when their wait runs out: e.g. a renderer
        // that died while one was made
        popAllPoTokenEmitters().forEach { (_, emitter) -> emitter("") }
        runOnMainThread {
            close()
            // throw error
            onInitDone()
        }
    }

    /**
     * Releases all [webView] and [disposables] resources.
     */
    @MainThread
    override fun close() {
        if (isClosed) {
            return
        }

        isClosed = true
        webView.destroyBotGuard(isRendererGone)
    }
    //endregion

    companion object : PoTokenGenerator.Factory {
        private val TAG = TvPoTokenWebView4::class.simpleName
        // Public API key used by BotGuard, which has been got by looking at BotGuard requests
        private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw" // NOSONAR
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        /**
         * BotGuard runs as, and its requests send, the TV client's own user agent: the one its player requests and its streams send.
         * Run as a Mac desktop one (Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36(KHTML, like Gecko)), BotGuard
         * made a weaker token one time in three (128 characters, not 124), which SABR's server held as pending attestation on some
         * videos: a minute of media, then none (51AQC7FS, BQ0MY38T). As the TV client, every token was 120 characters and attested
         * (the emulator, 2026-11-16, 0IJSLGVTLWs: 0 of 18 starts pending, against 6 of 19).
         */
        internal val USER_AGENT: String = DefaultHeaders.APP_USER_AGENT
        private const val JS_INTERFACE = "PoTokenWebView"
        private const val BASE_URL = "https://jnn-pa.googleapis.com"
        /**
         * BotGuard's requests, in the order they're made (see botGuardRequest): the challenge (from /att/get, else from the homepage),
         * the interpreter's script it names, and the integrity token once BotGuard ran
         */
        private const val STEP_ATT_GET = "att/get"
        private const val STEP_HOMEPAGE = "homepage"
        private const val STEP_INTERPRETER = "interpreter"
        private const val STEP_GENERATE_IT = "GenerateIT"
        /**
         * Of the generator getting ready: BotGuard's requests and its run
         */
        private const val INIT_TIMEOUT_SEC = 20L
        /**
         * Of the poToken's stage: how its generator got ready (see describeInit)
         */
        private const val STAGE_INIT = "generator"
        /**
         * A wait for the request key this long or longer is one of BotGuard's steps (see steps)
         */
        private const val KEY_WAIT_TOLD_MS = 50L
        /**
         * A BotGuard request this long or longer tells its connections (see botGuardRequest)
         */
        private const val SLOW_REQUEST_MS = 1_000L

        /**
         * E.g. "main thread after 120 ms, WebView 4210 ms, BotGuard 5810 ms": the wait for the main thread, the WebView's making on it
         * (Chromium's first init in a process) and BotGuard's run after it (its requests and its script). PHWFHRH5: the warm-up's
         * poToken took 5.5-6.1 s, and nothing told the WebView's part from BotGuard's, where the first run's WebView init alone held the
         * main thread past the ANR limit. Times -1 for not reached.
         */
        @JvmStatic
        @JvmOverloads
        internal fun describeInit(postedMs: Long, webViewStartMs: Long, webViewEndMs: Long, nowMs: Long, steps: String? = null): String {
            if (webViewStartMs < 0) {
                return "main thread didn't run it in ${nowMs - postedMs} ms"
            }

            val waited = "main thread after ${webViewStartMs - postedMs} ms"

            if (webViewEndMs < 0) {
                return "$waited, WebView still being made after ${nowMs - webViewStartMs} ms"
            }

            // BotGuard's own steps after it (see steps), e.g. "BotGuard 5810 ms (att/get www.youtube.com 420 ms, interpreter
            // www.google.com 3900 ms, run 800 ms, GenerateIT www.youtube.com 610 ms)"
            return "$waited, WebView ${webViewEndMs - webViewStartMs} ms, BotGuard ${nowMs - webViewEndMs} ms" +
                    if (steps != null) " ($steps)" else ""
        }

        override fun newPoTokenGenerator(context: Context): PoTokenGenerator = newPoTokenGenerator(context, { REQUEST_KEY }, null)

        /**
         * @param requestKey BotGuard request key (web and TV clients have different ones), got when GenerateIT needs it
         * @param presetChallenge ready to use challenge JSON (with `bgChallenge`). Null - fetch the web one.
         * @param attClient used only when [presetChallenge] is null: fetch the challenge (program) from /att/get for this client
         */
        fun newPoTokenGenerator(
            context: Context, requestKey: () -> String, presetChallenge: String?, attClient: AppClient? = null
        ): PoTokenGenerator {
            // Not a broken WebView: made again with the app in front
            checkNotInBackground()

            if (hasThermalServiceBug(context)) {
                throw BadWebViewException("ThermalService isn't available")
            }

            if (hasUsbServiceBug(context)) {
                throw BadWebViewException("Usb service isn't available")
            }

            val latch = CountDownLatch(1)

            // Made on the main thread: read here once the wait ends, which may be before the main thread got to it
            val potWvRef = AtomicReference<TvPoTokenWebView4?>()
            // The wait ran out, on the main thread: the generator made after is closed at once (see below)
            val isTimedOut = AtomicBoolean()
            var initError: Throwable? = null

            // When the main thread began and ended making the WebView (see describeInit)
            val postedMs = SystemClock.elapsedRealtime()
            val webViewStartMs = AtomicLong(-1)
            val webViewEndMs = AtomicLong(-1)

            val make = Runnable make@{
                if (isTimedOut.get()) {
                    return@make
                }

                webViewStartMs.set(SystemClock.elapsedRealtime())
                val potWv = try {
                    TvPoTokenWebView4(context, requestKey, presetChallenge, attClient) { latch.countDown() }
                } catch (e: Throwable) {
                    initError = BadWebViewException("${e::class.simpleName}: ${e.message}")
                    latch.countDown()
                    return@make
                } finally {
                    webViewEndMs.set(SystemClock.elapsedRealtime())
                }
                potWvRef.set(potWv)
                potWv.loadHtmlAndObtainBotguard(context)
            }

            // The warm-up's, which nobody waits for: once the main thread is idle, not between the browse screen's input and drawing.
            // PHWFHRH5 #1: made 47 s into a first launch, its Chromium init held the input past the ANR limit.
            if (FormatInfoWrapper.isPoTokenWarmUp()) runOnMainThreadWhenIdle(make) else runOnMainThread(make)

            val completed = latch.await(INIT_TIMEOUT_SEC, TimeUnit.SECONDS)
            // The WebView's making apart from BotGuard's run, in the poToken's stage (see PoTokenGate#timePoToken)
            FetchStages.mark(STAGE_INIT, describeInit(postedMs, webViewStartMs.get(), webViewEndMs.get(), SystemClock.elapsedRealtime(),
                potWvRef.get()?.describeSteps()))

            initError?.let { throw it }
            val potWv = potWvRef.get()
            potWv?.initError?.let { throw it }

            if (!completed || potWv == null) {
                // Not ready in its time: closed, on the main thread as it was made. Nothing held it once this threw, and BotGuard done
                // late closes nothing: its WebView and renderer (about 49 MB on a Fire TV Stick) stayed for the rest of the process.
                runOnMainThread {
                    isTimedOut.set(true)
                    potWvRef.get()?.close()
                }

                val timeout = PoTokenException("${TAG}: failed to initialize within the specified time")
                // A BotGuard request still going: no answer came in the generator's time, as on a connection that times out (N888ND4C:
                // three starts waited the 20 s for it)
                val request = potWv?.request
                throw if (request != null) BotGuardRequestException(request, timeout, isUnanswered = true) else timeout
            }

            return potWv
        }
    }
}