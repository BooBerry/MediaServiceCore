package com.liskovsoft.youtubeapi.next.v2

import android.os.SystemClock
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
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResult
import com.liskovsoft.youtubeapi.next.v2.gen.WatchNextResultContinuation
import com.liskovsoft.youtubeapi.next.v2.gen.getDislikeCount
import com.liskovsoft.youtubeapi.next.v2.gen.getLikeCount
import com.liskovsoft.youtubeapi.next.v2.gen.isEmpty
import com.liskovsoft.youtubeapi.next.v2.impl.MediaItemMetadataImpl
import com.liskovsoft.youtubeapi.notifications.NotificationStorage
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.liskovsoft.youtubeapi.videocategory.VideoCategoryService

internal open class WatchNextService {
    private companion object {
        /**
         * Once the /next without the account was refused as automated queries too, it isn't asked for this long (see getWatchNext)
         */
        const val SIGNED_OUT_PAUSE_MS = 10 * 60_000L
    }

    private var mWatchNextApi = RetrofitHelper.create(WatchNextApi::class.java)
    private val mAppService = AppService.instance()
    /**
     * When the /next without the account was last refused as automated queries (SystemClock.elapsedRealtime), -1 never: it isn't
     * asked again till SIGNED_OUT_PAUSE_MS after (see getWatchNext). The app's one instance is WatchNextServiceWrapper's.
     */
    @Volatile
    private var mSignedOutRefusedMs = -1L

    fun getMetadata(videoId: String): MediaItemMetadata? {
        return getMetadata(videoId, null, 0)
    }

    fun getMetadata(item: MediaItem): MediaItemMetadata? {
        return getMetadata(item.videoId, item.playlistId, item.playlistIndex)
    }

    open fun getMetadata(videoId: String?, playlistId: String?, playlistIndex: Int): MediaItemMetadata? {
        return getMetadata(videoId, playlistId, playlistIndex, null)
    }

    fun getMetadata(videoId: String?, playlistId: String?, playlistIndex: Int, playlistParams: String?): MediaItemMetadata? {
        return getMetadata(videoId, playlistId, playlistIndex, playlistParams, null)
    }

