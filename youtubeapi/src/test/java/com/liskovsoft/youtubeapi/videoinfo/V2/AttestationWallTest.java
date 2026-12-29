package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.common.helpers.AppClient;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The DuneHD (WebView 83) never got WEB's attestation: past its grace period, WEB's SABR stream held back the media and the app switched
 * the client, yet each open began at the user's WEB_EMBED and WEB again (0VE934JH #1, EZTWPPQ3 #1, 5VDGKNSN #1: 13.6 s starts). A
 * client at the wall is asked after the others for a while (see VideoInfoService#onAttestationWall).
 */
@RunWith(RobolectricTestRunner.class)
public class AttestationWallTest {
    private static final AppClient[] DUNE_ORDER = {AppClient.WEB_EMBED, AppClient.WEB, AppClient.TV, AppClient.VISIONOS};

    @Before
    public void setUp() {
        getService().clearAttestationWalls();
        getService().clearPickedClient();
    }

    @After
    public void tearDown() {
        getService().clearAttestationWalls();
        getService().clearPickedClient();
    }

    @Test
    public void aClientAtTheWallIsAskedLast() {
        assertEquals(Arrays.asList(DUNE_ORDER), getService().getAskOrder(null, DUNE_ORDER, AppClient.WEB_EMBED));

        getService().onAttestationWall(AppClient.WEB);

        assertEquals(Arrays.asList(AppClient.WEB_EMBED, AppClient.TV, AppClient.VISIONOS, AppClient.WEB),
                getService().getAskOrder(null, DUNE_ORDER, AppClient.WEB_EMBED));
        // Begun at it (e.g. the login skip's), it's still last
        assertEquals(Arrays.asList(AppClient.TV, AppClient.VISIONOS, AppClient.WEB_EMBED, AppClient.WEB),
                getService().getAskOrder(null, DUNE_ORDER, AppClient.WEB));
    }

    /**
     * Picked for the video (e.g. by the user in the player): asked first, as picked
     */
    @Test
    public void aClientPickedForTheVideoIsAskedFirstAtTheWallToo() {
        getService().onAttestationWall(AppClient.WEB);
        getService().pickClient("K4-VOm7uob8", AppClient.WEB);

        assertEquals(AppClient.WEB, getService().getAskOrder("K4-VOm7uob8", DUNE_ORDER, AppClient.WEB).get(0));
    }

    /**
     * Kept for the runs after this one: what's kept is read back, the walls whose time has passed left out
     */
    @Test
    public void theWallsAreKeptTillTheirTime() {
        long now = System.currentTimeMillis();
        Map<AppClient, Long> walls = VideoInfoService.readWalls("WEB:" + (now + 60_000) + ",TV:" + (now - 1) + ",NOT_A_CLIENT:" + (now + 60_000));

        assertEquals(Collections.singletonMap(AppClient.WEB, now + 60_000), walls);
        assertEquals("WEB:" + (now + 60_000), VideoInfoService.writeWalls(walls));
        assertTrue(VideoInfoService.readWalls(null).isEmpty());
    }

    @Test
    public void aWallIsForAWhile() {
        getService().onAttestationWall(AppClient.WEB);

        assertTrue(getService().isAtAttestationWall(AppClient.WEB));
        assertFalse(getService().isAtAttestationWall(AppClient.TV));
    }

    private static VideoInfoService getService() {
        return VideoInfoService.instance();
    }
}
