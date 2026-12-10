package com.liskovsoft.youtubeapi.search.v2

import android.net.Uri
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.locale.LocaleManager
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.common.models.gen.ItemWrapper
import com.liskovsoft.youtubeapi.common.models.gen.getChannelName
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SearchContinuationMediaGroup
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SearchSectionMediaGroup
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.WrapperMediaItem
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResultContinuation
import com.liskovsoft.youtubeapi.search.SearchApiHelper
import com.liskovsoft.youtubeapi.search.v2.gen.SearchResult
import com.liskovsoft.youtubeapi.search.v2.gen.SearchTags
import com.liskovsoft.youtubeapi.search.v2.gen.getSections
import retrofit2.Call
import java.util.concurrent.ConcurrentHashMap

private val TAG = SearchService2::class.simpleName

internal open class SearchService2 {
    private val mSearchApi: SearchApi = RetrofitHelper.create(SearchApi::class.java)
    private val mSearchApi2: SearchApi2 = RetrofitHelper.create(SearchApi2::class.java)
    private val mAppService = AppService.instance()
    // The delete links of the account's own searches, by tag, from the suggestions loaded so far
    private val mDeleteUrls = ConcurrentHashMap<String, String>()

    open fun getSearch(searchText: String?): List<MediaGroup>? {
        return getSearch(searchText, -1)
    }

    open fun getSearch(searchText: String?, options: Int): List<MediaGroup>? {
        val wrapper: Call<SearchResult?> =
            mSearchApi.getSearchResult(SearchApiHelper.getSearchQuery(searchText, options), mAppService.visitorData)
        // NOTE: a Call is single-shot. Retrofit's OkHttpCall.execute() sets executed=true before
        // dispatching, so reusing the same instance makes the anonymous retry throw
        // IllegalStateException("Already executed.") instead of falling back. clone() gives a fresh one.
        val searchResult = RetrofitHelper.get(wrapper) ?: RetrofitHelper.get(wrapper.clone(), false)


        if (searchResult == null) {
            Log.e(TAG, "Empty search result for text %s", searchText)
        }

        return searchResult?.getSections()?.mapNotNull { it?.let { SearchSectionMediaGroup(it) } }
    }

    /**
     * The names of the channels a channel search finds (the first page).<br/>
     * Signed out, so the query stays out of the account's search history. Not overridden by the wrapper,
     * so it stays out of the app's one too.
     * @return null when the search failed
     */
    fun getChannelNames(query: String?): List<String>? {
        return getChannelSearchItems(query)?.mapNotNull { it.getChannelName() }
    }

    /**
     * The channels a channel search finds (the first page), each with its name, id and avatar.<br/>
     * Signed out, as [getChannelNames].
     * @return null when the search failed
     */
    fun getChannels(query: String?): List<MediaItem>? {
        return getChannelSearchItems(query)?.filter { it.getChannelName() != null }?.map { WrapperMediaItem(it) }
    }

    /**
     * The items of the first page of a signed-out channel search
     * @return null when the search failed
     */
    private fun getChannelSearchItems(query: String?): List<ItemWrapper>? {
        val wrapper: Call<SearchResult?> =
            mSearchApi.getSearchResult(SearchApiHelper.getSearchQuery(query, SearchOptions.TYPE_CHANNEL), mAppService.visitorData)
        val searchResult = RetrofitHelper.get(wrapper, false)

        if (searchResult == null) {
            Log.e(TAG, "Empty channel search result for text %s", query)
            return null
        }

        return searchResult.getSections()?.flatMap { it?.itemWrappers ?: emptyList() }?.filterNotNull() ?: emptyList()
    }

    /**
     * Method uses results from the [.getSearch] call
     * @return video items
     */
    fun continueSearch(nextSearchPageKey: String?): MediaGroup? {
        if (nextSearchPageKey == null) {
            Log.e(TAG, "Can't get next search page. Next search key is empty.")
            return null
        }

        val wrapper: Call<WatchNextResultContinuation?>? =
            mSearchApi.continueSearchResult(SearchApiHelper.getContinuationQuery(nextSearchPageKey))
        val searchResult = RetrofitHelper.get(wrapper)

        if (searchResult == null) {
            Log.e(TAG, "Empty next search page result for key %s", nextSearchPageKey)
        }

        return searchResult?.let { SearchContinuationMediaGroup(it) }
    }

    open fun getSearchTags(searchText: String?): List<String>? {
        var country: String? = null
        val language: String? = null

        val localeManager = LocaleManager.instance()
        country = localeManager.country

        // fix empty popular searches (country and language should match or use only country)
        //language = localeManager.getLanguage();
        return getSearchTags(searchText, null, country, language)
    }

    private fun getSearchTags(searchText: String?, suggestToken: String?, country: String?, language: String?): List<String>? {
        var searchText = searchText
        if (searchText == null) {
            searchText = ""
        }

        val wrapper: Call<SearchTags?>? =
            mSearchApi2.getSearchTags(
                searchText,
                suggestToken,
                country,
                language
            )
        val searchTags = RetrofitHelper.get<SearchTags?>(wrapper)

        searchTags?.deleteUrls?.forEach { addDeleteUrl(it) }

        if (searchTags != null && searchTags.searchTags != null) {
            return searchTags.searchTags
        }

        return null
    }

    private fun addDeleteUrl(deleteUrl: String?) {
        if (deleteUrl == null) {
            return
        }

        val tag = Uri.parse(toAbsoluteUrl(deleteUrl)).getQueryParameter("delq")

        if (tag != null) {
            mDeleteUrls[tag] = deleteUrl
        }
    }

    private fun toAbsoluteUrl(url: String): String {
        return if (url.startsWith("http")) url else SearchApi2.DELETE_URL_BASE + url
    }

    open fun clearSearchHistory() {
        // NOP
    }

    /**
     * Removes the tag from the account's search history: the suggestions bring it back otherwise
     */
    open fun removeTag(tag: String?) {
        if (tag == null) {
            return
        }

        val deleteUrl = mDeleteUrls.remove(tag) ?: mDeleteUrls.entries.firstOrNull { it.key.equals(tag, ignoreCase = true) }?.let { mDeleteUrls.remove(it.key) }

        if (deleteUrl == null) {
            Log.d(TAG, "No delete link for the tag: not in the account's search history")
            return
        }

        RetrofitHelper.get(mSearchApi2.deleteSearchTag(toAbsoluteUrl(deleteUrl)))
    }
}