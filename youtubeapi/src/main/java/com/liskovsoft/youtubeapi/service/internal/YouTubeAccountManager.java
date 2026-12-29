package com.liskovsoft.youtubeapi.service.internal;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.mediaserviceinterfaces.SignInService.OnAccountChange;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.misc.WeakHashSet;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.youtubeapi.auth.V2.AuthService;
import com.liskovsoft.googlecommon.common.models.auth.UserCode;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.youtubeapi.videoinfo.V2.VideoInfoService;
import com.liskovsoft.youtubeapi.websignin.WebSignInService;

import io.reactivex.Observable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class YouTubeAccountManager {
    private static final String TAG = YouTubeAccountManager.class.getSimpleName();
    private static YouTubeAccountManager sInstance;
    /**
     * Between the name and the number of the profile of an account whose name another account has (see assignProfileNames)
     */
    private static final String PROFILE_NUMBER_DELIM = "#";
    private final Object mRestoreLock = new Object();
    private volatile boolean mRestored;
    private volatile boolean mStorageSynced;
    private final YouTubeSignInService mSignInService;
    private final WeakHashSet<OnAccountChange> mListeners = new WeakHashSet<>();
    /**
     * In the same order on every device and every start (see AccountList)
     */
    private final List<Account> mAccounts = new AccountList();

    private YouTubeAccountManager(YouTubeSignInService signInService) {
        mSignInService = signInService;
    }

    public static YouTubeAccountManager instance(YouTubeSignInService signInService) {
        if (sInstance == null) {
            sInstance = new YouTubeAccountManager(signInService);
        }

        return sInstance;
    }

    public Observable<String> signInObserve() {
        return RxHelper.createLong(emitter -> {
            UserCode userCodeResult = getAuthService().getUserCode();

            if (userCodeResult == null) {
                RxHelper.onError(emitter, "User code result is empty");
                return;
            }

            emitter.onNext(userCodeResult.getUserCode());

            try {
                AccessToken token = getAuthService().getAccessTokenWait(userCodeResult.getDeviceCode());

                persistRefreshToken(token.getRefreshToken());

                emitter.onComplete();
            } catch (InterruptedException e) {
                // NOP
            }
        });
    }

    /**
     * Signs the account in to the YouTube VR app (see SignInService#vrSignInObserve). The sign-in's Google account has to be the
     * account's: else its token would go with this account's videos as another one's. Kept with this account only, not its brand
     * accounts, which sign in on their own.
     */
    public Observable<String> vrSignInObserve(Account account) {
        return RxHelper.createLong(emitter -> {
            if (!(account instanceof YouTubeAccount)) {
                RxHelper.onError(emitter, "No account to sign in to the VR app");
                return;
            }

            UserCode userCode = getAuthService().getVrUserCode();

            emitter.onNext(userCode.getUserCode());

            try {
                AccessToken token = getAuthService().getVrAccessTokenWait(userCode);
                // Its lifetime counts from the answer: a few seconds late at most, within the margin it's made again in (see AuthHeader)
                long createdMs = System.currentTimeMillis();
                String authorization = String.format("%s %s", token.getTokenType(), token.getAccessToken());
                checkVrAccount(account, getAuthService().getAccounts(authorization));
                setVrRefreshToken((YouTubeAccount) account, token.getRefreshToken());
                // Its first VR request doesn't make another
                mSignInService.onVrSignedIn(token.getRefreshToken(), token, createdMs);

                emitter.onComplete();
            } catch (InterruptedException e) {
                // NOP
            }
        });
    }

    /**
     * The VR sign-in's accounts (see vrSignInObserve) have the account's email. One without an email isn't checked: a stored account
     * has one since its first start.
     * @throws IllegalStateException when they don't, naming the emails it was signed in with
     */
    @VisibleForTesting
    static void checkVrAccount(Account account, List<AccountInt> vrAccounts) {
        // The stored one may be of another language of the app: with direction marks, or without
        String email = ServiceHelper.removeDirectionMarks(account.getEmail());

        if (email == null) {
            return;
        }

        StringBuilder emails = new StringBuilder();

        for (AccountInt vrAccount : vrAccounts) {
            String vrEmail = ServiceHelper.removeDirectionMarks(vrAccount.getEmail());

            if (email.equalsIgnoreCase(vrEmail)) {
                return;
            }

            if (vrEmail != null && emails.indexOf(vrEmail) == -1) {
                emails.append(emails.length() > 0 ? ", " : "").append(vrEmail);
            }
        }

        throw new IllegalStateException(String.format("The VR app was signed in to %s, not %s",
                emails.length() > 0 ? emails : "another account", email));
    }

    /**
     * Of the account only: the stored one (the one given may be a copy the accounts were read again over, see syncStorage)
     * @param token null: forgotten
     */
    private void setVrRefreshToken(YouTubeAccount account, @Nullable String token) {
        String oldToken = account.getVrRefreshToken();

        for (Account stored : mAccounts) {
            YouTubeAccount youTubeAccount = (YouTubeAccount) stored;

            if (youTubeAccount.equals(account)) {
                youTubeAccount.setVrRefreshToken(token);
            }
        }

        account.setVrRefreshToken(token);
        persistAccounts();
        mSignInService.onVrSignInChanged(oldToken);
    }

    public void removeVrSignIn(Account account) {
        if (account instanceof YouTubeAccount) {
            setVrRefreshToken((YouTubeAccount) account, null);
        }
    }

    /**
     * The VR sign-in was taken back (e.g. "AuthError: invalid_grant"): forgotten by each account that has it, which then go without it
     */
    public void forgetVrRefreshToken(String token) {
        boolean isForgotten = false;

        for (Account stored : mAccounts) {
            YouTubeAccount youTubeAccount = (YouTubeAccount) stored;

            if (token.equals(youTubeAccount.getVrRefreshToken())) {
                youTubeAccount.setVrRefreshToken(null);
                isForgotten = true;
            }
        }

        if (isForgotten) {
            persistAccounts();
        }
    }

    /**
     * Its Google Drive sign-in (see GoogleSignInService#signInObserve(Account)), of the account only: the stored one (the one given may
     * be a copy the accounts were read again over, see syncStorage)
     * @param token null: forgotten
     */
    public void setDriveRefreshToken(Account account, @Nullable String token) {
        if (!(account instanceof YouTubeAccount)) {
            return;
        }

        // Restored before the lock, which their restore takes after its own
        List<Account> accounts = getAccounts();

        // Not between the merge and the replace of an account read again (see AccountList#add, syncStorage, at the start as the move
        // of the shared Drive sign-ins): the replacing one would go without it
        synchronized (mAccounts) {
            for (Account stored : accounts) {
                YouTubeAccount youTubeAccount = (YouTubeAccount) stored;

                if (youTubeAccount.equals(account)) {
                    youTubeAccount.setDriveRefreshToken(token);
                }
            }
        }

        ((YouTubeAccount) account).setDriveRefreshToken(token);
        persistAccounts();
    }

    /**
     * The Drive sign-in was taken back (e.g. "AuthError: invalid_grant"): forgotten by each account that has it, which then sign in again
     */
    public void forgetDriveRefreshToken(String token) {
        boolean isForgotten = false;

        for (Account stored : getAccounts()) {
            YouTubeAccount youTubeAccount = (YouTubeAccount) stored;

            if (token.equals(youTubeAccount.getDriveRefreshToken())) {
                youTubeAccount.setDriveRefreshToken(null);
                isForgotten = true;
            }
        }

        if (isForgotten) {
            persistAccounts();
        }
    }

    @Nullable
    public List<Account> getAccounts() {
        restoreAccountsOnce();

        return mAccounts;
    }

    /**
     * Set selected account token
     */
    private void persistRefreshToken(String refreshToken) {
        if (refreshToken == null) {
            Log.e(TAG, "Refresh token is null");
            return;
        }

        // Create initial account (with only refresh key)
        YouTubeAccount tempAccount = YouTubeAccount.fromToken(refreshToken);
        addAccount(tempAccount);

        // Use initial account to create auth header and fetch the accounts below
        mSignInService.invalidateCache();
        mSignInService.checkAuth();

        // Remove initial account (with only refresh key)
        mAccounts.remove(tempAccount); // multi thread fix

        List<AccountInt> accountsInt = getAuthService().getAccounts(); // runs under auth header from above

        if (accountsInt != null) {
            for (AccountInt accountInt : accountsInt) {
                YouTubeAccount account = YouTubeAccount.from(accountInt);
                account.setRefreshToken(refreshToken);
                addAccount(account);
            }
        }

        fixSelectedAccount();

        // Apply merged tokens
        mSignInService.checkAuth();

        persistAccounts();
        onAccountChanged();
    }

    private void addAccount(Account newAccount) {
        if (newAccount.isSelected()) {
            for (Account account : mAccounts) {
                ((YouTubeAccount) account).setSelected(false);
            }
        }

        mAccounts.add(newAccount);
    }

    public void selectAccount(Account newAccount) {
        if (Helpers.equals(newAccount, getSelectedAccount())) {
            return;
        }

        for (Account account : mAccounts) {
            ((YouTubeAccount) account).setSelected(newAccount != null && newAccount.equals(account));
        }

        persistAccounts();

        onAccountChanged();
    }

    public void removeAccount(Account account) {
        if (account != null && mAccounts.contains(account)) {
            mAccounts.remove(account);
            persistAccounts();
            // Its web sign-in is kept apart
            WebSignInService.signOut(account);

            onAccountChanged();
        }
    }

    public Account getSelectedAccount() {
        restoreAccountsOnce();

        for (Account account : mAccounts) {
            if (account != null && account.isSelected()) {
                return account;
            }
        }

        return null;
    }

    private void persistAccounts() {
        assignProfileNames(mAccounts, false);
        setAccountManagerData(Helpers.mergeArray(mAccounts.toArray()));
    }

    /**
     * Once, by the first that needs them: the init runs on a thread of its own (see YouTubeSignInService), and the accounts
     * can be needed before it does (e.g. the home screen channels, updated with nothing else of the app running)
     */
    private void restoreAccountsOnce() {
        if (mRestored) {
            return;
        }

        synchronized (mRestoreLock) {
            // Not stored yet
            if (mRestored || GlobalPreferences.sInstance == null) {
                return;
            }

            restoreAccounts();
            mRestored = true;
        }
    }

    private void restoreAccounts() {
        String data = getAccountManagerData();

        if (data != null) {
            mAccounts.clear();
            addStoredAccounts(mAccounts, Helpers.splitArray(data));
        }

        if (assignProfileNames(mAccounts, true)) {
            setAccountManagerData(Helpers.mergeArray(mAccounts.toArray()));
        }

        //notifyListeners();
    }

    /**
     * The selected one last. An account can be stored twice: signed in again in another language of the app, before they matched
     * (see YouTubeAccount#equals). It's one again here, and the one added last stays (see AccountList#add): so the account in use stays
     * selected, with its own sign-in and settings.
     */
    @VisibleForTesting
    static void addStoredAccounts(List<Account> accounts, String[] specs) {
        List<YouTubeAccount> stored = new ArrayList<>();

        for (String spec : specs) {
            YouTubeAccount account = YouTubeAccount.from(spec);

            // Not a broken one
            if (account != null) {
                stored.add(account);
            }
        }

        // Stable: the others stay in their order
        Collections.sort(stored, (first, second) -> Boolean.compare(first.isSelected(), second.isSelected()));

        for (YouTubeAccount account : stored) {
            accounts.add(account);
        }
    }

    /**
     * Each account gets a profile of its own (see Account.getProfileName): the one named after it, or, when another account has
     * that one, the name and the first number free.
     * @param isRestored restored without one: the accounts with the same name shared the profile named after them. The ones that
     *                   get another start as a copy of it (see Account.getSharedProfileName).
     * @return any account got one
     */
    static boolean assignProfileNames(List<Account> accounts, boolean isRestored) {
        boolean isAssigned = false;

        for (Account account : accounts) {
            YouTubeAccount youTubeAccount = (YouTubeAccount) account;

            if (youTubeAccount.hasProfileName()) {
                continue;
            }

            String nameProfileName = youTubeAccount.getNameProfileName();
            String profileName = nameProfileName;

            for (int number = 2; isProfileNameTaken(accounts, profileName); number++) {
                profileName = nameProfileName + PROFILE_NUMBER_DELIM + number;
            }

            youTubeAccount.setProfileName(profileName, isRestored && !profileName.equals(nameProfileName) ? nameProfileName : null);
            isAssigned = true;
        }

        return isAssigned;
    }

    private static boolean isProfileNameTaken(List<Account> accounts, String profileName) {
        for (Account account : accounts) {
            if (((YouTubeAccount) account).hasProfileName() && profileName.equals(account.getProfileName())) {
                return true;
            }
        }

        return false;
    }

    private void setAccountManagerData(String data) {
        // We don't have context, so can't create instance here.
        // Let's hope someone already created one for us.
        if (GlobalPreferences.sInstance == null) {
            Log.e(TAG, "GlobalPreferences is null!");
            return;
        }

        GlobalPreferences.sInstance.setMediaServiceAccountData(data);
    }

    private String getAccountManagerData() {
        // We don't have context, so can't create instance here.
        // Let's hope someone already created one for us.
        if (GlobalPreferences.sInstance == null) {
            Log.e(TAG, "GlobalPreferences is null!");
            return null;
        }

        return GlobalPreferences.sInstance.getMediaServiceAccountData();
    }

    public void init() {
        restoreAccountsOnce();
    }

    public void addOnAccountChange(OnAccountChange listener) {
        if (!mListeners.contains(listener)) {
            if (listener instanceof MediaServicePrefs) {
                mListeners.add(0, listener);
            } else {
                mListeners.add(listener);
            }
        }
    }

    /**
     * Fix situations when there is no selected account<br/>
     * Mark first one as selected.
     */
    private void fixSelectedAccount() {
        if (mAccounts.isEmpty()) {
            return;
        }

        if (getSelectedAccount() == null) {
            selectAccount(mAccounts.get(0));
        }
    }

    private void onAccountChanged() {
        mSignInService.invalidateCache();
        // The new account's VR header, ahead of its first video (see YouTubeSignInService#prefetchVrAuthHeader)
        mSignInService.prefetchVrAuthHeader();
        AppService.instance().invalidateCache(); // regenerate visitor data
        // Fetched as the account before (e.g. a focused card's, ahead): the same video opened next took them. After the header's: a fetch
        // that starts from here on is the new account's, one running keeps nothing.
        FormatInfoWrapper.invalidateCache();
        FormatInfoWrapper.resetFormatForAccount();

        notifyListeners();
    }

    public boolean isStorageSynced() {
        return mStorageSynced;
    }

    /**
     * The ones to sync the avatars, names and emails with, once (see syncStorage). Fetched apart: this makes a request.
     * @return null when synced already, none is stored or they can't be fetched
     */
    @Nullable
    public List<AccountInt> getAccountsToSync() {
        if (mStorageSynced)
            return null;

        List<Account> storedAccounts = getAccounts();

        if (storedAccounts == null || storedAccounts.isEmpty()) {
            return null;
        }

        return getAuthService().getAccounts();
    }

    /**
     * Sync avatars, names and emails
     * @param newAccounts the ones fetched with the selected account's authorization (see getAccountsToSync)
     */
    public void syncStorage(@Nullable List<AccountInt> newAccounts) {
        if (mStorageSynced)
            return;

        if (newAccounts != null) {
            Account selectedAccount = getSelectedAccount();
            // They're the accounts of the selected one's sign-in (see persistRefreshToken). Matched by it, not by the name,
            // which changes, e.g. when a channel is created: else the renamed account is added apart and the selected one stays stale.
            String refreshToken = selectedAccount != null ? ((YouTubeAccount) selectedAccount).getRefreshToken() : null;

            for (AccountInt newAccount : newAccounts) {
                YouTubeAccount account = readAgain(mAccounts, YouTubeAccount.from(newAccount), refreshToken);

                if (account == null) {
                    continue;
                }

                account.setSelected(account.equals(selectedAccount));
                addAccount(account);
            }
            persistAccounts();
        }

        mStorageSynced = true;
    }

    /**
     * The account of the sign-in as YouTube has it now, with the sign-in's token (see syncStorage). Null when it isn't stored: the
     * user removed it, and adding it again brought it back on every start. A profile made on YouTube since comes with the next
     * sign-in (see persistRefreshToken).
     */
    @Nullable
    static YouTubeAccount readAgain(List<Account> storedAccounts, YouTubeAccount account, @Nullable String refreshToken) {
        // Before the match: by the token, the account renamed since is still the stored one
        if (refreshToken != null) {
            account.setRefreshToken(refreshToken);
        }

        return storedAccounts.contains(account) ? account : null;
    }

    private void notifyListeners() {
        Account account = getSelectedAccount();

        // Fix sign in bug
        mListeners.forEach(listener -> {
            if (listener instanceof MediaServicePrefs) {
                listener.onAccountChanged(account);
            } else {
                RxHelper.runUser(() -> listener.onAccountChanged(account));
            }
        });
    }

    @NonNull
    private static AuthService getAuthService() {
        return AuthService.instance();
    }
}
