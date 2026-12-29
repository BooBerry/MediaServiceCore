package com.liskovsoft.youtubeapi.service.internal;

import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.sharedutils.helpers.Helpers;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * An account's sign-in to the YouTube VR app (see YouTubeAccountManager#vrSignInObserve): kept with it, and only for its own Google
 * account
 */
public class VrSignInTest {
    @Test
    public void vrTokenIsKept() {
        YouTubeAccount account = stored("Nathan", "first@example.com");
        account.setVrRefreshToken("vr-token");

        YouTubeAccount restored = YouTubeAccount.from(account.toString());

        assertEquals("vr-token", restored.getVrRefreshToken());
        assertTrue(restored.isVrSignedIn());
        assertEquals("refresh-token-first@example.com", restored.getRefreshToken());
    }

    /**
     * As kept before the VR sign-in: eleven fields
     */
    @Test
    public void accountKeptBeforeHasNoVrSignIn() {
        YouTubeAccount account = YouTubeAccount.from(Helpers.mergeData(0, "Nathan", null, true, "token", "first@example.com", true, null,
                "Nathan", "Nathan", null));

        assertNull(account.getVrRefreshToken());
        assertFalse(account.isVrSignedIn());
        assertEquals("token", account.getRefreshToken());
    }

    /**
     * Read again from YouTube on every start, without it (see YouTubeAccountManager#syncStorage): the stored one's is kept
     */
    @Test
    public void readAgainKeepsTheVrToken() {
        YouTubeAccount stored = stored("Nathan", "first@example.com");
        stored.setVrRefreshToken("vr-token");
        AccountList accounts = new AccountList();
        accounts.add(stored);

        YouTubeAccount readAgain = YouTubeAccount.from(Helpers.mergeData(0, "Nathan", null, false, "-", "first@example.com", true, null,
                "Nathan"));
        readAgain.setRefreshToken(stored.getRefreshToken());
        accounts.add(readAgain);

        assertEquals(1, accounts.size());
        assertEquals("vr-token", ((YouTubeAccount) accounts.get(0)).getVrRefreshToken());
    }

    @Test
    public void vrSignInOfTheSameAccount() {
        YouTubeAccountManager.checkVrAccount(stored("Nathan", "First@Example.com"), Arrays.asList(vrAccount("first@example.com"),
                vrAccount("@brand")));
    }

    /**
     * In a right-to-left language the emails have direction marks (see ServiceHelper#combineItems), the one stored before it was chosen none
     */
    @Test
    public void vrSignInOfTheSameAccountInAnotherLanguage() {
        String marked = "\u200F\u202Afirst@example.com\u202C\u200F";

        YouTubeAccountManager.checkVrAccount(stored("Nathan", "first@example.com"), Collections.singletonList(vrAccount(marked)));
        YouTubeAccountManager.checkVrAccount(stored("Nathan", marked), Collections.singletonList(vrAccount("first@example.com")));
    }

    /**
     * The code entered for another Google account: its token would go with this account's videos as another one's
     */
    @Test
    public void vrSignInOfAnotherAccountIsRefused() {
        try {
            YouTubeAccountManager.checkVrAccount(stored("Nathan", "first@example.com"), Collections.singletonList(vrAccount("second@example.com")));
            fail("Another account's VR sign-in was taken");
        } catch (IllegalStateException e) {
            assertEquals("The VR app was signed in to second@example.com, not first@example.com", e.getMessage());
        }
    }

    @Test
    public void vrSignInWithoutAccountsIsRefused() {
        try {
            YouTubeAccountManager.checkVrAccount(stored("Nathan", "first@example.com"), Collections.emptyList());
            fail("A VR sign-in of no account was taken");
        } catch (IllegalStateException e) {
            assertEquals("The VR app was signed in to another account, not first@example.com", e.getMessage());
        }
    }

    /**
     * Without an email the account can't be checked: taken
     */
    @Test
    public void accountWithoutEmailIsNotChecked() {
        YouTubeAccount account = YouTubeAccount.from(Helpers.mergeData(0, "Nathan", null, false, "token", null, true, null, "Nathan"));

        YouTubeAccountManager.checkVrAccount(account, Collections.singletonList(vrAccount("second@example.com")));
    }

    private static YouTubeAccount stored(String name, String email) {
        return YouTubeAccount.from(Helpers.mergeData(0, name, null, false, "refresh-token-" + email, email, true, null, name));
    }

    private static AccountInt vrAccount(String email) {
        return new AccountInt() {
            @Override
            public String getEmail() {
                return email;
            }
        };
    }
}
