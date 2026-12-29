package com.liskovsoft.googleapi.oauth2.impl;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.liskovsoft.googleapi.drive3.DriveServiceInt;
import com.liskovsoft.googleapi.oauth2.OAuth2Service;
import com.liskovsoft.googleapi.oauth2.manager.OAuth2AccountManager;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.common.models.auth.UserCode;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.mediaserviceinterfaces.oauth.SignInService;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.mediaserviceinterfaces.oauth.SignInCode;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.reactivex.Observable;

/**
 * Google Drive's sign-ins: each YouTube account has its own, made for it and kept with it (see OAuth2AccountManager). Signed out (no
 * account) there's none.
 */
public class GoogleSignInService implements SignInService {
    private static final String TAG = GoogleSignInService.class.getSimpleName();
    private static GoogleSignInService sInstance;
    private final OAuth2AccountManager mAccountManager;
    @Nullable
    private Runnable mOnChange;

    private GoogleSignInService() {
        mAccountManager = OAuth2AccountManager.instance();
    }

    public static GoogleSignInService instance() {
        if (sInstance == null) {
            sInstance = new GoogleSignInService();
        }

        return sInstance;
    }

    /**
     * The account in use's (see signInObserve(Account))
     */
    @Override
    public Observable<SignInCode> signInObserve() {
        return signInObserve(mAccountManager.getAccount());
    }

    /**
     * Signs the account in to Google Drive, a sign-in of its own (Drive's client and scope, not the TV one's). The sign-in's Google
     * account has to be the account's: else its backups and screenshots would go to another one's Drive, e.g. another member of the
     * household's. Kept with this account only.
     * @param account null: signed out, which has no Drive
     * @return the code to enter on Google's page. Completes once it's signed in; fails when the code was entered for another Google
     * account than the account's.
     */
    public Observable<SignInCode> signInObserve(@Nullable Account account) {
        return RxHelper.createLong(emitter -> {
            if (!(account instanceof YouTubeAccount) || account.isEmpty()) {
                RxHelper.onError(emitter, "No account to sign in to Google Drive");
                return;
            }

            UserCode userCode = OAuth2Service.instance().getUserCode();

            if (userCode == null || userCode.getUserCode() == null) {
                // E.g. "HTTP 429 (oauth2.googleapis.com)"
                RxHelper.onError(emitter, RetrofitHelper.takeNoAnswerReason());
                return;
            }

            emitter.onNext(new SignInCode() {
                @Override
                public String getSignInCode() {
                    return userCode.getUserCode();
                }

                @Override
                public String getSignInUrl() {
                    return userCode.getVerificationUrl();
                }
            });

            try {
                AccessToken token = OAuth2Service.instance().getAccessTokenWait(userCode.getDeviceCode());
                // Its lifetime counts from the answer: a few seconds late at most, within the margin it's made again in (see AuthHeader)
                long createdMs = System.currentTimeMillis();
                checkAccount(account, DriveServiceInt.getUserEmail(String.format("%s %s", token.getTokenType(), token.getAccessToken())));
                mAccountManager.setSignIn(account, token, createdMs);
                onChange();

                emitter.onComplete();
            } catch (InterruptedException e) {
                // NOP
            }
        });
    }

    /**
     * The Drive sign-in's Google account (its email, see DriveServiceInt#getUserEmail) is the account's. One without an email isn't
     * checked: a stored account has one since its first start.
     * @throws IllegalStateException when it isn't, naming the email it was signed in with
     */
    @VisibleForTesting
    static void checkAccount(Account account, @Nullable String driveEmail) {
        // Drive's has no direction marks
        String email = ServiceHelper.removeDirectionMarks(account.getEmail());

        if (email == null || email.equalsIgnoreCase(driveEmail)) {
            return;
        }

        throw new IllegalStateException(String.format("Google Drive was signed in to %s, not %s",
                driveEmail != null ? driveEmail : "another account", email));
    }

    /**
     * The account in use's Drive sign-in is forgotten
     */
    @Override
    public void signOut() {
        removeAccount(mAccountManager.getAccount());
    }

    @Override
    public Observable<Void> signOutObserve() {
        return RxHelper.create(emitter -> {
            signOut();
            emitter.onComplete();
        });
    }

    /**
     * The account in use has a Drive sign-in, or may have one of before each account had its own, still to be moved to it (see
     * OAuth2AccountManager#moveSharedSignIns): its first request tells. No request.
     */
    @Override
    public boolean isSigned() {
        Account account = mAccountManager.getAccount();

        return account != null && (account.isDriveSignedIn() || mAccountManager.hasSharedSignIns());
    }

    @Override
    public Observable<Boolean> isSignedObserve() {
        return RxHelper.fromCallable(this::isSigned);
    }

    /**
     * The accounts that have a Drive sign-in
     */
    @Override
    public List<Account> getAccounts() {
        List<Account> accounts = YouTubeSignInService.instance().getAccounts();
        List<Account> result = new ArrayList<>();

        if (accounts != null) {
            for (Account account : accounts) {
                if (account.isDriveSignedIn()) {
                    result.add(account);
                }
            }
        }

        return result;
    }

    @Override
    public Observable<List<Account>> getAccountsObserve() {
        return RxHelper.fromCallable(this::getAccounts);
    }

    /**
     * The account in use, when it has a Drive sign-in
     */
    @Nullable
    @Override
    public Account getSelectedAccount() {
        Account account = mAccountManager.getAccount();

        return account != null && account.isDriveSignedIn() ? account : null;
    }

    /**
     * None: the YouTube account in use decides which Drive sign-in is used
     */
    @Override
    public void selectAccount(Account account) {
    }

    /**
     * Its Drive sign-in is forgotten
     */
    @Override
    public void removeAccount(@Nullable Account account) {
        if (account == null) {
            return;
        }

        mAccountManager.removeSignIn(account);
        onChange();
    }

    /**
     * @param onChange run when a Drive sign-in is made or forgotten here
     */
    @Override
    public void setOnChange(Runnable onChange) {
        mOnChange = onChange;
    }

    /**
     * The account in use's header made ahead, when it has a Drive sign-in
     */
    public void checkAuth() {
        mAccountManager.checkAuth();
    }

    /**
     * The headers of Drive's requests, of the account in use's Drive sign-in (see OAuth2AccountManagerBase#getAuthHeaders)
     * @throws IllegalStateException without a Drive sign-in, or when its authorization can't be made, why with the host
     */
    @Nullable
    public Map<String, String> getAuthHeaders() {
        return mAccountManager.getAuthHeaders();
    }

    private void onChange() {
        Runnable onChange = mOnChange;

        if (onChange != null) {
            RxHelper.runUser(onChange);
        }
    }
}
