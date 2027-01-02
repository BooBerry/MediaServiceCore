package com.liskovsoft.googlecommon.common.helpers;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.ParseContext;
import com.jayway.jsonpath.spi.json.GsonJsonProvider;
import com.jayway.jsonpath.spi.mapper.GsonMappingProvider;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.googlecommon.common.converters.gson.WithGson;
import com.liskovsoft.googlecommon.common.converters.gson.GsonConverterFactory;
import com.liskovsoft.googlecommon.common.converters.jsonpath.WithJsonPath;
import com.liskovsoft.googlecommon.common.converters.jsonpath.WithJsonPathSkip;
import com.liskovsoft.googlecommon.common.converters.jsonpath.converter.JsonPathConverterFactory;
import com.liskovsoft.googlecommon.common.converters.jsonpath.converter.JsonPathSkipConverterFactory;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathSkipTypeAdapter;
import com.liskovsoft.googlecommon.common.converters.jsonpath.typeadapter.JsonPathTypeAdapter;
import com.liskovsoft.googlecommon.common.converters.querystring.WithQueryString;
import com.liskovsoft.googlecommon.common.converters.querystring.converter.QueryStringConverterFactory;
import com.liskovsoft.googlecommon.common.converters.regexp.WithRegExp;
import com.liskovsoft.googlecommon.common.converters.regexp.converter.RegExpConverterFactory;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.common.models.gen.AuthErrorResponse;
import com.liskovsoft.googlecommon.common.models.gen.ErrorResponse;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Converter;
import retrofit2.Response;
import retrofit2.Retrofit;

public class RetrofitHelper {
    /**
     * Of the last request on each thread that couldn't connect (see takeConnectException)
     */
    private static final ThreadLocal<ConnectException> sConnectException = new ThreadLocal<>();
    /**
     * Of the last request on each thread whose answer wasn't a success: its HTTP code (see takeNoAnswerReason)
     */
    private static final ThreadLocal<Integer> sErrorCode = new ThreadLocal<>();
    /**
     * Of the last request on each thread: the host that answered it, or that it couldn't connect to (see takeNoAnswerReason)
     */
    private static final ThreadLocal<String> sHost = new ThreadLocal<>();
    /**
     * Why the last request on this thread gave nothing, as its caller told it (see #setFailureReason): null for none
     */
    private static final ThreadLocal<String> sToldReason = new ThreadLocal<>();

    private static final String TAG = RetrofitHelper.class.getSimpleName();

    static {
        // A source of these that gives nothing says why and from which host (see RxHelper#NULL_RESULT)
        RxHelper.setNoResultReason(RetrofitHelper::takeFailureReason);
    }

    // Ignored when specified url is absolute
    private static final String DEFAULT_BASE_URL = "https://www.youtube.com";

    private static <T> T withGson(Class<T> clazz) {
        return buildRetrofit(GsonConverterFactory.create()).create(clazz);
    }

    private static <T> T withJsonPath(Class<T> clazz) {
        return buildRetrofit(JsonPathConverterFactory.create()).create(clazz);
    }

    /**
     * Skips first line of the response
     */
    private static <T> T withJsonPathSkip(Class<T> clazz) {
        return buildRetrofit(JsonPathSkipConverterFactory.create()).create(clazz);
    }

    private static <T> T withQueryString(Class<T> clazz) {
        return buildRetrofit(QueryStringConverterFactory.create()).create(clazz);
    }

    private static <T> T withRegExp(Class<T> clazz) {
        return buildRetrofit(RegExpConverterFactory.create()).create(clazz);
    }

    //public static <T> T get(Call<T> wrapper) {
    //    Response<T> response = getResponse(wrapper);
    //
    //    //handleResponseErrors(response);
    //
    //    return response != null ? response.body() : null;
    //}

    public static <T> T get(Call<T> wrapper) {
        return get(wrapper, true);
    }

    public static <T> T get(Call<T> wrapper, boolean auth) {
        return get(wrapper, auth, false);
    }

    public static <T> T getWithErrors(Call<T> wrapper) {
        return getWithErrors(wrapper, true);
    }

    public static <T> T getWithErrors(Call<T> wrapper, boolean auth) {
        return get(wrapper, auth, true);
    }

