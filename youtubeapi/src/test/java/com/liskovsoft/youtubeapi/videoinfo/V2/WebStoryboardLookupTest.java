package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.videoinfo.models.VideoInfo;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class WebStoryboardLookupTest {
    private static final String SPEC = "https://i.ytimg.com/sb/video1/storyboard3_L$L/$N.jpg|320#180#355#3#3#10000#M$M#rs$sig";
    private final List<String> mAsked = new ArrayList<>();
    private VideoInfo mAnswer;
    private long mNowMs = 5_000;
    private final WebStoryboardLookup mLookup = new WebStoryboardLookup(videoId -> {
        mAsked.add(videoId);
        return mAnswer;
    }, () -> mNowMs);

    @After
    public void tearDown() {
        WebStoryboardLookup.setListener(null);
    }

    @Test
    public void theSameVideoIsAskedOnce() throws Exception {
        mAnswer = answer("OK", SPEC);

        assertEquals(SPEC, mLookup.getSpec("video1"));
        assertEquals(SPEC, mLookup.getSpec("video1"));
        assertEquals(SPEC, mLookup.getSpec("video2"));
        assertEquals(Arrays.asList("video1", "video2"), mAsked);
    }

    @Test
    public void aVideoWithNoneIsntAskedAgain() throws Exception {
        mAnswer = answer("OK", null);

        assertNull(mLookup.getSpec("video1"));
        assertNull(mLookup.getSpec("video1"));
        assertEquals(1, mAsked.size());
    }

    /**
     * E.g. "Sign in to confirm you're not a bot": every video would be asked for nothing
     */
    @Test
    public void aRefusalPausesTheRequests() throws Exception {
        mAnswer = answer("LOGIN_REQUIRED", null);
        assertFails("video1", "sign-in");

        mAnswer = answer("OK", SPEC);
        mNowMs += VideoInfoService.BOT_CHECK_SKIP_MS - 1;
        assertFails("video2", "refused lately");
        assertEquals(1, mAsked.size());

        mNowMs++;
        assertEquals(SPEC, mLookup.getSpec("video2"));
    }

    @Test
    public void anAgeGatedVideoPausesNothing() throws Exception {
        mAnswer = answer("LOGIN_REQUIRED", null);
        set(mAnswer, "mAgeGateReason", 1);
        assertNull(mLookup.getSpec("video1"));

        mAnswer = answer("OK", SPEC);
        assertEquals(SPEC, mLookup.getSpec("video2"));
    }

    @Test
    public void aFailedRequestIsMadeAgain() throws Exception {
        mAnswer = null;
        assertFails("video1", "empty answer");

        mAnswer = answer("OK", SPEC);
        assertEquals(SPEC, mLookup.getSpec("video1"));
    }

    /**
     * For the diagnostics: how each went. Not the video's again, answered without a request.
     */
    @Test
    public void eachLookupIsTold() throws Exception {
        List<WebStoryboardLookup.Lookup> told = new ArrayList<>();
        WebStoryboardLookup.setListener(told::add);
        mAnswer = answer("OK", SPEC);
        mLookup.getSpec("video1");
        mLookup.getSpec("video1");
        mAnswer = answer("LOGIN_REQUIRED", null);
        set(mAnswer, "mAgeGateReason", 1);
        set(mAnswer, "mPlayabilityReason", "Sign in to confirm your age");
        mLookup.getSpec("video2");
        mAnswer = null;
        assertFails("video3", "empty answer");
        mAnswer = answer("LOGIN_REQUIRED", null);
        set(mAnswer, "mPlayabilityReason", "Sign in to confirm you're not a bot");
        assertFails("video4", "sign-in");
        assertFails("video5", "refused lately");

        assertEquals(5, told.size());
        assertLookup(told.get(0), "video1", WebStoryboardLookup.RESULT_OK, "320x180", null);
        assertLookup(told.get(1), "video2", WebStoryboardLookup.RESULT_NONE, null, "LOGIN_REQUIRED: Sign in to confirm your age");
        assertLookup(told.get(2), "video3", WebStoryboardLookup.RESULT_FAILED, null, "empty answer");
        assertLookup(told.get(3), "video4", WebStoryboardLookup.RESULT_REFUSED, null, "LOGIN_REQUIRED: Sign in to confirm you're not a bot");
        assertLookup(told.get(4), "video5", WebStoryboardLookup.RESULT_PAUSED, null, null);
        assertEquals(0, told.get(0).ms);
        assertEquals("not asked", -1, told.get(4).ms);
    }

    /**
     * Another video opened while it was asked: dropped, not failed
     */
    @Test
    public void aFailureIsToldAndADropIsnt() {
        List<WebStoryboardLookup.Lookup> told = new ArrayList<>();
        WebStoryboardLookup.setListener(told::add);
        IOException timeout = new SocketTimeoutException("timeout");

        assertThrows(IllegalStateException.class, () -> failing(timeout).getSpec("video1"));
        assertThrows(IllegalStateException.class, () -> failing(new IOException("Canceled")).getSpec("video2"));

        assertEquals(1, told.size());
        assertLookup(told.get(0), "video1", WebStoryboardLookup.RESULT_FAILED, null, null);
        assertSame(timeout, told.get(0).error.getCause());
    }

    private static WebStoryboardLookup failing(IOException error) {
        return new WebStoryboardLookup(videoId -> {
            throw new IllegalStateException(error);
        }, () -> 0);
    }

    private static void assertLookup(WebStoryboardLookup.Lookup lookup, String videoId, String result, String frames, String reason) {
        assertEquals(videoId, lookup.videoId);
        assertEquals(result, lookup.result);
        assertEquals(frames, lookup.frames);
        assertEquals(reason, lookup.reason);
    }

    private void assertFails(String videoId, String reason) {
        String message = assertThrows(IllegalStateException.class, () -> mLookup.getSpec(videoId)).getMessage();
        assertTrue(message, message.startsWith("fromNullable result is null: ") && message.contains(reason));
    }

    private static VideoInfo answer(String status, String spec) throws Exception {
        VideoInfo result = new VideoInfo();
        set(result, "mPlayabilityStatus", status);
        set(result, "mStoryboardSpec", spec);

        return result;
    }

    private static void set(VideoInfo info, String name, Object value) throws Exception {
        Field field = VideoInfo.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(info, value);
    }
}
