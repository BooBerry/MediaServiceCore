package com.liskovsoft.youtubeapi.service.internal;

import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class YouTubeAccountManagerTest {
    /**
     * Stored before each account had a profile of its own: the accounts with the same name shared the one named after it
     */
    @Test
    public void sameNameRestoredGetProfilesOfTheirOwn() {
        List<Account> accounts = listOf(
                stored("Nathan Grennan", "first@example.com"), stored("Other", "other@example.com"),
                stored("Nathan Grennan", "second@example.com"));

        assertTrue(YouTubeAccountManager.assignProfileNames(accounts, true));

        assertEquals("Nathan_Grennan", accounts.get(0).getProfileName());
        assertNull(accounts.get(0).getSharedProfileName());
        assertEquals("Other", accounts.get(1).getProfileName());
        assertNull(accounts.get(1).getSharedProfileName());
        assertEquals("Nathan_Grennan#2", accounts.get(2).getProfileName());
        assertEquals("Nathan_Grennan", accounts.get(2).getSharedProfileName());
    }

    /**
     * Signed in after: it never shared one, so it starts from the defaults
     */
    @Test
    public void sameNameAddedLaterStartsWithItsOwn() {
        List<Account> accounts = listOf(stored("Nathan Grennan", "first@example.com"));
        YouTubeAccountManager.assignProfileNames(accounts, true);

        accounts.add(stored("Nathan Grennan", "second@example.com"));
        accounts.add(stored("Nathan Grennan", "third@example.com"));

        assertTrue(YouTubeAccountManager.assignProfileNames(accounts, false));
        assertEquals("Nathan_Grennan", accounts.get(0).getProfileName());
        assertEquals("Nathan_Grennan#2", accounts.get(1).getProfileName());
        assertNull(accounts.get(1).getSharedProfileName());
        assertEquals("Nathan_Grennan#3", accounts.get(2).getProfileName());
        assertNull(accounts.get(2).getSharedProfileName());
    }

    /**
     * Kept as long as the account is: saved with it, and not given again
     */
    @Test
    public void profilesKeptWithTheAccount() {
        List<Account> accounts = listOf(stored("Nathan Grennan", "first@example.com"), stored("Nathan Grennan", "second@example.com"));
        YouTubeAccountManager.assignProfileNames(accounts, true);

        List<Account> restored = listOf(YouTubeAccount.from(accounts.get(1).toString()), YouTubeAccount.from(accounts.get(0).toString()));

        assertFalse(YouTubeAccountManager.assignProfileNames(restored, true));
        assertEquals("Nathan_Grennan#2", restored.get(0).getProfileName());
        assertEquals("Nathan_Grennan", restored.get(0).getSharedProfileName());
        assertEquals("Nathan_Grennan", restored.get(1).getProfileName());
    }

    /**
     * The account read again from YouTube (e.g. its new avatar) replaces the stored one: it keeps the profile
     */
    @Test
    public void profileKeptWhenTheAccountIsReadAgain() {
        List<Account> accounts = listOf(stored("Nathan Grennan", "first@example.com"), stored("Nathan Grennan", "second@example.com"));
        YouTubeAccountManager.assignProfileNames(accounts, true);
        YouTubeAccount readAgain = stored("Nathan Grennan", "second@example.com");

        readAgain.merge(accounts.get(1));

        assertEquals("Nathan_Grennan#2", readAgain.getProfileName());
        assertEquals("Nathan_Grennan", readAgain.getSharedProfileName());
    }

    /**
     * The number of the profile isn't the one of another account's name
     */
    @Test
    public void numberedProfileIsNotAnotherName() {
        List<Account> accounts = listOf(stored("Nathan Grennan#2", "numbered@example.com"));
        YouTubeAccountManager.assignProfileNames(accounts, false);

        accounts.add(stored("Nathan Grennan", "first@example.com"));
        accounts.add(stored("Nathan Grennan", "second@example.com"));
        YouTubeAccountManager.assignProfileNames(accounts, false);

        assertEquals("Nathan_Grennan#2", accounts.get(0).getProfileName());
        assertEquals("Nathan_Grennan", accounts.get(1).getProfileName());
        assertEquals("Nathan_Grennan#3", accounts.get(2).getProfileName());
    }

    /**
     * Before it has one: the one every account had
     */
    @Test
    public void namedAfterTheAccountUntilItHasOne() {
        assertEquals("Nathan_Grennan", stored("Nathan Grennan", "first@example.com").getProfileName());
        assertEquals(YouTubeAccount.ANONYMOUS_PROFILE_NAME, stored(null, "first@example.com").getProfileName());
    }

    /**
     * The profiles of the sign-in are read again on every start: one the user removed stays removed
     */
    @Test
    public void removedProfileNotReadAgain() {
        List<Account> stored = listOf(profile("Nathan Grennan", "first@example.com", null, "token"));

        assertNull(YouTubeAccountManager.readAgain(stored, profile("Brand channel", "first@example.com", "page-2", null), "token"));
    }

    @Test
    public void keptProfileReadAgain() {
        List<Account> stored = listOf(profile("Nathan Grennan", "first@example.com", null, "token"),
                profile("Brand channel", "first@example.com", "page-2", "token"));
        YouTubeAccount readAgain = profile("Brand channel", "first@example.com", "page-2", null);

        assertEquals(readAgain, YouTubeAccountManager.readAgain(stored, readAgain, "token"));
        assertEquals("token", readAgain.getRefreshToken());
    }

    /**
     * Renamed on YouTube since (e.g. a channel was made): still the stored one, by the sign-in's token
     */
    @Test
    public void renamedProfileReadAgain() {
        List<Account> stored = listOf(profile("Nathan", "first@example.com", null, "token"));
        YouTubeAccount renamed = profile("Nathan Grennan", "first@example.com", null, null);

        assertEquals(renamed, YouTubeAccountManager.readAgain(stored, renamed, "token"));
    }

    /**
     * Stored twice, before an account signed in again in another language of the app matched the stored one: it's one again, and the
     * account in use stays selected with its sign-in and settings, whichever of the two it is
     */
    @Test
    public void accountStoredTwiceIsOneAgainAndStaysSelected() {
        assertRestoredAsSelected(false, true);
        assertRestoredAsSelected(true, false);
    }

    @Test
    public void accountStoredTwiceNotSelectedIsOneAgain() {
        List<Account> accounts = new AccountList();

        YouTubeAccountManager.addStoredAccounts(accounts, specs(
                storedTwice(false, false), storedTwice(true, false), stored("Other", "other@example.com")));

        assertEquals(2, accounts.size());
    }

    /**
     * No accounts are stored as a space, and a broken one has no token
     */
    @Test
    public void brokenAccountNotRestored() {
        List<Account> accounts = new AccountList();

        YouTubeAccountManager.addStoredAccounts(accounts, new String[] {" "});

        assertTrue(accounts.isEmpty());
    }

    private static void assertRestoredAsSelected(boolean isFirstSelected, boolean isSecondSelected) {
        YouTubeAccount first = storedTwice(false, isFirstSelected);
        YouTubeAccount second = storedTwice(true, isSecondSelected);
        YouTubeAccount selected = isFirstSelected ? first : second;
        YouTubeAccount other = isFirstSelected ? second : first;
        other.setDriveRefreshToken("drive-token");
        List<Account> accounts = new AccountList();

        YouTubeAccountManager.addStoredAccounts(accounts, specs(first, second));

        assertEquals(1, accounts.size());
        YouTubeAccount restored = (YouTubeAccount) accounts.get(0);
        assertTrue(restored.isSelected());
        assertEquals(selected.getRefreshToken(), restored.getRefreshToken());
        assertEquals(selected.getProfileName(), restored.getProfileName());
        // Only the other one had it
        assertEquals("drive-token", restored.getDriveRefreshToken());
    }

    /**
     * @param isMarked signed in with a right-to-left language: with direction marks (see ServiceHelper.combineItems)
     */
    private static YouTubeAccount storedTwice(boolean isMarked, boolean isSelected) {
        String start = isMarked ? "\u200F\u202A" : "";
        String end = isMarked ? "\u202C\u200F" : "";
        YouTubeAccount account = stored(start + "Nathan Grennan" + end, start + "first@example.com" + end);
        account.setProfileName(isMarked ? "marked-profile" : "profile", null);
        account.setSelected(isSelected);
        return account;
    }

    private static String[] specs(YouTubeAccount... accounts) {
        String[] specs = new String[accounts.length];

        for (int i = 0; i < accounts.length; i++) {
            specs[i] = accounts[i].toString();
        }

        return specs;
    }

    /**
     * As YouTube gives it: without the token, which is the sign-in's (null)
     */
    private static YouTubeAccount profile(String name, String email, String pageIdToken, String refreshToken) {
        YouTubeAccount account = YouTubeAccount.from(Helpers.mergeData(0, name, null, false, "-", email, true, pageIdToken, name));
        account.setRefreshToken(refreshToken);
        return account;
    }

    private static List<Account> listOf(Account... accounts) {
        return new ArrayList<>(Arrays.asList(accounts));
    }

    /**
     * As kept before each account had a profile of its own
     */
    private static YouTubeAccount stored(String name, String email) {
        return YouTubeAccount.from(Helpers.mergeData(0, name, null, false, "refresh-token-" + email, email, true, null, name));
    }
}
