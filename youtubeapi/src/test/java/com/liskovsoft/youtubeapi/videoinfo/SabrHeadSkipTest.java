package com.liskovsoft.youtubeapi.videoinfo;

import org.junit.After;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A media server whose SABR live head timed out isn't asked for it again for a while (VE0X8AY2: three opens in twenty minutes paid
 * 7.5 s each): the app moves to another client, whose stream is on other servers. Also what a request tells of itself to the probe
 * (see SabrLiveHead.Progress).
 */
public class SabrHeadSkipTest {
    private static final String HOST = "rr5---sn-skiptest.googlevideo.com";
    private static final long SKIP_MS = 5 * 60_000;
    private static final long NOW_MS = 10_000_000;

    @After
    public void tearDown() {
        LiveHeadProbe.forgetSabrHeadTimeouts(HOST);
    }

    @Test
    public void aServerIsntAskedAgainAfterAProbeThatTimedOut() {
        LiveHeadProbe.noteSabrHeadTimedOut(HOST, NOW_MS);

        assertEquals(42_000, LiveHeadProbe.getSabrHeadTimedOutAgoMs(HOST, NOW_MS + 42_000));
        // Till the while is over
        assertEquals(SKIP_MS - 1, LiveHeadProbe.getSabrHeadTimedOutAgoMs(HOST, NOW_MS + SKIP_MS - 1));
        assertEquals(-1, LiveHeadProbe.getSabrHeadTimedOutAgoMs(HOST, NOW_MS + SKIP_MS));
        // And forgotten then: asked again
        assertEquals(-1, LiveHeadProbe.getSabrHeadTimedOutAgoMs(HOST, NOW_MS + 1_000));
    }

    @Test
    public void aHeadThatAnsweredIsAskedAgain() {
        LiveHeadProbe.noteSabrHeadTimedOut(HOST, NOW_MS);
        LiveHeadProbe.forgetSabrHeadTimeouts(HOST);

        assertEquals(-1, LiveHeadProbe.getSabrHeadTimedOutAgoMs(HOST, NOW_MS + 1_000));
    }

    @Test
    public void anotherServerIsAsked() {
        LiveHeadProbe.noteSabrHeadTimedOut(HOST, NOW_MS);

        assertEquals(-1, LiveHeadProbe.getSabrHeadTimedOutAgoMs("rr1---sn-other.googlevideo.com", NOW_MS + 9_000));
        assertEquals(-1, LiveHeadProbe.getSabrHeadTimedOutAgoMs(null, NOW_MS + 9_000));
        // No server: nothing kept
        LiveHeadProbe.noteSabrHeadTimedOut(null, NOW_MS);
        LiveHeadProbe.forgetSabrHeadTimeouts(null);
    }

    @Test
    public void aRequestTellsWhatItWaitsInAndItsServer() {
        SabrLiveHead.Progress progress = new SabrLiveHead.Progress();
        assertEquals("", progress.describe());
        assertNull(progress.getHost());

        progress.at(null, HOST);
        assertEquals(" (" + HOST + ")", progress.describe());

        // The server told before stays
        progress.at(SabrLiveHead.Progress.PHASE_LOOKUP, null);
        assertTrue(progress.describe(), progress.describe().matches(", in lookup \\d+ ms \\(rr5---sn-skiptest\\.googlevideo\\.com\\)"));
        assertEquals(HOST, progress.getHost());
    }

    @Test
    public void aRequestIsStoppedWhenItsProbeGivesUp() {
        SabrLiveHead.Progress progress = new SabrLiveHead.Progress();
        AtomicInteger cancels = new AtomicInteger();
        progress.setCancel(cancels::incrementAndGet);
        assertFalse(progress.isCancelled());
        assertEquals(0, cancels.get());

        progress.cancel();

        assertTrue(progress.isCancelled());
        assertEquals(1, cancels.get());
    }

    /**
     * Given up between two requests of a try (a redirect): the next one is stopped as it's made
     */
    @Test
    public void aRequestMadeAfterItsProbeGaveUpIsStoppedAtOnce() {
        SabrLiveHead.Progress progress = new SabrLiveHead.Progress();
        AtomicInteger cancels = new AtomicInteger();

        progress.cancel();
        progress.setCancel(cancels::incrementAndGet);

        assertEquals(1, cancels.get());
    }
}