    /**
     * @param clickTrackingParams those of the tile tapped to open the video (see WatchNextApiHelper.getWatchNextQuery)
     */
    open fun getMetadata(videoId: String?, playlistId: String?, playlistIndex: Int, playlistParams: String?,
                         clickTrackingParams: String?): MediaItemMetadata? {
        val answer = NextExchanges.purpose(NextExchanges.PURPOSE_METADATA, videoId) {
            getWatchNext(videoId, playlistId, playlistIndex, playlistParams, clickTrackingParams)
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

    /**
     * The title as the channel wrote it: the cards and the metadata may have it translated. YouTube's /oembed tells it, but refuses a
     * few videos (HTTP 401): 4 of 337 from 15 searches, 22 of 24 of one channel (2026-12-28). Its answer for an upcoming one has no title.
     * The player response tells theirs, one more request: e.g. "Inside the IRA's War Against Britain | Full Documentary" (WKartru6lyA).
     * @return null when there's none. RetrofitHelper#takeFailureReason tells why: /oembed's refusal, or the player's failure after it.
     * @throws IllegalStateException a connection failed, e.g. timed out (a refused one is null, with the reason)
     */
    fun getUnlocalizedTitle(videoId: String?): String? {
        if (videoId == null) {
            return null
        }

        val response = RetrofitHelper.getResponse(mWatchNextApi.getUnlocalizedTitle(WatchNextApiHelper.getUnlocalizedTitleQuery(videoId)))

        response?.body()?.title?.takeIf { it.isNotBlank() }?.let { return it }

        if (response == null || !(response.isSuccessful || isRefused(response.code()))) {
            return null
        }

        val refusal = RetrofitHelper.takeFailureReason()
        val title = VideoCategoryService.getUnlocalizedTitle(videoId)

        if (title == null) {
            // Why the player's request failed says when to ask again, e.g. HTTP 429. One that answered without a title (e.g. a private
            // video) has nothing to tell.
            RetrofitHelper.setFailureReason(RetrofitHelper.takeFailureReason() ?: refusal)
        }

        return title
    }

    /**
     * The name of the channel that uploaded the video, as YouTube's /oembed tells it, without the account. Of a collaboration it's the
     * uploader's alone: "LEGO" where TV's card has "LEGO and Marvel HQ" or "LEGO and 2 more". It answered in 0.13-0.18 s on a network
     * whose signed-out searches were all refused as automated queries (2026-12-30).
     * @return null when there's none. RetrofitHelper#takeFailureReason tells why: the refusal of the video (see getUnlocalizedTitle), or
     * NextExchanges.REFUSED_AS_AUTOMATED for the network's.
     * @throws IllegalStateException a connection failed, e.g. timed out (a refused one is null, with the reason)
     */
    fun getUploaderName(videoId: String?): String? {
        if (videoId == null) {
            return null
        }

        val response = RetrofitHelper.getResponse(mWatchNextApi.getUnlocalizedTitle(WatchNextApiHelper.getUnlocalizedTitleQuery(videoId)))

        if (response != null && NextRefusalProbes.isRefusedAsAutomated(response)) {
            RetrofitHelper.setFailureReason(RetrofitHelper.withHost(NextExchanges.REFUSED_AS_AUTOMATED, response.raw().request.url.host))
            return null
        }

        return response?.body()?.author_name?.takeIf { it.isNotBlank() }
    }

    /**
     * The server's answer about this video. Too many requests isn't: they'd be more with another one.
     */
    private fun isRefused(code: Int): Boolean = code in 400..499 && code != 429

    /**
     * @property isSignedOut answered without the account, the one with it refused (see getWatchNext)
     */
    private class WatchNextAnswer(val result: WatchNextResult?, val isSignedOut: Boolean = false)

    /**
     * Refused as automated queries with the account (Google's "Sorry" page, see NextRefusalProbes): asked once more without it, as the
     * web client's /next of the info cards is, which answered at once where the account's was refused (PEXG2QKG, 5 times). Else the
     * reason names the refusal: "HTTP 403 automated queries (www.youtube.com)", where a plain "HTTP 403" read as YouTube's own error.
     * YA5NJ51X: every metadata /next refused for two days, no autoplay, and Next did nothing.<br/>
     * Once the one without the account is refused too, it isn't asked for SIGNED_OUT_PAUSE_MS: ECARW981 2026-12-19 (a VPN, 70 min),
     * 1 of the 38 that finished answered, each held 5-10 s before its refusal, which every load of the metadata waited for.
     */
    private fun getWatchNext(videoId: String?, playlistId: String?, playlistIndex: Int, playlistParams: String?,
                             clickTrackingParams: String? = null): WatchNextAnswer {
        val client = MediaGroupOptions.create(MediaGroup.TYPE_SUGGESTIONS).clientTV
        val query = WatchNextApiHelper.getWatchNextQuery(client, videoId, playlistId, playlistIndex, playlistParams, clickTrackingParams)
        val visitorData = mAppService.visitorData
        val api = mWatchNextApi
        // As RetrofitHelper.get, its answer read for a refusal as automated queries
        val response = RetrofitHelper.getAuthResponse(api.getWatchNextResult(query, visitorData), true)

        NextRefusalProbes.probeIfRefused(response, videoId, { api.getWatchNextResult(query, visitorData) },
            { api.getWatchNextResult(query, visitorData, client.innerTubeName, client.clientVersion) })

        if (response == null || !NextRefusalProbes.isRefusedAsAutomated(response)) {
            return WatchNextAnswer(response?.body())
        }

        val reason = RetrofitHelper.withHost(NextExchanges.REFUSED_AS_AUTOMATED, response.raw().request.url.host)

        if (RetrofitOkHttpHelper.getRequestAuthHeaders().isNotEmpty() && !isSignedOutPaused()) {
            val signedOut = RetrofitOkHttpHelper.callWithAuthHeaders(emptyMap()) {
                NextExchanges.purpose(NextExchanges.PURPOSE_METADATA_SIGNED_OUT, videoId) {
                    // As RetrofitHelper.get, its answer read for a refusal as automated queries
                    RetrofitHelper.getAuthResponse(api.getWatchNextResult(query, visitorData), true)
                }
            }

            if (NextRefusalProbes.isRefusedAsAutomated(signedOut)) {
                mSignedOutRefusedMs = SystemClock.elapsedRealtime()
            }

            signedOut?.body()?.let { return WatchNextAnswer(it, true) }
        }

        RetrofitHelper.setFailureReason(reason)

        return WatchNextAnswer(null)
    }

    /**
     * The /next without the account was refused as automated queries less than SIGNED_OUT_PAUSE_MS ago (see getWatchNext)
     */
    private fun isSignedOutPaused(): Boolean {
        val refusedMs = mSignedOutRefusedMs

        return refusedMs >= 0 && SystemClock.elapsedRealtime() - refusedMs < SIGNED_OUT_PAUSE_MS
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

    /**
     * For testing (mocking) purposes only
     */
    fun setWatchNextApi(watchNextApi: WatchNextApi) {
        mWatchNextApi = watchNextApi
    }
}