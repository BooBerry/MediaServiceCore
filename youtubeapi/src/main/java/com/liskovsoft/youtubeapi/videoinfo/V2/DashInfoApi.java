package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.googlecommon.common.converters.regexp.WithRegExp;
import com.liskovsoft.youtubeapi.videoinfo.models.DashInfoUrl;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.GET;
import retrofit2.http.Url;

@WithRegExp
public interface DashInfoApi {
    /**
     * @param url of the manifest
     */
    @GET
    Call<DashInfoUrl> getDashInfoUrl(@Url String url);

    /**
     * The newest segment of a live stream's format (see DashInfoContent)
     *
     * @param url of the format
     */
    @GET
    Call<ResponseBody> getSegment(@Url String url);
}
