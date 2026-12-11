package com.liskovsoft.googleapi.youtubedata3

import com.liskovsoft.googleapi.youtubedata3.data.SnippetResponse
import com.liskovsoft.googlecommon.common.constants.ConstantsService
import com.liskovsoft.googlecommon.common.converters.gson.WithGson
import retrofit2.Call
import retrofit2.http.GET
import retrofit2.http.Query

@WithGson
internal interface YouTubeDataApi {
    @GET("https://www.googleapis.com/youtube/v3/channels?part=snippet")
    fun getChannelMetadata(@Query("id") ids: String, @Query("key") key: String? = getKey()): Call<SnippetResponse?>

    @GET("https://www.googleapis.com/youtube/v3/videos?part=snippet,contentDetails")
    fun getVideoMetadata(@Query("id") ids: String, @Query("key") key: String? = getKey()): Call<SnippetResponse?>

    @GET("https://www.googleapis.com/youtube/v3/playlists?part=snippet,contentDetails")
    fun getPlaylistMetadata(@Query("id") ids: String, @Query("key") key: String? = getKey()): Call<SnippetResponse?>

    /**
     * The category id and the topics only (the snippet is big)
     */
    @GET("https://www.googleapis.com/youtube/v3/videos?part=snippet,topicDetails&fields=items(id,snippet/categoryId,topicDetails/topicCategories)")
    fun getVideoTopics(@Query("id") ids: String, @Query("key") key: String): Call<SnippetResponse?>

    /**
     * The publish date only
     */
    @GET("https://www.googleapis.com/youtube/v3/videos?part=snippet&fields=items(id,snippet/publishedAt)")
    fun getVideoPublishedDates(@Query("id") ids: String, @Query("key") key: String): Call<SnippetResponse?>

    /**
     * What a card tells of the videos only: the channel's name, the publish date and the view count
     */
    @GET("https://www.googleapis.com/youtube/v3/videos?part=snippet,statistics&fields=items(id,snippet/channelTitle,snippet/publishedAt,statistics/viewCount)")
    fun getVideoCardDetails(@Query("id") ids: String, @Query("key") key: String): Call<SnippetResponse?>

    /**
     * The channel of the videos only
     */
    @GET("https://www.googleapis.com/youtube/v3/videos?part=snippet&fields=items(id,snippet/channelId)")
    fun getVideoChannelIds(@Query("id") ids: String, @Query("key") key: String): Call<SnippetResponse?>

    /**
     * The handle (the custom url, e.g. "@handle") and the name of the channels only
     */
    @GET("https://www.googleapis.com/youtube/v3/channels?part=snippet&fields=items(id,snippet/customUrl,snippet/title)")
    fun getChannelUrls(@Query("id") ids: String, @Query("key") key: String): Call<SnippetResponse?>

    private fun getKey(): String? = ConstantsService.constants?.youtubeDataApiKey
}