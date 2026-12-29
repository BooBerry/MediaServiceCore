package com.liskovsoft.googlecommon.common.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import okhttp3.MediaType;
import okhttp3.ResponseBody;
import retrofit2.Response;

/**
 * 835A3C7V #2: a browse error told "HTTP 401 (www.youtube.com)", and nothing said what the server answered, nor whether a new
 * authorization was made for it. The host's last error answer is kept for the error recorded later, on another thread.
 */
public class ErrorAnswersTest {
    private final long[] mNow = {1_000};

    @Before
    public void setUp() {
        ErrorAnswers.reset();
        ErrorAnswers.sClock = () -> mNow[0];
    }

    @After
    public void tearDown() {
        ErrorAnswers.reset();
    }

    @Test
    public void anErrorAnswerIsKeptForItsHost() {
        ErrorAnswers.onRequest();
        ErrorAnswers.onUnauthorized(true);
        ErrorAnswers.onAnswer(Response.error(401, ResponseBody.create(MediaType.get("application/json"),
                "{\"error\": {\"code\": 401, \"message\": \"Request is missing required authentication credential.\"}}")));

        String answer = ErrorAnswers.getRecent("localhost");

        assertTrue(answer, answer.startsWith("HTTP 401, server "));
        assertTrue(answer, answer.contains("application/json: {\"error\": {\"code\": 401"));
        assertTrue(answer, answer.endsWith(", authorization made again"));
        assertNull(ErrorAnswers.getRecent("www.google.com"));

        // Too old to be the error's
        mNow[0] += ErrorAnswers.KEPT_MS + 1;
        assertNull(ErrorAnswers.getRecent("localhost"));
    }

    /**
     * The 401's authorization is of its own request: the next one's answer doesn't carry it
     */
    @Test
    public void aRequestsOwnAnswerOnly() {
        ErrorAnswers.onUnauthorized(false);
        ErrorAnswers.onRequest();
        ErrorAnswers.onAnswer(Response.error(400, ResponseBody.create(MediaType.get("text/html"), "<html><body><p>Bad</p></body></html>")));

        assertTrue(ErrorAnswers.getRecent("localhost").endsWith("text/html: Bad"));
    }

    @Test
    public void anAnswersTextHasNoMarkup() {
        assertEquals("Sorry... automated queries", ErrorAnswers.toText("<html><script>x()</script><b>Sorry...</b>\n automated  queries</html>"));
        assertNull(ErrorAnswers.toText("<p> </p>"));
    }
}