    /**
     * For an edit whose answer isn't read: throws unless the server took it, so that a lost edit isn't taken for a saved one
     */
    public static <T> T getWithErrorsStrict(Call<T> wrapper) {
        Response<T> response = getResponse(wrapper);

        handleResponseErrors(response);

        // Why and from which host, e.g. "refused (www.youtube.com)", "HTTP 500 (www.youtube.com)": "Can't connect to the server" and
        // "Unknown 500 error" named neither
        if (response == null || !response.isSuccessful()) {
            throw new IllegalStateException(takeNoAnswerReason());
        }

        return response.body();
    }

    private static <T> T get(Call<T> wrapper, boolean auth, boolean withErrors) {
        Response<T> response = getAuthResponse(wrapper, auth);

        if (withErrors) {
            // NOTE: Be careful. Best suited for transaction like methods (e.g. authentication).
            // Don't use it with BrowseService (invalid response) and others.
            handleResponseErrors(response);
        }

        return response != null ? response.body() : null;
    }

    /**
     * The response as {@link #get(Call, boolean)} gets it, to read its code before the body. Null when the server is down.
     */
    public static <T> Response<T> getAuthResponse(Call<T> wrapper, boolean auth) {
        if (!auth) {
            RetrofitOkHttpHelper.addAuthSkip(wrapper.request());
        }

        return getResponse(wrapper);
    }

    public static <T> Headers getHeaders(Call<T> wrapper) {
        Response<T> response = getResponse(wrapper);

        return response != null ? response.headers() : null;
    }

    public static <T> Response<T> getResponse(Call<T> wrapper) {
        sConnectException.remove();
        sErrorCode.remove();
        sHost.remove();
        sToldReason.remove();
        ErrorAnswers.onRequest();
        // A /next it makes is recorded (see NextExchanges): its response, or why none came
        Object outerExchange = NextExchanges.begin();
        Response<T> answered = null;
        Throwable failure = null;

        try {
            Response<T> response = wrapper.execute();
            answered = response;
            noteAnswer(response);
            // An error answer is kept for its host: what the server said, for the error recorded later (see ErrorAnswers)
            ErrorAnswers.onAnswer(response);

            return response;
        } catch (ConnectException e) {
            // ConnectException - server is down or address is banned (returnyoutubedislikeapi.com)
            e.printStackTrace();
            sConnectException.set(e);
            HttpUrl url = urlOf(wrapper);
            sHost.set(url != null ? url.host() : null);
            failure = url != null ? new IllegalStateException(e + ", request to " + url, e) : e;
        } catch (IOException e) {
            // SocketException - no internet
            // InterruptedIOException - Thread interrupted. Thread died!!
            // UnknownHostException: Unable to resolve host (DNS error) Thread died?
            e.printStackTrace();
            HttpUrl url = urlOf(wrapper);

            // notify caller about network condition. With its URL, as OkHttpManager's: what the user is told names the host (see
            // ConnectionErrors#describeWithHost), e.g. "timed out (www.youtube.com)"
            IllegalStateException thrown = url != null ? new IllegalStateException(e + ", request to " + url, e) : new IllegalStateException(e);
            failure = thrown;
            throw thrown;
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        } finally {
            NextExchanges.end(outerExchange, answered, failure);
        }

        return null;
    }

    /**
     * The answer of the last request on this thread: of one that answered on another thread too, in place of the one made here (see
     * HedgedResponse), whose own failure isn't told then
     */
    static void noteAnswer(@Nullable Response<?> response) {
        sConnectException.remove();
        sErrorCode.remove();
        sHost.remove();

        if (response != null) {
            // The one that answered, after any redirect
            sHost.set(response.raw().request().url().host());

            if (!response.isSuccessful()) {
                sErrorCode.set(response.code());
            }
        }
    }

