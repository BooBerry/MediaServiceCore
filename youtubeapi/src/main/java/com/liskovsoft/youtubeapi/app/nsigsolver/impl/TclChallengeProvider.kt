package com.liskovsoft.youtubeapi.app.nsigsolver.impl

import com.eclipsesource.v8.V8
import com.eclipsesource.v8.V8Value
import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.youtubeapi.app.nsigsolver.common.CacheService
import com.liskovsoft.youtubeapi.app.nsigsolver.common.CachedData
import com.liskovsoft.youtubeapi.app.nsigsolver.common.loadScript
import com.liskovsoft.youtubeapi.app.nsigsolver.common.withLock
import com.liskovsoft.youtubeapi.videoinfo.V2.FetchStages
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Solves the n-parameter challenge for TCL-flavored players (tv-player-*-tcl.vflset), whose
 * n-function has a different call shape than the regular web/TV player and isn't recognized by
 * the generic (yt-dlp ejs) [V8ChallengeProvider].
 *
 * Unlike the regular player, the TCL n-function is invoked with a full URL object (it mutates the
 * "n" query param in place) rather than the bare n-param string — [solveN] hides that behind the
 * same bare-nParam contract the rest of the codebase uses, by wrapping/unwrapping a synthetic
 * placeholder URL.
 *
 * The runtime is kept between the solves with the player's n-function loaded, so a video only runs its own challenges. Its player
 * is replaced when the url changes (YouTube rotated the build), and the one preprocessed earlier is used only when it was made under
 * this solverVersion: by scripts whose output these ones still load.
 */
internal object TclChallengeProvider {
    private val tag = TclChallengeProvider::class.simpleName
    private const val libPrefix = "nsigsolver/"
    private val libFilenames = listOf(
        "${libPrefix}polyfill.js",
        "${libPrefix}meriyah-6.1.4.min.js",
        "${libPrefix}astring-1.9.0.min.js",
        "${libPrefix}tcl.solver.js"
    )
    private val solverOutputType = object : TypeToken<SolverOutput>() {}.type
    @Volatile
    private var v8Runtime: V8? = null
    /**
     * Of the player whose n-function the runtime has, null when it has none
     */
    @Volatile
    private var loadedPlayerUrl: String? = null
    /**
     * Of the loaded player, preprocessed from its source. It's cached once it solves.
     */
    private var pendingPreprocessed: String? = null
    /**
     * A challenge reached a function pruned from the preprocessed player (see tcl.solver.js, pruneExtract): the players preprocessed
     * from now on, in this run, are whole. The one that was pruned is preprocessed again at once (see solveSync).
     */
    @Volatile
    private var isPruningOff = false
    /**
     * The error the solver's last run gave, null for none (see runSolver). Read under v8Lock, as it's set.
     */
    private var lastSolverError: String? = null
    private val v8Lock = Any()
    /**
     * One player preprocessed ahead at a time (see preprocessAhead)
     */
    private val aheadLock = Any()
    /**
     * A player preprocessed ahead of its load (see preprocessAhead): its url and its preprocessed one, taken by its load. Not in the
     * cache till a solve went by it, as one just preprocessed isn't: the cache has one player, the one in use's.
     */
    private val aheadPlayer = AtomicReference<Pair<String, String>?>()
    private const val cacheSection = "tcl-challenge-solver"
    /**
     * A player's load, in the stages of the fetch that waits for it (see FetchStages): the runtime made with the solver's scripts, the
     * player's source preprocessed by them (its download is a stage of its own, see PlayerDownload), and its n-function made from that
     */
    const val STAGE_V8_START = "V8 start"
    const val STAGE_PREPROCESS = "player preprocess"
    const val STAGE_N_FUNCTION_LOAD = "n-function load"
    /**
     * Where the n-function loaded was preprocessed: before (the cache), or just now
     */
    const val LOADED_FROM_CACHE = "cache"
    const val LOADED_FROM_PREPROCESSED = "preprocessed"
    const val LOADED_FROM_AHEAD = "preprocessed ahead"
    private const val FAILED = "failed"
    /**
     * Preprocessed players kept: the new one, and the one that stood in for it (see storePreprocessed)
     */
    private const val KEPT_PLAYERS = 2
    /**
     * Thrown by a function pruned from the preprocessed player, should a challenge reach it (see tcl.solver.js, PRUNED_MARK)
     */
    private const val PRUNED_MARK = "tcl-pruned"
    /**
     * Set by a function pruned as it throws: a throw caught in the player leaves only this (see tcl.solver.js, PRUNED_GLOBAL)
     */
    private const val PRUNED_GLOBAL = "tclPrunedReached"
    /**
     * Of the runtime: where a player's source, and its preprocessed one, are put for a script, not in it (see runV8With)
     */
    private const val SOURCE_GLOBAL = "tclPlayerSource"
    private const val PREPROCESSED_GLOBAL = "tclPreprocessedPlayer"
    /**
     * Of what the solver scripts make of a player: one preprocessed under another version (e.g. before the app was updated) is
     * preprocessed again. Changed by hand, and only by a change of the scripts that leaves what they made before unusable (see
     * tcl.solver.js): one that leaves it working keeps the players preprocessed already, a preprocess of 10-100 s on a TV each.<br/>
     * The sha1 of the scripts it was till 2026-11-22, unchanged since 2026-10-17: the players cached by the versions before keep loading.
     */
    private const val solverVersion = "992072fc2ff7835a1a6258a974bce5847b83becd"
    /**
     * Each solve makes a new n-function from the loaded player, like the solves that had a runtime of their own
     */
    private const val solveFunctionScript = """
        var tclSolveLoaded = function (challenges) {
            try {
                var nFunction = tclNFunctionFactory();
                var results = {};
                for (var i = 0; i < challenges.length; i++) {
                    results[challenges[i]] = nFunction(challenges[i]);
                }
                // A pruned function ran, its throw caught in the player: the n's it gave may be wrong (see tcl.solver.js)
                if (globalThis.$PRUNED_GLOBAL) {
                    delete globalThis.$PRUNED_GLOBAL;
                    return { type: "error", error: "$PRUNED_MARK" };
                }
                return { type: "result", results: results };
            } catch (error) {
                return { type: "error", error: error instanceof Error ? error.message + "\n" + error.stack : "" + error };
            }
        };
        "";
    """

