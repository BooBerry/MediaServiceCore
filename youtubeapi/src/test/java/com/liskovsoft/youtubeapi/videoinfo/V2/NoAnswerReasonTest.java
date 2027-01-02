package com.liskovsoft.youtubeapi.videoinfo.V2;

import android.os.Looper;

import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService.NoAnswerReason;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.ConnectException;

import io.reactivex.observers.TestObserver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.robolectric.Shadows.shadowOf;

/**
 * With the network refusing every request, a fetch of the formats failed with "fromNullable result is null" alone: each client's attempt
 * had taken its own reason, and the player stayed black, saying nothing (see VideoInfoService#getVideoInfo).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class NoAnswerReasonTest {
    /**
     * The clients' after it are the same failure most often, or the poToken's of another host
     */
    @Test
    public void theFirstClientsReasonIsKept() {
        NoAnswerReason reason = new NoAnswerReason();
        assertNull(reason.get());

        // An empty answer: it says nothing
        reason.note(null);
        reason.note("refused (www.youtube.com)");
        reason.note("TLS failed (www.google.com)");
        reason.note(null);

        assertEquals("refused (www.youtube.com)", reason.get());
    }

    /**
     * A client whose own poToken couldn't connect throws it: its request was never made
     */
    @Test
    public void aPoTokensFailureNamesItsHost() {
        NoAnswerReason reason = new NoAnswerReason();

        reason.note(ConnectionErrors.describeWithHost(new IllegalStateException(
                "Interrupted OkHttp request to https://www.google.com/js/th/a.js", new ConnectException("ECONNREFUSED"))));

        assertEquals("refused (www.google.com)", reason.get());
    }

    /**
     * What the fetch tells is what its error says (see RxHelper#NULL_RESULT)
     */
    @Test
    public void theFetchsErrorSaysIt() throws Exception {
        NoAnswerReason reason = new NoAnswerReason();
        reason.note("refused (www.youtube.com)");

        TestObserver<Object> observer = RxHelper.fromCallable(() -> {
            RetrofitHelper.setFailureReason(reason.get());
            return null;
        }).test();

        // Delivered on the main thread
        for (int i = 0; i < 1_500 && observer.errorCount() == 0; i++) {
            Thread.sleep(20);
            shadowOf(Looper.getMainLooper()).idle();
        }

        assertEquals("fromNullable result is null: refused (www.youtube.com)", observer.errors().get(0).getMessage());
    }
}
