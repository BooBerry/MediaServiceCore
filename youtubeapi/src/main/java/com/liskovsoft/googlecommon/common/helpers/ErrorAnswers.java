package com.liskovsoft.googlecommon.common.helpers;

import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.ResponseBody;
import retrofit2.Response;

/**
 * How the servers answered with an error lately, by host (see RetrofitHelper#getResponse): the code, how long it took, the answer's media
 * type and the start of its text, and for a 401 whether the authorization was made again (see RetrofitOkHttpHelper). A browse error
 * that told "HTTP 401 (www.youtube.com)" or "HTTP 400" said nothing of what the server answered (835A3C7V #2), where a /next record does
 * (see NextExchanges). Read when the error is recorded, on another thread than the request's (see the app's BrowseErrors). Any thread.
 */
public final class ErrorAnswers {
    /**
     * An answer is told with an error recorded within this long of it
     */
    @VisibleForTesting
    static final long KEPT_MS = 2 * 60_000;
    private static final int MAX_HOSTS = 8;
    private static final int MAX_TEXT_CHARS = 200;
    private static final int MAX_READ_BYTES = 16_384;
    private static final Pattern HTML_SCRIPTS = Pattern.compile("(?is)<(script|style)\\b.*?</\\1\\s*>");
    private static final Pattern HTML_TAGS = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    /**
     * Of the request on this thread: what its 401 did to the authorization (see #onUnauthorized), till its answer is kept
     */
    private static final ThreadLocal<String> sAuthRetry = new ThreadLocal<>();
    /**
     * By host, the last error answer, the longest ago first. Guarded by itself.
     */
    private static final LinkedHashMap<String, Answer> sAnswers = new LinkedHashMap<>();
    @VisibleForTesting
    static Clock sClock = SystemClock::elapsedRealtime;

    interface Clock {
        long now();
    }

    private static final class Answer {
        final String description;
        final long atMs;

        Answer(String description, long atMs) {
            this.description = description;
            this.atMs = atMs;
        }
    }

    private ErrorAnswers() {
    }

    /**
     * A request with an authorization got 401 (see RetrofitOkHttpHelper): it was made again and the request sent again, or not
     *
     * @param isMadeAgain a new authorization was made
     */
    static void onUnauthorized(boolean isMadeAgain) {
        sAuthRetry.set(isMadeAgain ? "authorization made again" : "authorization not made again");
    }

    /**
     * Of a request on this thread, before it's sent: its 401 is its own
     */
    static void onRequest() {
        sAuthRetry.remove();
    }

    /**
     * The request on this thread was answered (see RetrofitHelper#getResponse): an error answer is kept for its host
     */
    static void onAnswer(@Nullable Response<?> response) {
        String authRetry = sAuthRetry.get();
        sAuthRetry.remove();

        if (response == null || response.isSuccessful()) {
            return;
        }

        String host = response.raw().request().url().host();
        String described = describe(response);
        String description = "HTTP " + response.code() + (described != null ? ", " + described : "")
                + (authRetry != null ? ", " + authRetry : "");

        synchronized (sAnswers) {
            sAnswers.remove(host);
            sAnswers.put(host, new Answer(description, sClock.now()));
            Iterator<String> oldest = sAnswers.keySet().iterator();

            while (sAnswers.size() > MAX_HOSTS && oldest.hasNext()) {
                oldest.next();
                oldest.remove();
            }
        }
    }

    /**
     * The host's last error answer within KEPT_MS, e.g. "HTTP 401, server 85 ms, application/json: { "error": { "code": 401, …": null
     * for none
     */
    @Nullable
    public static String getRecent(@Nullable String host) {
        if (host == null) {
            return null;
        }

        synchronized (sAnswers) {
            Answer answer = sAnswers.get(host);

            return answer != null && sClock.now() - answer.atMs <= KEPT_MS ? answer.description : null;
        }
    }

    /**
     * How the server answered with an error: how long it took from the request sent, its media type and the start of its text (an HTML
     * page's without markup). EFKG1JZ4: TV's /player answered 403 after 9.5 s, and whether it was Google's "Sorry... automated queries"
     * page, as the /next ones held as long were (PEXG2QKG), couldn't be told. Null when it can't be read.
     */
    @Nullable
    public static String describe(Response<?> response) {
        try {
            okhttp3.Response raw = response.raw();
            StringBuilder result = new StringBuilder("server ").append(raw.receivedResponseAtMillis() - raw.sentRequestAtMillis()).append(" ms");
            ResponseBody body = response.errorBody();
            MediaType type = body != null ? body.contentType() : null;

            if (type != null) {
                result.append(", ").append(type.type()).append('/').append(type.subtype());
            }

            // Retrofit's error body is read whole (see OkHttpCall#parseResponse): peeked, the body left to be read
            String text = body != null ? toText(body.source().peek().readUtf8(Math.min(body.source().getBuffer().size(), MAX_READ_BYTES)))
                    : null;

            if (text != null) {
                result.append(": ").append(text);
            }

            return result.toString();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * An answer's text, its markup and its spaces taken out, its first MAX_TEXT_CHARS: null for none
     */
    @VisibleForTesting
    @Nullable
    static String toText(String body) {
        String text = SPACES.matcher(HTML_TAGS.matcher(HTML_SCRIPTS.matcher(body).replaceAll(" ")).replaceAll(" ")).replaceAll(" ").trim();

        if (text.isEmpty()) {
            return null;
        }

        return text.length() > MAX_TEXT_CHARS ? text.substring(0, MAX_TEXT_CHARS) + "…" : text;
    }

    @VisibleForTesting
    static void reset() {
        synchronized (sAnswers) {
            sAnswers.clear();
        }

        sAuthRetry.remove();
        sClock = SystemClock::elapsedRealtime;
    }
}
