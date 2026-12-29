package com.liskovsoft.youtubeapi.videoinfo.V2;

import com.liskovsoft.youtubeapi.common.helpers.AppClient;
import com.liskovsoft.youtubeapi.service.internal.MediaServiceData;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The VR clients (see AppClient#isVrClient): where they're asked, and as what device
 */
@RunWith(RobolectricTestRunner.class)
public class VrClientOrderTest {
    /**
     * Signed in to the VR app: the Galaxy XR right after TV, the Quest after VISIONOS
     */
    @Test
    public void defaultOrderBeginsTvXrVisionOsQuest() {
        assertEquals(Arrays.asList("TV", "ANDROID_XR", "VISIONOS", "ANDROID_VR"), VideoInfoService.getDefaultClientOrder().subList(0, 4));
    }

    /**
     * Without the VR sign-in they'd go without the account: not asked at all
     */
    @Test
    public void vrClientsSkippedWithoutTheVrSignIn() {
        List<String> order = Arrays.asList("TV", "ANDROID_XR", "VISIONOS", "ANDROID_VR", "TV_SAMSUNG");

        assertEquals(Arrays.asList("TV", "VISIONOS", "TV_SAMSUNG"), VideoInfoService.withoutVrClients(order, false));
    }

    @Test
    public void vrClientsInPlaceWithTheVrSignIn() {
        List<String> order = Arrays.asList("TV", "ANDROID_XR", "VISIONOS", "ANDROID_VR", "TV_SAMSUNG");

        assertEquals(order, VideoInfoService.withoutVrClients(order, true));
    }

    /**
     * A name of no client (e.g. one an older order kept) stays where it is
     */
    @Test
    public void unknownNameStays() {
        assertEquals(Arrays.asList("TV", "GONE"), VideoInfoService.withoutVrClients(Arrays.asList("TV", "ANDROID_VR", "GONE"), false));
    }

    /**
     * Signed out in a unit test (no account): the order the fetches use has neither
     */
    @Test
    public void signedOutOrderHasNoVrClients() {
        List<String> order = MediaServiceData.instance().getClientOrder();

        assertFalse(order.contains("ANDROID_VR"));
        assertFalse(order.contains("ANDROID_XR"));
        assertTrue(MediaServiceData.instance().getChosenClientOrder().contains("ANDROID_XR"));
    }

    /**
     * The client in use is kept as its ordinal: the new one goes last, the others keep theirs
     */
    @Test
    public void xrIsTheLastClient() {
        AppClient[] clients = AppClient.values();

        assertEquals(AppClient.ANDROID_XR, clients[clients.length - 1]);
        assertEquals(AppClient.TV_SAMSUNG, clients[clients.length - 2]);
    }

    /**
     * Its SABR stream says the device its player request did (see SabrManifestParser#createClientInfo in the app)
     */
    @Test
    public void vrClientsSayTheirDevice() {
        assertEquals("ANDROID_VR", AppClient.ANDROID_XR.getClientName());
        assertEquals("Android", AppClient.ANDROID_XR.getOsName());
        assertEquals("14", AppClient.ANDROID_XR.getOsVersion());
        assertEquals("Samsung", AppClient.ANDROID_XR.getDeviceMake());
        assertEquals("SM-I610", AppClient.ANDROID_XR.getDeviceModel());
        assertEquals(34, AppClient.ANDROID_XR.getAndroidSdkVersion());
        assertEquals("Quest 3", AppClient.ANDROID_VR.getDeviceModel());
        assertEquals("12", AppClient.ANDROID_VR.getOsVersion());
        assertTrue(AppClient.ANDROID_XR.getPostData().contains("\"deviceModel\":\"SM-I610\""));
    }

    @Test
    public void onlyTheVrClientsAreVrClients() {
        assertTrue(AppClient.ANDROID_VR.isVrClient());
        assertTrue(AppClient.ANDROID_XR.isVrClient());
        assertFalse(AppClient.TV.isVrClient());
        assertFalse(AppClient.ANDROID_XR.isAuthSupported());
        assertEquals(null, AppClient.TV.getDeviceMake());
        assertEquals(0, AppClient.TV.getAndroidSdkVersion());
    }
}
