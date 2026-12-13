package com.liskovsoft.youtubeapi.next.v2

import com.liskovsoft.googlecommon.common.helpers.NextExchanges
import com.liskovsoft.mediaserviceinterfaces.data.DislikeData
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemMetadata
import com.liskovsoft.youtubeapi.app.AppService
import com.liskovsoft.youtubeapi.browse.v1.BrowseApiHelper
import com.liskovsoft.youtubeapi.channelgroups.ChannelGroupServiceImpl
import com.liskovsoft.youtubeapi.channelgroups.models.ItemImpl
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.MediaGroupOptions
import com.liskovsoft.youtubeapi.common.models.impl.mediagroup.SuggestionsGroup
import com.liskovsoft.youtubeapi.next.v2.gen.DislikesResult
import com.liskovsoft.youtubeapi.next.v2.gen.UnlocalizedTitleResult
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResult
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResultContinuation
import com.liskovsoft.youtubeapi.next.v2.gen.getDislikeCount
import com.liskovsoft.youtubeapi.next.v2.gen.getLikeCount
import com.liskovsoft.youtubeapi.next.v2.gen.isEmpty
import com.liskovsoft.youtubeapi.next.v2.impl.MediaItemMetadataImpl
import com.liskovsoft.youtubeapi.notifications.NotificationStorage
import com.liskovsoft.youtubeapi.service.YouTubeSignInService

internal open class WatchNextService {
    private companion object {
        /**
         * Why a /next refused as automated queries gave nothing (see getWatchNext): "HTTP 403" first, as code matches it
         */
        const val REFUSED_AS_AUTOMATED = "HTTP 403 automated queries"
    }

    private var mWatchNextApi = RetrofitHelper.create(WatchNextApi::class.java)
    private val mAppService = AppService.instance()

    fun getMetadata(videoId: String): MediaItemMetadata? {
        return getMetadata(videoId, null, 0)
    }

    fun getMetadata(item: MediaItem): MediaItemMetadata? {
        return getMetadata(item.videoId, item.playlistId, item.playlistIndex)
    }

    open fun getMetadata(videoId: String?, playlistId: String?, playlistIndex: Int): MediaItemMetadata? {
        return getMetadata(videoId, playlistId, playlistIndex, null)
    }

    open fun getMetadata(videoId: String?, playlistId: String?, playlistIndex: Int, playlistParams: String?): MediaItemMetadata? {
        val answer = NextExchanges.purpose(NextExchanges.PURPOSE_METADATA, videoId) {
            getWatchNext(videoId, playlistId, playlistIndex, playlistParams)
        }
        val watchNext = answer.result ?: return null

        if (videoId == null && watchNext.isEmpty()) {
            return null
        }

        return MediaItemMetadataImpl(watchNext).apply {
            channelId?.let {
                ChannelGroupServiceImpl.cachedChannel = ItemImpl(it, author, authorImageUrl)
                // Signed out, or answered without the account (see getWatchNext): its subscription says nothing of the account's, and
                // the one kept on the device is shown
                if (!YouTubeSignInService.instance().isSigned || answer.isSignedOut) {
                    isSubscribedOverrideItem = ChannelGroupServiceImpl.isSubscribed(it)
                    collaboratorList.forEach { collaborator ->
                        collaborator.isSubscribedOverride = ChannelGroupServiceImpl.isSubscribed(collaborator.getChannelId())
                    }
                } else {
                    if (isSubscribed != ChannelGroupServiceImpl.isSubscribed(it)) {
                        ChannelGroupServiceImpl.subscribe(isSubscribed, it, author, authorImageUrl)
                    }

                    // The Notifications kept on the device are the selected account's
                    if (YouTubeSignInService.instance().isSelectedAccountCall) {
                        notificationStateIndex?.let { index -> NotificationStorage.syncChannel(it, index) }
                    }
                }
            }
        }
    }

    fun continueGroup(mediaGroup: MediaGroup?): MediaGroup? {
        val nextKey = YouTubeHelper.extractNextKey(mediaGroup) ?: return null

        var continuation = NextExchanges.purpose(NextExchanges.PURPOSE_SUGGESTIONS) {
            continueWatchNext(BrowseApiHelper.getContinuationQuery(nextKey))
        }

        if (continuation == null || continuation.isEmpty()) {
            continuation = NextExchanges.purpose(NextExchanges.PURPOSE_SUGGESTIONS) {
                continueWatchNext(BrowseApiHelper.getContinuationQuery(nextKey), false)
            }
        }

        return SuggestionsGroup.from(continuation, mediaGroup)
    }