    /**
     * @param timings of a player's preprocess, in ms: parse, extract, compile and prune (null when not pruned), see tcl.solver.js
     */
    private data class SolverOutput(val type: String?, val results: Map<String, String>?, val error: String?, val preprocessed_player: String?,
                                    val timings: Map<String, Double?>?)

    /**
     * Where the loaded player came from
     */
    private enum class PlayerSource { KEPT, CACHE, PLAYER_CODE }

    /**
     * @param playerUrl the TCL player's url (cache key)
     * @param playerCode the TCL player's JS source. Only read when its preprocessed n-function isn't loaded or cached.
     * @param nParams bare n-parameter values (as seen in a stream url's "n" query param)
     * @return map from each input nParam to its decoded value, or null for one that failed
     */
    fun solveN(playerUrl: String, playerCode: () -> String?, nParams: List<String>): Map<String, String?> {
        if (nParams.isEmpty()) {
            return emptyMap()
        }

        // n-params are opaque URL-safe tokens; wrap each in a throwaway url so the TCL
        // n-function (which expects a real URL object, not a bare string) has something valid
        // to parse. The wrapper's own shape doesn't matter beyond being a well-formed https url.
        val challengeByParam = nParams.distinct().associateWith { "https://www.youtube.com/videoplayback?n=$it" }

        val results = synchronized(v8Lock) {
            solveSync(playerUrl, playerCode, challengeByParam.values.toList())
        } ?: return nParams.associateWith { null }

        return nParams.associateWith { param -> results[challengeByParam[param]] }
    }

    /**
     * The player's n-function is loaded (see prepare): a solve runs only its challenges
     */
    fun isPrepared(playerUrl: String): Boolean = v8Runtime != null && loadedPlayerUrl == playerUrl

    /**
     * Loads the player's n-function ahead of the first solve (e.g. while the user browses)
     */
    fun prepare(playerUrl: String, playerCode: () -> String?) {
        synchronized(v8Lock) {
            solveSync(playerUrl, playerCode, emptyList())
        }
    }

    /**
     * Once more when it fails, from the player's source: the player loaded may be stale (kept from a solve before, or
     * preprocessed earlier)
     */
    private fun solveSync(playerUrl: String, playerCode: () -> String?, challenges: List<String>): Map<String, String>? {
        try {
            val source = loadPlayer(playerUrl, playerCode) ?: return null

            solveLoaded(challenges)?.let { return it.also { storePreprocessed(playerUrl) } }

            // A challenge reached a pruned function: the player is preprocessed again whole, even one just preprocessed (pruned), and
            // the ones after it are whole too
            val isPrunedReached = lastSolverError?.contains(PRUNED_MARK) == true

            if (isPrunedReached) {
                Log.e(tag, "A TCL n-function challenge reached a pruned function: the player is preprocessed whole")
                isPruningOff = true
            }

            invalidate()

            if (source == PlayerSource.PLAYER_CODE && !isPrunedReached) {
                return null
            }

            loadPlayer(playerUrl, playerCode) ?: return null

            solveLoaded(challenges)?.let { return it.also { storePreprocessed(playerUrl) } }
        } catch (e: Exception) {
            Log.e(tag, "TCL n-function solve failed: ${e.message}")
        }

        invalidate()

        return null
    }

