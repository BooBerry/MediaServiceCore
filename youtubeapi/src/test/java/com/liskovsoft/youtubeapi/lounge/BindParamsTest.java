package com.liskovsoft.youtubeapi.lounge;

import okhttp3.HttpUrl;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Offline: the listening request of the lounge carries the device's name as its owner typed it (see LoungeService)
 */
public class BindParamsTest {
    @Test
    public void testThatNameWithHashKeepsTheRestOfTheUrl() {
        // A '#' left as is starts the fragment: the token, session and secret after it weren't sent
        HttpUrl parsed = parse("Bedroom #2 (Electric Eel)");

        assertEquals("Bedroom #2 (Electric Eel)", parsed.queryParameter("name"));
        assertEquals("device", parsed.queryParameter("id"));
        assertEquals("token", parsed.queryParameter("loungeIdToken"));
        assertEquals("sid", parsed.queryParameter("SID"));
        assertEquals("gsid", parsed.queryParameter("gsessionid"));
        assertEquals("Cix+a/b=", parsed.queryParameter(BindParams.SCREEN_ID_SECRET));
        assertEquals(BindParams.ENFORCE_SCREEN_ID_SECRET_VALUE, parsed.queryParameter(BindParams.ENFORCE_SCREEN_ID_SECRET));
        assertNull(parsed.fragment());
    }

    @Test
    public void testThatNameKeepsItsQueryCharacters() {
        assertEquals("Tom & Jerry's TV", parse("Tom & Jerry's TV").queryParameter("name"));
        assertEquals("TV+", parse("TV+").queryParameter("name"));
        assertEquals("100%41", parse("100%41").queryParameter("name"));
        assertEquals("a=b?c/d", parse("a=b?c/d").queryParameter("name"));
    }

    @Test
    public void testThatNameAddsNoParameter() {
        // A '&' left as is made the rest of the name a parameter of its own
        HttpUrl parsed = parse("Tom & Jerry's TV");

        assertFalse(parsed.queryParameterNames().contains(" Jerry's TV"));
        assertEquals(1, parsed.queryParameterValues("name").size());
    }

    private static HttpUrl parse(String screenName) {
        String url = BindParams.createBindRpcUrl(screenName, "device", "token", "sid", "gsid", "Cix+a/b=");
        HttpUrl parsed = HttpUrl.parse(url);

        assertNotNull("Valid URL: " + url, parsed);

        return parsed;
    }
}