    fun getDislikeData(videoId: String?): DislikeData? {
        return getDislikesResult(videoId)?.let {
             object : DislikeData {
                 override fun getVideoId(): String? {
                     return it.id
                 }

                 override fun getLikeCount(): String? {
                     return it.getLikeCount()
                 }

                 override fun getDislikeCount(): String? {
                     return it.getDislikeCount()
                 }

                 override fun getViewCount(): Long {
                     return it.viewCount ?: 0
                 }
             }
        }
    }

    /**
     * The owners' channel handles (e.g. "@handle") -> their channel ids, the uploader first. A collaboration has one per channel.
     * Unlike [getMetadata] has no side effects.
     * @return null when none is found
     */
    fun getChannelHandles(videoId: String?): Map<String, String?>? {
        if (videoId == null) {
            return null
        }

        val watchNext = NextExchanges.purpose(NextExchanges.PURPOSE_CHANNEL_HANDLES, videoId) {
            getWatchNext(videoId, null, 0, null)
        }.result ?: return null

        return MediaItemMetadataImpl(watchNext).channelHandles.takeIf { it.isNotEmpty() }
    }

    fun getUnlocalizedTitle(videoId: String?): String? {
        return getUnlocalizedTitleResult(videoId)?.title
    }

    /**
     * @property isSignedOut answered without the account, the one with it refused (see getWatchNext)
     */
    private class WatchNextAnswer(val result: WatchNextResult?, val isSignedOut: Boolean = false)

    /**
     * Refused as automated queries with the account (Google's "Sorry" page, see NextRefusalProbes): asked once more without it, as the
     * web client's /next of the info cards is, which answered at once where the account's was refused (PEXG2QKG, 5 times). Else the
     * reason names the refusal: "HTTP 403 automated queries (www.youtube.com)", where a plain "HTTP 403" read as YouTube's own error.
     * YA5NJ51X: every metadata /next refused for two days, no autoplay, and Next did nothing.
     */
    private fun getWatchNext(videoId: String?, playlistId: String?, playlistIndex: Int, playlistParams: String?): WatchNextAnswer {
        val client = MediaGroupOptions.create(MediaGroup.TYPE_SUGGESTIONS).clientTV
        val query = WatchNextApiHelper.getWatchNextQuery(client, videoId, playlistId, playlistIndex, playlistParams)
        val visitorData = mAppService.visitorData
        val api = mWatchNextApi
        // As RetrofitHelper.get, its answer read for a refusal as automated queries
        val response = RetrofitHelper.getAuthResponse(api.getWatchNextResult(query, visitorData), true)

        NextRefusalProbes.probeIfRefused(response, videoId, { api.getWatchNextResult(query, visitorData) },
            { api.getWatchNextResult(query, visitorData, client.innerTubeName, client.clientVersion) })

        if (response == null || !NextRefusalProbes.isRefusedAsAutomated(response)) {
            return WatchNextAnswer(response?.body())
        }

        val reason = RetrofitHelper.withHost(REFUSED_AS_AUTOMATED, response.raw().request.url.host)

        if (RetrofitOkHttpHelper.getRequestAuthHeaders().isNotEmpty()) {
            val signedOut = RetrofitOkHttpHelper.callWithAuthHeaders(emptyMap()) {
                NextExchanges.purpose(NextExchanges.PURPOSE_METADATA_SIGNED_OUT, videoId) {
                    RetrofitHelper.get(api.getWatchNextResult(query, visitorData))
                }
            }

            if (signedOut != null) {
                return WatchNextAnswer(signedOut, true)
            }
        }

        RetrofitHelper.setFailureReason(reason)

        return WatchNextAnswer(null)
    }

    private fun continueWatchNext(query: String, auth: Boolean = true): WatchNextResultContinuation? {
        val wrapper = mWatchNextApi.continueWatchNextResult(query, mAppService.visitorData)

        return RetrofitHelper.get(wrapper, auth)
    }

    private fun getDislikesResult(videoId: String?): DislikesResult? {
        if (videoId == null) {
            return null
        }

        val wrapper = mWatchNextApi.getDislikes(videoId)

        return RetrofitHelper.get(wrapper)
    }

    private fun getUnlocalizedTitleResult(videoId: String?): UnlocalizedTitleResult? {
        if (videoId == null) {
            return null
        }

        val wrapper = mWatchNextApi.getUnlocalizedTitle(WatchNextApiHelper.getUnlocalizedTitleQuery(videoId))

        return RetrofitHelper.get(wrapper)
    }

    /**
     * For testing (mocking) purposes only
     */
    fun setWatchNextApi(watchNextApi: WatchNextApi) {
        mWatchNextApi = watchNextApi
    }
}