    /**
     * The player is loaded from where it is already: the runtime, else the cache, else its source. Null when it can't be.
     */
    private fun loadPlayer(playerUrl: String, playerCode: () -> String?): PlayerSource? {
        if (v8Runtime != null && loadedPlayerUrl == playerUrl) {
            return PlayerSource.KEPT
        }

        disposeRuntime()

        val cached = CacheService.load(cacheSection, getCacheKey(playerUrl))?.takeIf { it.version == solverVersion }?.code

        if (cached != null) {
            if (timeLoad(LOADED_FROM_CACHE, playerUrl) { loadNFunction(playerUrl, cached) }) {
                return PlayerSource.CACHE
            }

            // It doesn't load (e.g. it's broken)
            CacheService.clear(cacheSection)
        }

        takeAheadPlayer(playerUrl)?.let { ahead ->
            if (timeLoad(LOADED_FROM_AHEAD, playerUrl) { loadNFunction(playerUrl, ahead) }) {
                // Stored once a solve went by it (see storePreprocessed). Failing, it's preprocessed again from its source.
                pendingPreprocessed = ahead
                return PlayerSource.CACHE
            }
        }

        val preprocessed = preprocess(playerCode) ?: return null

        if (!timeLoad(LOADED_FROM_PREPROCESSED, playerUrl) { loadNFunction(playerUrl, preprocessed) }) {
            return null
        }

        pendingPreprocessed = preprocessed

        return PlayerSource.PLAYER_CODE
    }

    private fun preprocess(playerCode: () -> String?): String? {
        val code = playerCode() ?: return null.also { Log.e(tag, "No TCL player source to solve with") }

        initRuntime()

        val span = FetchStages.begin(STAGE_PREPROCESS)
        var preprocessed: String? = null
        var timings: Map<String, Double?>? = null

        try {
            val output = runSolver(SOURCE_GLOBAL, code, preprocessScript())

            if (output != null) {
                preprocessed = takeGlobalString(PREPROCESSED_GLOBAL)
                timings = output.timings
            }
        } finally {
            // Its size says whether it was pruned: about a quarter of a whole one. Where its time went: NP7D1G20's first run took
            // 18.4 s, and nothing told whether the parse, the extract or the prune.
            span.end(if (preprocessed != null) "${preprocessed.length / 1024} KB${describeTimings(timings)}" else FAILED)
        }

        return preprocessed
    }

    /**
     * Of a preprocess's steps (see tcl.solver.js), e.g. ", parse 9.1 s, extract 6.0 s, compile 0.2 s, prune 3.1 s": empty for none
     */
    private fun describeTimings(timings: Map<String, Double?>?): String {
        if (timings == null) {
            return ""
        }

        val result = StringBuilder()

        for (step in listOf("parse", "extract", "compile", "prune")) {
            val ms = timings[step] ?: continue
            result.append(", ").append(step).append(' ').append(String.format(Locale.US, "%.1f s", ms / 1_000))
        }

        return result.toString()
    }

    /**
     * The source goes in, and the preprocessed player comes out, as globals of the runtime, not in the script or its output (see
     * runV8With). In a function: nothing else of the run stays in the runtime's globals, holding on to the source. Pruned to the
     * functions the n-function runs (see tcl.solver.js, pruneExtract), unless a challenge reached a pruned one.
     */
    private fun preprocessScript(): String {
        val request = mapOf(
            "type" to "player",
            "challenges" to emptyList<String>(),
            "output_preprocessed" to true,
            "prune" to !isPruningOff
        )

        return """
                var $PREPROCESSED_GLOBAL;
                (function () {
                    var request = ${Gson().toJson(request)};
                    request.player = $SOURCE_GLOBAL;
                    var output = tclSolver(request);
                    $PREPROCESSED_GLOBAL = output.preprocessed_player;
                    delete output.preprocessed_player;
                    return JSON.stringify(output);
                })();
            """
    }

