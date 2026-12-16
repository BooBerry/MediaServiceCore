package com.liskovsoft.youtubeapi.app.nsigsolver.common

import com.liskovsoft.sharedutils.prefs.SharedPreferencesBase
import com.liskovsoft.youtubeapi.app.AppService
import java.lang.ref.WeakReference

internal class CacheError(message: String, cause: Exception? = null): Exception(message, cause)

internal data class CachedData(
    val code: String,
    val version: String? = null,
    val variant: String? = null
)

internal object CacheService {
    private const val PREF_NAME = "yt_cache_service2"
    private const val KEY_DELIM = "%KEY%"
    /**
     * Between the keys of the values kept, oldest first (see storeKeepingLast): a key is a URL, which has no line breaks
     */
    private const val ORDER_DELIM = "\n"
    private val prefs: MutableMap<String, WeakReference<SharedPreferencesBase>> = mutableMapOf()

    fun load(section: String, key: String): CachedData? {
        return loadFromStorage(section, key)
    }

    fun store(section: String, key: String, content: CachedData) {
        persistToStorage(section, key, content)
    }

    /**
     * As store, keeping the last `keep` values of the key's kind (the part of the key before ':', e.g. "player"), each in a file of its
     * own, and the section's other values: a new player's preprocess stored doesn't take the place of the one that stands in for it till
     * it's ready, which a fetch may still need. VS72V6KR 01:13:49: a click's fetch preprocessed the stand-in player again (12.1 s), its
     * preprocess dropped as the newer player's was stored (12.6 s, by a prefetch the click waited for), in a 39.3 s start.
     */
    fun storeKeepingLast(section: String, key: String, content: CachedData, keep: Int) {
        val prefs = getSharedPrefs(getPrefsName(section))
        val kind = key.substringBefore(":")
        val orderKey = "$kind${KEY_DELIM}order"
        val order = prefs.getString(orderKey, null)?.split(ORDER_DELIM)?.filter { it.isNotEmpty() && it != key }?.toMutableList()
            ?: mutableListOf()
        order.add(key)

        while (order.size > keep) {
            remove(prefs, order.removeAt(0))
        }

        val fileName = "${section}/$kind-${Integer.toHexString(key.hashCode())}"
        prefs.putString(getCodeKey(key), fileName)
        prefs.putString(getVersionKey(key), content.version)
        prefs.putString(getVariantKey(key), content.variant)
        prefs.putString(orderKey, order.joinToString(ORDER_DELIM))

        persistToCache(fileName, content.code)
    }

    /**
     * A value stored by storeKeepingLast, its file with it
     */
    private fun remove(prefs: SharedPreferencesBase, key: String) {
        prefs.getString(getCodeKey(key), null)?.let { removeFromCache(it) }
        prefs.putString(getCodeKey(key), null)
        prefs.putString(getVersionKey(key), null)
        prefs.putString(getVariantKey(key), null)
    }

    fun clear(section: String) {
        val prefs = getSharedPrefs(getPrefsName(section))
        prefs.clear()
    }

    private fun loadFromStorage(section: String, key: String): CachedData? {
        val prefs = getSharedPrefs(getPrefsName(section))

        val code: String? = prefs.getString(getCodeKey(key), null)
        val version: String? = prefs.getString(getVersionKey(key), null)
        val variant: String? = prefs.getString(getVariantKey(key), null)

        return loadFromCache(code)?.let { CachedData(it, version, variant) }
    }

    private fun persistToStorage(section: String, key: String, content: CachedData) {
        val prefs = getSharedPrefs(getPrefsName(section))

        prefs.clear() // free some RAM (one value per file)
        //prefs.putString(getCodeKey(key), content.code)
        val fileName = "${section}/${key.substringBefore(":")}"
        prefs.putString(getCodeKey(key), fileName)
        prefs.putString(getVersionKey(key), content.version)
        prefs.putString(getVariantKey(key), content.variant)

        persistToCache(fileName, content.code)
    }

    /**
     * From several threads at once (e.g. a fetch's, and the TCL player's and the translation languages' made ahead of it)
     */
    @Synchronized
    private fun getSharedPrefs(name: String): SharedPreferencesBase {
        // Use standalone prefs per section to preserve RAM
        return prefs[name]?.get() ?: SharedPreferencesBase(AppService.instance().context, name)
            .also {
                prefs[name] = WeakReference(it)
            }
    }

    private fun getCodeKey(key: String) = "$key${KEY_DELIM}code"
    private fun getVersionKey(key: String) = "$key${KEY_DELIM}version"
    private fun getVariantKey(key: String) = "$key${KEY_DELIM}variant"
    private fun getPrefsName(section: String) =
        if (section.contains("/"))
            throw CacheError("Slashes aren't allowed inside the pref name: $section")
        else "$PREF_NAME$KEY_DELIM$section"
}