    /**
     * Without its query (keys, ids), null when not known
     */
    @Nullable
    private static HttpUrl urlOf(Call<?> wrapper) {
        try {
            Request request = wrapper.request();

            return request != null ? request.url().newBuilder().query(null).fragment(null).build() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Why the last request on this thread got no response (see getResponse): it couldn't connect. Null when it got one, or failed
     * otherwise (that one is thrown). Without it, a refused connection looked like a server that answered with nothing (a client's
     * null_response, see VideoInfoService#toAttempt). Taken once.
     */
    @Nullable
    public static ConnectException takeConnectException() {
        ConnectException result = sConnectException.get();
        sConnectException.remove();

        return result;
    }

    /**
     * As takeConnectException, left for who takes the reason after it (see takeFailureReason): a client's attempt records it, and the
     * fetch no client answered still says why (see VideoInfoService#getVideoInfo)
     */
    @Nullable
    public static ConnectException peekConnectException() {
        return sConnectException.get();
    }

    /**
     * Why the last request on this thread gave {@link #get(Call)} nothing to read, and from where: it couldn't connect (as
     * ConnectionErrors says it, e.g. "refused (www.youtube.com)"), the server answered with an HTTP error ("HTTP 429
     * (www.youtube.com)"), or its answer was empty or not understood ("empty answer (www.youtube.com)"). The host lets the user
     * see which server failed, and a report say it (N888ND4C: www.google.com failed TLS for days while YouTube played). A failure
     * thrown (e.g. a timeout) isn't one of these. Taken once, with takeConnectException's. A proxy refusing YouTube's /next read
     * "fromNullable result is null", which no one was told of, and the end of the video waited for it for good (electriceel#157).
     */
    public static String takeNoAnswerReason() {
        String reason = takeFailureReason();

        return reason != null ? reason : withHost("empty answer", takeHost());
    }

    /**
     * As takeNoAnswerReason, of a request that failed only: an HTTP error ("HTTP 429 (www.youtube.com)") or a connection that didn't
     * connect ("refused (www.youtube.com)"). Null for one that answered (a body empty or not understood may be a page with nothing in
     * it), or none made. Taken once. A source of these that gives nothing says it (see RxHelper#NULL_RESULT).
     */
    @Nullable
    public static String takeFailureReason() {
        ConnectException connectException = takeConnectException();
        Integer code = sErrorCode.get();
        sErrorCode.remove();
        String toldReason = sToldReason.get();
        sToldReason.remove();

        if (toldReason != null) {
            takeHost();
            return toldReason;
        }

        if (connectException != null) {
            String description = ConnectionErrors.describe(connectException);
            return withHost(description != null ? description : ConnectionErrors.REFUSED, takeHost());
        }

        if (code != null) {
            return withHost("HTTP " + code, takeHost());
        }

        return null;
    }

    /**
     * Why the last request on this thread gave nothing, said by its caller in place of the reason its answer makes (see
     * takeFailureReason), with the host: e.g. "HTTP 403 automated queries (www.youtube.com)", Google's refusal page rather than YouTube's
     * own error. Kept till taken, or till the next request on the thread.
     */
    public static void setFailureReason(@Nullable String reason) {
        sToldReason.set(reason);
    }

    /**
     * Of the last request on this thread, taken once (see takeNoAnswerReason)
     */
    @Nullable
    private static String takeHost() {
        String host = sHost.get();
        sHost.remove();

        return host;
    }

    /**
     * E.g. "HTTP 429 (www.youtube.com)": a reason shown to the user, with the host of the server it came from when it's known
     */
    public static String withHost(String reason, @Nullable String host) {
        return host != null ? reason + " (" + host + ")" : reason;
    }

    public static <T> JsonPathTypeAdapter<T> adaptJsonPathSkip(Class<?> clazz) {
        Configuration conf = Configuration
                .builder()
                .mappingProvider(new GsonMappingProvider())
                .jsonProvider(new GsonJsonProvider())
                .build();

        ParseContext parser = JsonPath.using(conf);

        return new JsonPathSkipTypeAdapter<>(parser, clazz);
    }

    public static Retrofit buildRetrofit(Converter.Factory factory) {
        return buildRetrofit(factory, RetrofitOkHttpHelper.getClient());
    }

    private static Retrofit buildRetrofit(Converter.Factory factory, OkHttpClient client) {
        return new Retrofit.Builder()
                .baseUrl(DEFAULT_BASE_URL)
                .client(client)
                .addConverterFactory(factory)
                .build();
    }

    /**
     * Get cookie pair as a string: cookieName=cookieValue
     */
    public static <T> String getCookie(Response<T> response, String cookieName) {
        if (response == null) {
            return null;
        }

        List<String> cookies = response.headers().values("Set-Cookie");

        for (String cookie : cookies) {
            if (cookie.startsWith(cookieName)) {
                return cookie.split(";")[0];
            }
        }

        return null;
    }

    /**
     * Get cookie pairs as a colon delimited string: cookieName=cookieValue; cookieName=cookieValue
     */
    public static <T> String getCookies(Response<T> response) {
        if (response == null) {
            return null;
        }

        List<String> result = new ArrayList<>();

        List<String> cookies = response.headers().values("Set-Cookie");

        for (String cookie : cookies) {
            result.add(cookie.split(";")[0]);
        }

        return result.isEmpty() ? null : Helpers.join("; ", result.toArray(new CharSequence[0]));
    }

    /**
     * As #create, each request on a connection of its own (see RetrofitOkHttpHelper#newConnectionClient)
     */
    public static <T> T createOnNewConnections(Class<T> clazz) {
        if (!clazz.isAnnotationPresent(WithJsonPath.class)) {
            throw new IllegalStateException("RetrofitHelper: not a JsonPath class: " + clazz.getName());
        }

        return buildRetrofit(JsonPathConverterFactory.create(), RetrofitOkHttpHelper.getNewConnectionClient()).create(clazz);
    }

    public static <T> T create(Class<T> clazz) {
        Annotation[] annotations = clazz.getAnnotations();

        for (Annotation annotation : annotations) {
            if (annotation instanceof WithRegExp) {
                return withRegExp(clazz);
            } else if (annotation instanceof WithJsonPath) {
                return withJsonPath(clazz);
            } else if (annotation instanceof WithJsonPathSkip) {
                return withJsonPathSkip(clazz);
            } else if (annotation instanceof WithQueryString) {
                return withQueryString(clazz);
            } else if (annotation instanceof WithGson) {
                return withGson(clazz);
            }
        }

        throw new IllegalStateException("RetrofitHelper: unknown class: " + clazz.getName());
    }

    private static <T> void handleResponseErrors(Response<T> response) {
        if (response == null || response.body() != null) {
            return;
        }

        // 428 - sign in error. The normal behavior when the app constantly pulling for the user code.
        // 401 - Unauthorized
        if (response.code() == 400 || response.code() == 401 || response.code() == 403 || response.code() == 428) {
            Gson gson = new GsonBuilder().create();
            try (ResponseBody body = response.errorBody()) {
                String errorMsg = null;
                String errorDescription = null;
                String errorData = body != null ? body.string() : null;

                try {
                    ErrorResponse error = errorData != null ? gson.fromJson(errorData, ErrorResponse.class) : null;
                    errorMsg = error != null && error.getError() != null ? ErrorResponse.class.getSimpleName() + ": " + error.getError().getMessage() : null;
                } catch (JsonSyntaxException e) {
                    try {
                        AuthErrorResponse authError = gson.fromJson(errorData, AuthErrorResponse.class);

                        if (authError != null) {
                            errorMsg = "AuthError: " + authError.getError();
                            // Why, e.g. invalid_grant: "Token has been expired or revoked." or "Bad Request"
                            errorDescription = authError.getError_description();
                        }
                    } catch (JsonSyntaxException notJson) {
                        // No JSON: e.g. the lounge's text/plain "Invalid or missing screen id secret.", or a proxy's or Google's front
                        // end's HTML page. It threw a parse error ("Expected BEGIN_OBJECT but was STRING") that named no host, and that
                        // the callers' catches of IllegalStateException (e.g. PlaylistServiceWrapper's) missed: the HTTP code is told.
                    }
                }

                errorMsg = withHost(errorMsg != null ? errorMsg : "HTTP " + response.code(), response.raw().request().url().host());

                Log.e(TAG, errorDescription != null ? String.format("%s (%s)", errorMsg, errorDescription) : errorMsg);
                throw new IllegalStateException(errorMsg);
            } catch (IOException e) {
                // handle failure to read error
            }
        }
    }
}
