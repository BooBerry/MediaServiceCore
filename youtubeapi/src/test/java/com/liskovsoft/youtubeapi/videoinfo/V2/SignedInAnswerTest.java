package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Map;

import okhttp3.Request;
import retrofit2.Call;
import retrofit2.Response;

import static org.junit.Assert.assertEquals;

/**
 * An answer says it was asked with the account (see VideoInfo#isSignedIn) only when its request had one: a TV client's may go with the
 * account signed out too, and read signed in then.
 */
@RunWith(RobolectricTestRunner.class)
public class SignedInAnswerTest {
    private static final Map<String, String> SIGNED_IN = Collections.singletonMap("Authorization", "Bearer token");
    private static final Map<String, String> SIGNED_OUT = Collections.emptyMap();

    @Test
    public void signedOutATvClientsAnswerIsNotSignedIn() throws Exception {
        assertAnswer(SIGNED_OUT, true, false);
    }

    @Test
    public void signedInATvClientsAnswerIs() throws Exception {
        assertAnswer(SIGNED_IN, true, true);
    }

    /**
     * E.g. VISIONOS, or TV in Child mode: the account is left out of the request
     */
    @Test
    public void anAnswerAskedWithoutTheAccountIsNot() throws Exception {
        assertAnswer(SIGNED_IN, false, false);
    }

    /**
     * Whether it may go with the account stays as it was: a members-only video's answer goes by it signed out too (see
     * VideoInfoService#isMembersOnlyAnswer)
     */
    private static void assertAnswer(Map<String, String> authHeaders, boolean auth, boolean isSignedIn) throws Exception {
        VideoInfo answer = RetrofitOkHttpHelper.callWithAuthHeaders(authHeaders,
                () -> VideoInfoService.instance().getVideoInfo(answeringCall(new VideoInfo()), auth));

        assertEquals(isSignedIn, answer.isSignedIn());
        assertEquals(auth, answer.isAuth());
    }

    @SuppressWarnings("unchecked")
    private static Call<VideoInfo> answeringCall(VideoInfo answer) {
        return (Call<VideoInfo>) Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) -> {
            if ("execute".equals(method.getName())) {
                return Response.success(answer);
            }

            if ("request".equals(method.getName())) {
                return new Request.Builder().url("https://www.youtube.com/youtubei/v1/player").build();
            }

            return null;
        });
    }
}