    /**
     * A new player preprocessed ahead of its load, in a runtime of its own: the solves go on with the player loaded meanwhile, and its
     * load takes it (see aheadPlayer, AppServiceCoreCached#preparePlayerDataRefresh). A fetch waited 2.3 s for a refresh that held its
     * lock 8.4 s into the load of a new player (BG2Y27G3), and a TCL TV took about 100 s to preprocess one (QJVVSYS7). Not when it's
     * loaded, cached or preprocessed ahead already. Never throws.
     */
    fun preprocessAhead(playerUrl: String, playerCode: () -> String?) {
        try {
            synchronized(aheadLock) {
                if (isReady(playerUrl)) {
                    return
                }

                val code = playerCode() ?: return
                val preprocessed = preprocessInOwnRuntime(code) ?: return

                // Loaded meanwhile (e.g. by a fetch that came first): it has its own
                if (!isReady(playerUrl)) {
                    aheadPlayer.set(playerUrl to preprocessed)
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "Can't preprocess the TCL player ahead: ${e.message}")
        }
    }

    /**
     * Its n-function is loaded, or there to load without a preprocess (e.g. for a player to stand in for it, see
     * AppServiceCoreCached#getStandIn)
     */
    fun isReady(playerUrl: String): Boolean =
        (v8Runtime != null && loadedPlayerUrl == playerUrl) || aheadPlayer.get()?.first == playerUrl
                || CacheService.load(cacheSection, getCacheKey(playerUrl))?.version == solverVersion

    /**
     * The player preprocessed ahead (see preprocessAhead), null when it isn't this one. Taken once by its own load. Another player's
     * load leaves it: a stand-in loaded again (e.g. its solve failed, see AppServiceCoreCached#getStandIn) would throw away the new
     * player's preprocess, done again then in the swap, 20-100 s under the fetches' lock.
     */
    private fun takeAheadPlayer(playerUrl: String): String? {
        val ahead = aheadPlayer.getAndUpdate { if (it?.first == playerUrl) null else it } ?: return null

        return if (ahead.first == playerUrl) ahead.second else null
    }

    /**
     * Null when the solver fails
     */
    private fun preprocessInOwnRuntime(code: String): String? {
        // Read before the runtime is made: it's never left locked to this thread (see withLock)
        val stdin = constructCommonStdin()
        val runtime = V8.createV8Runtime()

        try {
            return runtime.withLock {
                it.executeStringScript(stdin)

                try {
                    it.add(SOURCE_GLOBAL, code)
                    val output: SolverOutput? = Gson().fromJson(it.executeStringScript(preprocessScript()), solverOutputType)

                    if (output?.type != "result") {
                        Log.e(tag, "TCL solver error ahead: ${output?.error}")
                        null
                    } else if (it.getType(PREPROCESSED_GLOBAL) == V8Value.STRING) {
                        it.getString(PREPROCESSED_GLOBAL)
                    } else {
                        null
                    }
                } finally {
                    it.addUndefined(SOURCE_GLOBAL)
                    it.addUndefined(PREPROCESSED_GLOBAL)
                }
            }
        } finally {
            runtime.withLock {
                it.release(false)
            }
        }
    }

    /**
     * The n-function made from the preprocessed player, in a fetch's stages: from the cache, or just preprocessed
     */
    private fun timeLoad(source: String, playerUrl: String, load: () -> Boolean): Boolean {
        val span = FetchStages.begin(STAGE_N_FUNCTION_LOAD)
        var isLoaded = false

        try {
            isLoaded = load()
        } finally {
            // Which player's n-function solves the fetch's n from now, e.g. "cache, player 7a1b2c3d": VS72V6KR #1-#3, TV's first SABR
            // request answered 403 in 60 ms after a decipher that loaded the stand-in and preprocessed the new player, and nothing told
            // which one solved its n
            val player = describePlayer(playerUrl)
            span.end((if (isLoaded) source else "$source, $FAILED") + (if (player != null) ", $player" else ""))
        }

        return isLoaded
    }

    /**
     * E.g. "player 7a1b2c3d", of its URL (/s/player/7a1b2c3d/...): null when the URL doesn't tell
     */
    private fun describePlayer(playerUrl: String): String? =
        playerUrl.substringAfter("/player/", "").substringBefore('/').takeIf { it.isNotEmpty() }?.let { "player $it" }

    private fun loadNFunction(playerUrl: String, preprocessed: String): Boolean {
        try {
            initRuntime()
            runV8With(PREPROCESSED_GLOBAL, preprocessed, "var tclNFunctionFactory = new Function($PREPROCESSED_GLOBAL);\n$solveFunctionScript")
        } catch (e: Exception) {
            Log.e(tag, "Cannot load the TCL n-function: ${e.message}")
            disposeRuntime()
            return false
        }

        loadedPlayerUrl = playerUrl

        return true
    }

    private fun solveLoaded(challenges: List<String>): Map<String, String>? {
        return runSolver("JSON.stringify(tclSolveLoaded(${Gson().toJson(challenges)}));")?.let { it.results ?: emptyMap() }
    }

    /**
     * Null when the solver fails
     */
    private fun runSolver(stdin: String): SolverOutput? = runSolver(null, null, stdin)

    /**
     * Null when the solver fails
     *
     * @param global of the runtime, holding the value while the script runs (see runV8With). Null for none.
     */
    private fun runSolver(global: String?, value: String?, stdin: String): SolverOutput? {
        lastSolverError = null

        val stdout = try {
            if (global != null && value != null) runV8With(global, value, stdin) else runV8(stdin)
        } catch (e: Exception) {
            Log.e(tag, "TCL n-function solve failed: ${e.message}")
            lastSolverError = e.message ?: e.javaClass.simpleName
            return null
        }

        val output: SolverOutput = try {
            Gson().fromJson(stdout, solverOutputType)
        } catch (e: JsonSyntaxException) {
            Log.e(tag, "Cannot parse TCL solver output: ${e.message}")
            lastSolverError = e.message ?: e.javaClass.simpleName
            return null
        }

        if (output.type == "error") {
            Log.e(tag, "TCL solver error: ${output.error}")
            lastSolverError = output.error ?: output.type
            return null
        }

        return output
    }

    private fun storePreprocessed(playerUrl: String) {
        val preprocessed = pendingPreprocessed ?: return
        pendingPreprocessed = null
        // The player before it too (see CacheService#storeKeepingLast): the one standing in for a new player is still a fetch's to load.
        // VS72V6KR 01:13:49: a click preprocessed the stand-in again (12.1 s), its entry dropped when the new player's was stored.
        CacheService.storeKeepingLast(cacheSection, getCacheKey(playerUrl), CachedData(preprocessed, solverVersion), KEPT_PLAYERS)
    }

    /**
     * After a failure: the runtime and the cached player may be stale (e.g. player build rotated)
     */
    private fun invalidate() {
        disposeRuntime()
        pendingPreprocessed = null
        CacheService.clear(cacheSection)
    }

    private fun getCacheKey(playerUrl: String) = "player:$playerUrl"

    private fun runV8(stdin: String): String {
        val runtime = v8Runtime ?: throw IllegalStateException("V8 runtime not initialized yet")
        return runtime.withLock {
            it.executeStringScript(stdin) ?: throw IllegalStateException("V8 runtime error: empty response")
        }
    }

    /**
     * The script, with a text of a few MB (a player's source, or its preprocessed one) in the runtime's global, let go after. Put in
     * the script as a JSON literal, it was copied twice on the Java heap (escaped, then into the script) and parsed by V8 as a literal:
     * on a low-RAM device with a new player, that load and the preprocess ran past 10 s each, the device starved meanwhile.
     */
    private fun runV8With(global: String, value: String, stdin: String): String {
        val runtime = v8Runtime ?: throw IllegalStateException("V8 runtime not initialized yet")
        return runtime.withLock {
            try {
                it.add(global, value)
                it.executeStringScript(stdin) ?: throw IllegalStateException("V8 runtime error: empty response")
            } finally {
                it.addUndefined(global)
            }
        }
    }

    /**
     * The text a script left in the runtime's global, let go of there. Null when it isn't one (e.g. the solver gave none).
     */
    private fun takeGlobalString(global: String): String? {
        val runtime = v8Runtime ?: return null
        return runtime.withLock {
            try {
                if (it.getType(global) == V8Value.STRING) it.getString(global) else null
            } finally {
                it.addUndefined(global)
            }
        }
    }

    private fun initRuntime() {
        if (v8Runtime != null) {
            return
        }

        FetchStages.time(STAGE_V8_START, null) {
            // Read before the runtime is made: it's never left locked to this thread (see withLock)
            val stdin = constructCommonStdin()
            v8Runtime = V8.createV8Runtime()
            runV8(stdin)
        }
    }

    private fun constructCommonStdin(): String {
        return """
        ${loadSolverScripts()}
        "";
        """
    }

    private fun loadSolverScripts() = loadScript(libFilenames, "Failed to read TCL challenge solver script")

    private fun disposeRuntime() {
        loadedPlayerUrl = null
        val runtime = v8Runtime ?: return
        v8Runtime = null
        runtime.withLock {
            it.release(false)
        }
    }
}
