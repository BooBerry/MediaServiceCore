package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLHandshakeException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * N888ND4C #9-#15: TV_SAMSUNG's streams answered 403, each video was moved to VISIONOS, which asked for a sign-in every time ("Sign in to
 * confirm you're not a bot"), and TV_DOWNGRADED played. A client at the bot check is asked after the others for a while (see
 * VideoInfoService#noteBotChecks). #25-#36: WEB's poToken failed TLS to www.google.com after four clients had answered, and ended the
 * fetch (see VideoInfoService#isOwnConnectionFailure).
 */
@RunWith(RobolectricTestRunner.class)
public class BotCheckTest {
    private static final AppClient[] ORDER = {AppClient.TV, AppClient.TV_SAMSUNG, AppClient.VISIONOS, AppClient.TV_DOWNGRADED, AppClient.WEB};
    private static final String VIDEO_ID = "YiJJlaOeEsA";

    @Before
    public void setUp() {
        getService().clearBotChecks();
        getService().clearPickedClient();
        BotChecks.reset();
    }

    @After
    public void tearDown() {
        getService().clearBotChecks();
        getService().clearPickedClient();
    }

    @Test
    public void aClientThatAskedForASignInOfAVideoAnotherPlayedIsAskedLast() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.VISIONOS, answer("LOGIN_REQUIRED"));
        answers.put(AppClient.TV_DOWNGRADED, answer("OK"));

        getService().noteBotChecks(answers, AppClient.TV_DOWNGRADED);

        assertTrue(getService().isAtBotCheck(AppClient.VISIONOS));
        assertFalse(getService().isAtBotCheck(AppClient.TV_DOWNGRADED));
        // Switched to it (switch_next_client_now): the fetch begins past it
        assertEquals(Arrays.asList(AppClient.TV_DOWNGRADED, AppClient.WEB, AppClient.TV, AppClient.TV_SAMSUNG, AppClient.VISIONOS),
                getService().getAskOrder(null, ORDER, AppClient.VISIONOS));
    }

    /**
     * 835A3C7V, MZRKFQXG: a start on another client said only "TV at the bot check 2 s ago", and the check was in no record. It's kept
     * for the diagnostics: which client, of the one that played after it, and its answer.
     */
    @Test
    public void aBotCheckIsKeptForTheDiagnostics() throws Exception {
        getService().noteBotChecks(answers(AppClient.VISIONOS, answer("LOGIN_REQUIRED")), AppClient.TV_DOWNGRADED);

        List<BotChecks.Check> checks = BotChecks.snapshot();
        assertEquals(1, checks.size());
        assertEquals("VISIONOS", checks.get(0).client);
        assertEquals("TV_DOWNGRADED", checks.get(0).playedOn);
        assertEquals("LOGIN_REQUIRED", checks.get(0).status);
    }

    /**
     * Picked for the video (e.g. by the user in the player): asked first, as picked
     */
    @Test
    public void aClientPickedForTheVideoIsAskedFirstAtTheBotCheckToo() throws Exception {
        getService().noteBotChecks(answers(AppClient.VISIONOS, answer("LOGIN_REQUIRED")), AppClient.TV_DOWNGRADED);
        getService().pickClient(VIDEO_ID, AppClient.VISIONOS);

        assertEquals(AppClient.VISIONOS, getService().getAskOrder(VIDEO_ID, ORDER, AppClient.VISIONOS).get(0));
    }

    /**
     * Refused for the viewer's age, or for another reason (e.g. blocked in the country): the video's, not the session's
     */
    @Test
    public void onlyASignInNotForTheAgeIsTheBotCheck() throws Exception {
        getService().noteBotChecks(answers(AppClient.VISIONOS, ageGated("LOGIN_REQUIRED")), AppClient.TV_DOWNGRADED);
        getService().noteBotChecks(answers(AppClient.TV, answer("UNPLAYABLE")), AppClient.TV_DOWNGRADED);

        assertFalse(getService().isAtBotCheck(AppClient.VISIONOS));
        assertFalse(getService().isAtBotCheck(AppClient.TV));
        assertEquals(Arrays.asList(ORDER), getService().getAskOrder(null, ORDER, AppClient.TV));
    }

    /**
     * It played a video since: the bot check is over
     */
    @Test
    public void aClientThatPlaysIsNoLongerAtTheBotCheck() throws Exception {
        getService().noteBotChecks(answers(AppClient.VISIONOS, answer("LOGIN_REQUIRED")), AppClient.TV_DOWNGRADED);
        getService().noteBotChecks(answers(AppClient.VISIONOS, answer("OK")), AppClient.VISIONOS);

        assertFalse(getService().isAtBotCheck(AppClient.VISIONOS));
    }

    /**
     * Another client answered: the failure is the client's own (e.g. its poToken's host), the next one is asked. None did: the network
     * may be down, the fetch fails as before. Not a connection's failure: thrown as before.
     */
    @Test
    public void aClientThatCouldNotConnectAfterAnotherAnsweredIsPassed() throws Exception {
        RuntimeException tls = new IllegalStateException("Interrupted OkHttp request to https://www.google.com/js/th/x.js",
                new SSLHandshakeException("Connection closed by peer"));
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, null);

        assertFalse(VideoInfoService.isOwnConnectionFailure(tls, answers));

        answers.put(AppClient.TV_SAMSUNG, answer("UNPLAYABLE"));

        assertTrue(VideoInfoService.isOwnConnectionFailure(tls, answers));
        assertFalse(VideoInfoService.isOwnConnectionFailure(new IllegalStateException("Unexpected token", new IOException()), answers));
    }

    private static Map<AppClient, VideoInfo> answers(AppClient client, VideoInfo answer) {
        Map<AppClient, VideoInfo> result = new HashMap<>();
        result.put(client, answer);

        return result;
    }

    private static VideoInfo ageGated(String status) throws Exception {
        VideoInfo info = answer(status);
        Field ageGateReason = VideoInfo.class.getDeclaredField("mAgeGateReason");
        ageGateReason.setAccessible(true);
        ageGateReason.set(info, 1);

        return info;
    }

    private static VideoInfo answer(String status) throws Exception {
        VideoInfo info = new VideoInfo();
        Field field = VideoInfo.class.getDeclaredField("mPlayabilityStatus");
        field.setAccessible(true);
        field.set(info, status);

        return info;
    }

    private static VideoInfoService getService() {
        return VideoInfoService.instance();
    }
}
