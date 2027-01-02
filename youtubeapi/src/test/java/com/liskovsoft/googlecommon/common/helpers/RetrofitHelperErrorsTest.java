package com.liskovsoft.googlecommon.common.helpers;

import android.os.Looper;

import com.liskovsoft.sharedutils.rx.RxHelper;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Proxy;

import io.reactivex.observers.TestObserver;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * The errors of requests say why and from which host (electriceel#157: a proxy refused YouTube's /next, and the end of each video
 * waited for it, saying "fromNullable result is null" to no one). Under Robolectric: the server's errors are logged, and RxHelper's
 * sources deliver on the main thread.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RetrofitHelperErrorsTest {
    @Before
    public void setUp() {
        RetrofitHelper.takeNoAnswerReason();
    }

    /**
     * A source whose request the server refused says why and from where after RxHelper#NULL_RESULT, which the code that tells an
     * empty result by it still matches
     */
    @Test
    public void aSourceWhoseRequestWasRefusedSaysWhyAfterTheNullResult() throws Exception {
        TestObserver<Object> observer = RxHelper.fromCallable(() -> {
            RetrofitHelper.get(answeringCall(Response.error(ResponseBody.create(null, ""), raw(429))));
            return null;
        }).test();

        for (int i = 0; i < 1_500 && observer.errorCount() == 0; i++) {
            Thread.sleep(20);
            shadowOf(Looper.getMainLooper()).idle();
        }

        assertEquals(RxHelper.NULL_RESULT + ": HTTP 429 (www.youtube.com)", observer.errors().get(0).getMessage());
    }

    /**
     * Nothing failed (an answer with nothing in it): the null result says nothing more, as before
     */
    @Test
    public void anEmptyAnswerIsAPlainNullResult() throws Exception {
        TestObserver<Object> observer = RxHelper.fromCallable(() -> {
            RetrofitHelper.get(answeringCall(Response.success(null, raw(200))));
            return null;
        }).test();

        for (int i = 0; i < 1_500 && observer.errorCount() == 0; i++) {
            Thread.sleep(20);
            shadowOf(Looper.getMainLooper()).idle();
        }

        assertEquals(RxHelper.NULL_RESULT, observer.errors().get(0).getMessage());
    }

    /**
     * The server's error of a request whose errors are read (see RetrofitHelper#getWithErrors): its text, then the host. The text stays
     * first: the code that goes by it matches its start (e.g. "AuthError", PlaylistServiceWrapper's).
     */
    @Test
    public void aServersErrorKeepsItsTextAndNamesTheHost() {
        try {
            RetrofitHelper.getWithErrors(answeringCall(Response.error(
                    ResponseBody.create(null, "{\"error\":{\"code\":403,\"message\":\"The caller does not have permission\"}}"), raw(403))));
            fail("a refused request is thrown");
        } catch (IllegalStateException e) {
            assertEquals("ErrorResponse: The caller does not have permission (www.youtube.com)", e.getMessage());
        }

        try {
            RetrofitHelper.getWithErrors(answeringCall(Response.error(ResponseBody.create(null, ""), raw(401))));
            fail("an unauthorized request is thrown");
        } catch (IllegalStateException e) {
            assertEquals("HTTP 401 (www.youtube.com)", e.getMessage());
        }
    }

    private static okhttp3.Response raw(int code) {
        return new okhttp3.Response.Builder().request(new Request.Builder().url("https://www.youtube.com/youtubei/v1/browse?key=secret").build())
                .protocol(Protocol.HTTP_1_1).code(code).message("").build();
    }

    @SuppressWarnings("unchecked")
    private static Call<String> answeringCall(Response<String> response) {
        return (Call<String>) Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) ->
                "execute".equals(method.getName()) ? response : null);
    }
}
