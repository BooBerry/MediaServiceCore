package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 4Z0TV6X2 #1, #2: every client said "This video is unavailable" (ERROR), and asking them all took 7-9 s, WEB's poToken 5.4-5.7 s of
 * it. In 1,432 starts no client played a video after a TV client had said so: the others aren't asked once the TV clients all have.
 */
@RunWith(RobolectricTestRunner.class)
public class GoneOnTvClientsTest {
    private static final AppClient[] ORDER = {AppClient.TV, AppClient.TV_SAMSUNG, AppClient.VISIONOS, AppClient.TV_DOWNGRADED,
            AppClient.WEB, AppClient.WEB_EMBED, AppClient.IOS};

    @Test
    public void goneOnEveryTvClient() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, answer("ERROR"));
        answers.put(AppClient.TV_SAMSUNG, answer("ERROR"));
        answers.put(AppClient.VISIONOS, answer("ERROR"));
        assertFalse(VideoInfoService.isGoneOnTvClients(ORDER, answers));

        answers.put(AppClient.TV_DOWNGRADED, answer("ERROR"));
        assertTrue(VideoInfoService.isGoneOnTvClients(ORDER, answers));
    }

    /**
     * One said otherwise, or gave no answer: the others are asked as before
     */
    @Test
    public void notGoneWhenATvClientSaidOtherwise() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, answer("ERROR"));
        answers.put(AppClient.TV_SAMSUNG, answer("LOGIN_REQUIRED"));
        answers.put(AppClient.VISIONOS, answer("ERROR"));
        answers.put(AppClient.TV_DOWNGRADED, answer("ERROR"));
        assertFalse(VideoInfoService.isGoneOnTvClients(ORDER, answers));

        answers.put(AppClient.TV_SAMSUNG, null);
        assertFalse(VideoInfoService.isGoneOnTvClients(ORDER, answers));
    }

    /**
     * YYPVQBK7 #1, a private video: the TV clients that send the account said ERROR, VISIONOS (which doesn't) asked for a sign-in
     */
    @Test
    public void aSignInAskedByVisionOsIsntOtherwise() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, answer("ERROR"));
        answers.put(AppClient.TV_SAMSUNG, answer("ERROR"));
        answers.put(AppClient.VISIONOS, answer("LOGIN_REQUIRED"));
        answers.put(AppClient.TV_DOWNGRADED, answer("ERROR"));

        assertTrue(VideoInfoService.isGoneOnTvClients(ORDER, answers));
    }

    /**
     * VISIONOS refused it for the viewer's age, or it's the only TV client that answered: the others are asked as before
     */
    @Test
    public void aSignInAskedByVisionOsAloneOrForTheAgeIsOtherwise() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, answer("ERROR"));
        answers.put(AppClient.TV_SAMSUNG, answer("ERROR"));
        VideoInfo ageGated = answer("LOGIN_REQUIRED");
        Field ageGateReason = VideoInfo.class.getDeclaredField("mAgeGateReason");
        ageGateReason.setAccessible(true);
        ageGateReason.set(ageGated, 1);
        answers.put(AppClient.VISIONOS, ageGated);
        answers.put(AppClient.TV_DOWNGRADED, answer("ERROR"));
        assertFalse(VideoInfoService.isGoneOnTvClients(ORDER, answers));

        Map<AppClient, VideoInfo> visionOsOnly = new HashMap<>();
        visionOsOnly.put(AppClient.VISIONOS, answer("LOGIN_REQUIRED"));
        assertFalse(VideoInfoService.isGoneOnTvClients(new AppClient[]{AppClient.VISIONOS, AppClient.WEB}, visionOsOnly));
    }

    /**
     * WEB_EMBED says ERROR of a video that can't be embedded, which WEB_SAFARI and IOS played (97MSK8B6): not one of them
     */
    @Test
    public void webEmbedsErrorIsntGone() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.WEB_EMBED, answer("ERROR"));

        assertFalse(VideoInfoService.isGoneOnTvClients(new AppClient[]{AppClient.WEB_EMBED, AppClient.WEB_SAFARI, AppClient.IOS},
                answers));
    }

    /**
     * An order without some of them: the ones it has
     */
    @Test
    public void theOrdersTvClientsOnly() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, answer("ERROR"));
        answers.put(AppClient.VISIONOS, answer("ERROR"));

        assertTrue(VideoInfoService.isGoneOnTvClients(new AppClient[]{AppClient.WEB_EMBED, AppClient.WEB, AppClient.TV,
                AppClient.VISIONOS}, answers));
    }

    /**
     * 38SJBX4C #2: TV, TV_SAMSUNG and TV_DOWNGRADED said "Sign in to your primary account to confirm your age" (UNPLAYABLE), VISIONOS
     * "Sign in to confirm your age", each refused for the age: the others weren't asked anymore. One that isn't, or isn't asked yet:
     * they are.
     */
    @Test
    public void ageGatedOnEveryTvClient() throws Exception {
        Map<AppClient, VideoInfo> answers = new HashMap<>();
        answers.put(AppClient.TV, ageGated("UNPLAYABLE"));
        answers.put(AppClient.TV_SAMSUNG, ageGated("UNPLAYABLE"));
        answers.put(AppClient.VISIONOS, ageGated("LOGIN_REQUIRED"));
        assertFalse(VideoInfoService.isAgeGatedOnTvClients(ORDER, answers));

        answers.put(AppClient.TV_DOWNGRADED, answer("LOGIN_REQUIRED"));
        assertFalse(VideoInfoService.isAgeGatedOnTvClients(ORDER, answers));

        answers.put(AppClient.TV_DOWNGRADED, ageGated("UNPLAYABLE"));
        assertTrue(VideoInfoService.isAgeGatedOnTvClients(ORDER, answers));
        assertFalse(VideoInfoService.isAgeGatedOnTvClients(new AppClient[]{AppClient.WEB, AppClient.IOS}, answers));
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
}
