package com.liskovsoft.googlecommon.common.helpers;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.net.SocketTimeoutException;

import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A request that couldn't connect gets no response from getResponse, as one with no answer: the refusal is kept for the client's
 * attempt (see VideoInfoService#toAttempt), which read it as a null_response before. Robolectric's: an error answer is kept with the
 * time of SystemClock (see ErrorAnswers#onAnswer).
 */
@RunWith(RobolectricTestRunner.class)
public class RetrofitHelperConnectTest {
    private static final String NEXT_URL = "https://www.youtube.com/youtubei/v1/next?key=secret&prettyPrint=false";

    @Before
    public void setUp() {
        RetrofitHelper.takeNoAnswerReason();
    }

    @Test
    public void aRefusedRequestKeepsItsException() {
        ConnectException refused = new ConnectException("ECONNREFUSED");

        assertNull(RetrofitHelper.getResponse(failingCall(refused)));
        assertSame(refused, RetrofitHelper.takeConnectException());
        // Taken once
        assertNull(RetrofitHelper.takeConnectException());
    }

    /**
     * The next request is its own: one that failed otherwise (thrown) leaves none
     */
    @Test
    public void theNextRequestForgetsIt() {
        RetrofitHelper.getResponse(failingCall(new ConnectException("ECONNREFUSED")));

        try {
            RetrofitHelper.getResponse(failingCall(new SocketTimeoutException("timeout")));
            fail("a timeout is thrown");
        } catch (IllegalStateException e) {
            // As before
        }

        assertNull(RetrofitHelper.takeConnectException());
    }

    /**
     * Why get had nothing to read (YouTube's /next behind a proxy, electriceel#157), and from which host: the HTTP code, a refused
     * connection (as ConnectionErrors says it), or an empty answer, each taken once. The host lets the user, and a report, see which
     * server failed.
     */
    @Test
    public void theReasonOfNoAnswerIsTheCodeTheRefusalOrAnEmptyAnswerWithItsHost() {
        assertNull(RetrofitHelper.get(answeringCall(Response.error(ResponseBody.create(null, ""), raw(429)))));
        assertEquals("HTTP 429 (www.youtube.com)", RetrofitHelper.takeNoAnswerReason());

        assertNull(RetrofitHelper.get(failingCall(new ConnectException("ECONNREFUSED"))));
        assertEquals("refused (www.youtube.com)", RetrofitHelper.takeNoAnswerReason());
        assertNull(RetrofitHelper.takeConnectException());

        assertNull(RetrofitHelper.get(answeringCall(Response.success(null, raw(200)))));
        assertEquals("empty answer (www.youtube.com)", RetrofitHelper.takeNoAnswerReason());
        assertEquals("taken once", "empty answer", RetrofitHelper.takeNoAnswerReason());
    }

    /**
     * A success after an HTTP error is its own: the code isn't kept for it
     */
    @Test
    public void aSuccessForgetsTheCodeBeforeIt() {
        RetrofitHelper.get(answeringCall(Response.error(ResponseBody.create(null, ""), raw(403))));

        assertEquals("answer", RetrofitHelper.get(answeringCall(Response.success("answer", raw(200)))));
        assertEquals("empty answer (www.youtube.com)", RetrofitHelper.takeNoAnswerReason());
    }

    /**
     * A failure thrown names the request's URL, as OkHttpManager's do: what the user is told names the host (see
     * ConnectionErrors#describeWithHost). Not its query (keys, ids).
     */
    @Test
    public void aFailureThrownNamesItsUrlWithoutTheQuery() {
        try {
            RetrofitHelper.getResponse(failingCall(new SocketTimeoutException("timeout")));
            fail("a timeout is thrown");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().endsWith(", request to https://www.youtube.com/youtubei/v1/next"));
            assertEquals("timed out (www.youtube.com)", ConnectionErrors.describeWithHost(e));
        }
    }

    /**
     * An edit that failed says why and from which host: "Can't connect to the server" and "Unknown 500 error" named neither
     */
    @Test
    public void anEditsFailureSaysWhyAndFromWhere() {
        try {
            RetrofitHelper.getWithErrorsStrict(failingCall(new ConnectException("ECONNREFUSED")));
            fail("a refused edit is thrown");
        } catch (IllegalStateException e) {
            assertEquals("refused (www.youtube.com)", e.getMessage());
        }

        try {
            RetrofitHelper.getWithErrorsStrict(answeringCall(Response.error(ResponseBody.create(null, ""), raw(500))));
            fail("an edit the server failed is thrown");
        } catch (IllegalStateException e) {
            assertEquals("HTTP 500 (www.youtube.com)", e.getMessage());
        }
    }

    /**
     * A source that gives nothing says why only when its request failed (see RxHelper#NULL_RESULT): an empty answer is an empty result
     */
    @Test
    public void aFailureReasonIsOnlyOfARequestThatFailed() {
        RetrofitHelper.get(answeringCall(Response.success(null, raw(200))));
        assertNull(RetrofitHelper.takeFailureReason());

        RetrofitHelper.get(answeringCall(Response.error(ResponseBody.create(null, ""), raw(429))));
        assertEquals("HTTP 429 (www.youtube.com)", RetrofitHelper.takeFailureReason());
        assertNull("taken once", RetrofitHelper.takeFailureReason());
    }

    /**
     * A client's attempt records the refusal and leaves it: the fetch that no client answered says why, with the host (see
     * VideoInfoService#getVideoInfo). Taken by the attempt, the fetch failed with no reason.
     */
    @Test
    public void aRefusalLookedAtIsStillTheReason() {
        ConnectException refused = new ConnectException("ECONNREFUSED");
        RetrofitHelper.get(failingCall(refused));

        assertSame(refused, RetrofitHelper.peekConnectException());
        assertEquals("refused (www.youtube.com)", RetrofitHelper.takeFailureReason());
        assertNull(RetrofitHelper.peekConnectException());
    }

    private static okhttp3.Response raw(int code) {
        return new okhttp3.Response.Builder().request(new Request.Builder().url(NEXT_URL).build()).protocol(Protocol.HTTP_1_1)
                .code(code).message("").build();
    }

    @SuppressWarnings("unchecked")
    private static Call<String> answeringCall(Response<String> response) {
        return (Call<String>) Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) -> {
            if ("execute".equals(method.getName())) {
                return response;
            }

            if ("request".equals(method.getName())) {
                return new Request.Builder().url(NEXT_URL).build();
            }

            return null;
        });
    }

    @SuppressWarnings("unchecked")
    private static Call<String> failingCall(IOException error) {
        return (Call<String>) Proxy.newProxyInstance(Call.class.getClassLoader(), new Class<?>[]{Call.class}, (proxy, method, args) -> {
            if ("execute".equals(method.getName())) {
                throw error;
            }

            if ("request".equals(method.getName())) {
                return new Request.Builder().url(NEXT_URL).build();
            }

            return null;
        });
    }
}
