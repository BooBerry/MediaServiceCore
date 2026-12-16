package com.liskovsoft.youtubeapi.lounge;

import com.liskovsoft.googlecommon.common.converters.regexp.typeadapter.RegExpTypeAdapter;
import com.liskovsoft.youtubeapi.lounge.models.bind.ScreenId;
import okhttp3.HttpUrl;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLog;

import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Offline: the screen id secret the lounge has required since 2026-12-15 (HTTP 403 "Invalid or missing screen id secret." without it)
 */
@RunWith(RobolectricTestRunner.class)
public class ScreenIdSecretTest {
    private static final String SCREEN_ID = "fed7f9a0c1b2d3e4f5a6b7c8d9e0f1a2b3c4d5e6f7a8b9c0d1e2f3a4b5bceb47";
    /**
     * Base64 with each of the characters a query must encode
     */
    private static final String SECRET = "Cix+a/b=OQB==";

    @Before
    public void setUp() {
        ShadowLog.stream = System.out; // catch Log class output
    }

    @Test
    public void testThatScreenIdAndSecretAreRead() {
        ScreenId screenId = read("{\"screenId\":\"" + SCREEN_ID + "\",\"screenIdSecret\":\"" + SECRET + "\"}");

        assertNotNull("Parsed", screenId);
        assertEquals("Screen id", SCREEN_ID, screenId.getScreenId());
        assertEquals("Secret", SECRET, screenId.getScreenIdSecret());
    }

    @Test
    public void testThatSecretBeforeIdIsRead() {
        ScreenId screenId = read("{ \"screenIdSecret\" : \"" + SECRET + "\", \"screenId\" : \"" + SCREEN_ID + "\" }");

        assertNotNull("Parsed", screenId);
        assertEquals("Screen id", SCREEN_ID, screenId.getScreenId());
        assertEquals("Secret", SECRET, screenId.getScreenIdSecret());
    }

    /**
     * The plain 26-char id of generate_screen_id without the flag: the lounge refuses it, so it isn't taken for an id
     */
    @Test
    public void testThatPlainScreenIdIsNotTaken() {
        ScreenId screenId = read("eig7qcko4ikke7nq7105i6n8hv");

        assertTrue("Not taken", screenId == null || screenId.getScreenId() == null);
    }

    @Test
    public void testThatRpcUrlCarriesEncodedSecret() {
        String url = BindParams.createBindRpcUrl("TV", "device", "token", "sid", "gsid", SECRET);
        HttpUrl parsed = HttpUrl.parse(url);

        assertNotNull("Valid URL: " + url, parsed);
        assertTrue("Encoded: " + url, url.contains("screenIdSecret=Cix%2Ba%2Fb%3DOQB%3D%3D"));
        assertEquals("Secret as sent", SECRET, parsed.queryParameter(BindParams.SCREEN_ID_SECRET));
        assertEquals("Enforced", BindParams.ENFORCE_SCREEN_ID_SECRET_VALUE, parsed.queryParameter(BindParams.ENFORCE_SCREEN_ID_SECRET));
        assertEquals("Session", "sid", parsed.queryParameter("SID"));
    }

    @Test
    public void testThatRpcUrlWithoutSecretHasNone() {
        String url = BindParams.createBindRpcUrl("TV", "device", "token", "sid", "gsid", null);

        assertFalse("No secret: " + url, url.contains(BindParams.SCREEN_ID_SECRET));
        assertFalse("Not enforced: " + url, url.contains(BindParams.ENFORCE_SCREEN_ID_SECRET));
    }

    private static ScreenId read(String body) {
        return new RegExpTypeAdapter<ScreenId>(ScreenId.class).read(new ByteArrayInputStream(body.getBytes(Charset.forName("UTF-8"))));
    }
}
