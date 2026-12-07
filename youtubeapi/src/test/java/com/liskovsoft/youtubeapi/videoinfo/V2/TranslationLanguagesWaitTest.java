package com.liskovsoft.youtubeapi.videoinfo.V2;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.FutureTask;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A fetch with no translation languages kept waits for this run's check of them a second at most: they're only for the subtitle menu,
 * and the check goes on for the next video. EV8S1ENN zqT0j13dZx4 waited 4.3 s for it with subtitles off (see
 * VideoInfoService#applyFixesIfNeeded).
 */
@RunWith(RobolectricTestRunner.class)
public class TranslationLanguagesWaitTest {
    @Test
    public void theFetchWaitsASecondAtMost() throws Exception {
        assertEquals(1_000, getStaticLong("TRANSLATION_LANGUAGES_WAIT_MS"));
    }

    /**
     * Never run, the check can't end: told as not waited for to its end once the bound is past (1 ms here), not waited for till it ends
     */
    @Test
    public void aCheckStillGoingIsntWaitedForPastTheBound() throws Exception {
        FutureTask<Void> check = new FutureTask<>(() -> null);

        assertFalse(awaitCheck(check, 1));
        assertFalse(check.isDone());
    }

    @Test
    public void anEndedCheckOrNoneIsWaitedFor() throws Exception {
        FutureTask<Void> check = new FutureTask<>(() -> null);
        check.run();

        assertTrue(awaitCheck(check, 1));
        assertTrue(awaitCheck(null, 1));
    }

    private static boolean awaitCheck(FutureTask<Void> check, long timeoutMs) throws Exception {
        Method method = VideoInfoService.class.getDeclaredMethod("awaitCheck", FutureTask.class, long.class);
        method.setAccessible(true);

        return (Boolean) method.invoke(null, check, timeoutMs);
    }

    private static long getStaticLong(String name) throws Exception {
        Field field = VideoInfoService.class.getDeclaredField(name);
        field.setAccessible(true);

        return field.getLong(null);
    }
}
