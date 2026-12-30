package com.liskovsoft.googleapi.oauth2.manager;

import androidx.annotation.Nullable;

import com.liskovsoft.googleapi.drive3.DriveServiceInt;
import com.liskovsoft.googleapi.oauth2.OAuth2Service;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import java.util.ArrayList;
import java.util.List;

/**
 * The Drive sign-ins: each YouTube account has its own, kept with it (see YouTubeAccount#getDriveRefreshToken), so that a member of the
 * household backs up and uploads to their own Drive only. The account in use decides which one Drive's requests go with.
 */
public class OAuth2AccountManager extends OAuth2AccountManagerBase {
    private static final String TAG = OAuth2AccountManager.class.getSimpleName();
    private static OAuth2AccountManager sInstance;
    private final OAuth2Service mOAuth2Service;
    private final Object mMoveLock = new Object();
    /**
     * The Drive sign-ins of before each account had its own were moved to theirs (see moveSharedSignIns)
     */
    private volatile boolean mIsMoved;

    private OAuth2AccountManager() {
        mOAuth2Service = OAuth2Service.instance();

        // On a thread of its own (see GlobalPreferences#setOnInit): it makes requests
        GlobalPreferences.setOnInit(this::moveSharedSignIns);
    }

    public static OAuth2AccountManager instance() {
        if (sInstance == null) {
            sInstance = new OAuth2AccountManager();
        }

        return sInstance;
    }

    /**
     * The account in use, the one Drive's requests go with: the YouTube one selected. Null when signed out, which has no Drive.
     */
    @Nullable
    public Account getAccount() {
        return YouTubeSignInService.instance().getSelectedAccount();
    }

    /**
     * A Drive sign-in of before each account had its own may still be moved to the account in use (see moveSharedSignIns). Reads the
     * stored data, no request.
     */
    public boolean hasSharedSignIns() {
        return !mIsMoved && !isEmpty(getSharedSignInsData());
    }

    /**
     * Its Drive sign-in, made: kept with the account only (see YouTubeAccountManager#setDriveRefreshToken)
     * @param createdMs when its token was asked for
     */
    public void setSignIn(Account account, AccessToken token, long createdMs) {
        String oldToken = account instanceof YouTubeAccount ? ((YouTubeAccount) account).getDriveRefreshToken() : null;
        YouTubeSignInService.instance().setDriveRefreshToken(account, token.getRefreshToken());
        onSignedOut(oldToken);
        onSignedIn(token.getRefreshToken(), token, createdMs);
    }

    /**
     * Its Drive sign-in is forgotten: its backups and screenshots don't go to Drive till it signs in again
     */
    public void removeSignIn(Account account) {
        String oldToken = account instanceof YouTubeAccount ? ((YouTubeAccount) account).getDriveRefreshToken() : null;
        YouTubeSignInService.instance().setDriveRefreshToken(account, null);
        onSignedOut(oldToken);
    }

    @Nullable
    @Override
    protected String getRefreshToken() {
        // Before the first request of the run, when the start's move hasn't run yet: waited for when it's running
        moveSharedSignIns();

        Account account = getAccount();

        return account instanceof YouTubeAccount ? ((YouTubeAccount) account).getDriveRefreshToken() : null;
    }

    @Override
    protected AccessToken obtainAccessToken(String refreshToken) {
        return mOAuth2Service.updateAccessToken(refreshToken);
    }

    @Override
    protected void onRevoked(String refreshToken) {
        YouTubeSignInService.instance().forgetDriveRefreshToken(refreshToken);
    }

    /**
     * The Drive sign-ins of before each account had its own, which every account used (oauth2_account_data): each goes to the accounts of
     * its Google account, told by Drive's email (see DriveServiceInt#getUserEmail), as a sign-in made now is checked. One of no stored
     * account's Google account is forgotten: another member of the household's, or of an account removed since. One that can't be told
     * now (e.g. offline) is kept for the next start. Once a run, by the first that needs it: the start, on a thread of its own, or a Drive
     * request.
     */
    private void moveSharedSignIns() {
        if (mIsMoved) {
            return;
        }

        synchronized (mMoveLock) {
            // Not stored yet: moved at the start (see GlobalPreferences#setOnInit)
            if (mIsMoved || GlobalPreferences.sInstance == null) {
                return;
            }

            String data = getSharedSignInsData();

            if (!isEmpty(data)) {
                List<String> kept = new ArrayList<>();

                for (String spec : Helpers.splitArray(data)) {
                    YouTubeAccount shared = YouTubeAccount.from(spec);

                    if (shared != null && !moveSharedSignIn(shared.getRefreshToken())) {
                        kept.add(spec);
                    }
                }

                // Empty, not null: null isn't written (see SharedPreferencesBase#setData)
                GlobalPreferences.sInstance.setOAuth2AccountData(kept.isEmpty() ? "" : Helpers.mergeArray(kept.toArray()));
            }

            mIsMoved = true;
        }
    }

    /**
     * @return false when its Google account can't be told now: kept for the next start
     */
    private boolean moveSharedSignIn(String refreshToken) {
        String email;

        try {
            AccessToken token = obtainAccessToken(refreshToken);

            if (token == null || token.getAccessToken() == null) {
                return false;
            }

            email = DriveServiceInt.getUserEmail(String.format("%s %s", token.getTokenType(), token.getAccessToken()));
        } catch (RuntimeException e) {
            // Taken back: forgotten. Else (e.g. "timed out (oauth2.googleapis.com)"): told at the next start.
            Log.e(TAG, "Can't tell the account of a shared Drive sign-in: %s", e.getMessage());
            return Helpers.startsWith(e.getMessage(), "AuthError: invalid_grant");
        }

        List<Account> accounts = YouTubeSignInService.instance().getAccounts();

        if (email == null || accounts == null) {
            return true;
        }

        for (Account account : accounts) {
            if (email.equalsIgnoreCase(ServiceHelper.removeDirectionMarks(account.getEmail())) && !account.isDriveSignedIn()) {
                YouTubeSignInService.instance().setDriveRefreshToken(account, refreshToken);
            }
        }

        return true;
    }

    private static boolean isEmpty(@Nullable String data) {
        return data == null || data.isEmpty();
    }

    @Nullable
    private static String getSharedSignInsData() {
        // We don't have context, so can't create instance here.
        // Let's hope someone already created one for us.
        if (GlobalPreferences.sInstance == null) {
            Log.e(TAG, "GlobalPreferences is null!");
            return null;
        }

        return GlobalPreferences.sInstance.getOAuth2AccountData();
    }
}
