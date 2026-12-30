package com.liskovsoft.googleapi.oauth2.impl;

import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.sharedutils.helpers.Helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Locale;

/**
 * An account's sign-in to Google Drive is taken only for its own Google account (see GoogleSignInService#checkAccount)
 */
@RunWith(RobolectricTestRunner.class)
public class DriveAccountCheckTest {
    private final Locale mSavedLocale = Locale.getDefault();

    @After
    public void tearDown() {
        Locale.setDefault(mSavedLocale);
    }

    @Test
    public void sameAccountIsTaken() {
        GoogleSignInService.checkAccount(stored("First@Example.com"), "first@example.com");
    }

    /**
     * The app puts direction marks around the account's email then (see ServiceHelper#combineItems), Drive doesn't
     */
    @Test
    public void sameAccountIsTakenInRightToLeftLanguage() {
        GoogleSignInService.checkAccount(stored(inArabic("first@example.com")), "first@example.com");
    }

    @Test
    public void anotherAccountIsRefused() {
        assertRefused("first@example.com");
        assertRefused(inArabic("first@example.com"));
    }

    private static void assertRefused(String email) {
        try {
            GoogleSignInService.checkAccount(stored(email), "second@example.com");
        } catch (IllegalStateException e) {
            assertEquals("Google Drive was signed in to second@example.com, not first@example.com", e.getMessage());
            return;
        }

        fail("Another account's Drive sign-in was taken");
    }

    private static String inArabic(String email) {
        Locale.setDefault(new Locale("ar"));
        String result = String.valueOf(ServiceHelper.combineText(email));
        assertNotEquals(email, result);

        return result;
    }

    private static YouTubeAccount stored(String email) {
        return YouTubeAccount.from(Helpers.mergeData(0, "First", null, false, "token", email, true, null, "First"));
    }
}
