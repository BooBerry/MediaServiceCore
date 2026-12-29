package com.liskovsoft.youtubeapi.ailabel

import com.liskovsoft.googlecommon.common.converters.gson.WithGson
import retrofit2.Call
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST

@WithGson
internal interface AiLabelApi {
    @Headers("Content-Type: application/json")
    @POST("https://www.youtube.com/youtubei/v1/reel/reel_item_watch")
    fun getAiLabel(@Body query: String, @Header("X-Goog-Visitor-Id") visitorId: String?): Call<AiLabelResult?>
}
