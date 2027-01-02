package com.liskovsoft.youtubeapi.actions;

import com.liskovsoft.youtubeapi.actions.models.ActionResult;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.common.helpers.tests.TestHelpers;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.youtubeapi.browse.v2.BrowseService2;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLog;
import java.util.List;

import kotlin.Pair;
import retrofit2.Call;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

@RunWith(RobolectricTestRunner.class)
public class ActionsApiTest {
    private static final int SUBSCRIBED_TRIES = 10;
    private static final long SUBSCRIBED_TRY_MS = 2_000;
    private ActionsApi mActionsManager;

    @Before
    public void setUp() {
        // fix issue: No password supplied for PKCS#12 KeyStore
        // https://github.com/robolectric/robolectric/issues/5115
        System.setProperty("javax.net.ssl.trustStoreType", "JKS");

        ShadowLog.stream = System.out; // catch Log class output

        mActionsManager = RetrofitHelper.create(ActionsApi.class);

        RetrofitOkHttpHelper.setDisableCompression(true);
        RetrofitOkHttpHelper.getAuthHeaders().put("Authorization", TestHelpers.getAuthorization());
    }

    @Test
    public void testThatLikeIsWorking() {
        testThatLikeIsWorking(TestHelpers.VIDEO_ID_3);
        testThatLikeIsWorking(TestHelpers.VIDEO_ID_CAPTIONS);
    }

    /**
     * The test account is left as it was, whatever fails: not subscribed
     */
    @Test
    public void testThatSubscribeIsWorking() throws InterruptedException {
        try {
            testThatSubscribeIsWorking(TestHelpers.CHANNEL_ID_UNSUBSCRIBED);
        } finally {
            testThatUnsubscribeIsWorking(TestHelpers.CHANNEL_ID_UNSUBSCRIBED);
        }
    }

    private void testThatLikeIsWorking(String videoId) {
        Call<ActionResult> wrapper =
                mActionsManager.setLike(ActionsApiHelper.getLikeActionQuery(videoId));

        ActionResult actionResult = RetrofitHelper.get(wrapper);
        assertNotNull("Like result not null", actionResult);
    }

    private void testThatSubscribeIsWorking(String channelId) throws InterruptedException {
        Call<ActionResult> wrapper =
                mActionsManager.subscribe(ActionsApiHelper.getSubscribeActionQuery(channelId, null));

        ActionResult actionResult = RetrofitHelper.get(wrapper);
        assertNotNull("Subscribe result not null", actionResult);
        assertSubscribed(channelId, true);
    }

    private void testThatUnsubscribeIsWorking(String channelId) throws InterruptedException {
        Call<ActionResult> wrapper =
                mActionsManager.unsubscribe(ActionsApiHelper.getSubscribeActionQuery(channelId, null));

        ActionResult actionResult = RetrofitHelper.get(wrapper);
        assertNotNull("Unsubscribe result not null", actionResult);
        assertSubscribed(channelId, false);
    }

    /**
     * As the channel's page has it, which the app's Subscribe button is set by. It may be a few seconds behind.
     */
    private void assertSubscribed(String channelId, boolean isSubscribed) throws InterruptedException {
        Boolean result = null;

        for (int i = 0; i < SUBSCRIBED_TRIES; i++) {
            result = isSubscribed(channelId);

            if (result != null && result == isSubscribed) {
                return;
            }

            Thread.sleep(SUBSCRIBED_TRY_MS);
        }

        assertEquals("The channel's page says it's subscribed", isSubscribed, result);
    }

    private static Boolean isSubscribed(String channelId) {
        Pair<List<MediaGroup>, String> page = new BrowseService2().getChannel(channelId, null);

        assertNotNull("Channel page not null", page);

        return page.getFirst().get(0).isChannelSubscribed();
    }
}