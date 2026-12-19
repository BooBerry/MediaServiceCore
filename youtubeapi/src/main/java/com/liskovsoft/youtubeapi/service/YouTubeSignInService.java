package com.liskovsoft.youtubeapi.service;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.liskovsoft.mediaserviceinterfaces.SignInService;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.youtubeapi.auth.V2.AuthService;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.common.models.auth.AuthHeader;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.googlecommon.common.helpers.ConnectionErrors;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.youtubeapi.service.internal.KeptTokens;
import com.liskovsoft.youtubeapi.service.internal.YouTubeAccountManager;
import io.reactivex.Observable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class YouTubeSignInService implements SignInService {
    private static final String TAG = YouTubeSignInService.class.getSimpleName();
    private static final int MAX_REJECTED_HEADERS = 8;
    private static YouTubeSignInService sInstance;
    private final YouTubeAccountManager mAccountManager;
    /**
     * Of the selected account, made again before it expires (see AuthHeader#isFresh)
     */
    @Nullable
    private AuthHeader mAuthHeader;
    /**
     * One update of the authorization header at a time, the others wait for it. Not this object's lock, which selectAccount takes:
     * the update makes requests, which can take long (e.g. a slow network), and the account is changed on the main thread.
     */
    private final Object mAuthHeadersLock = new Object();
    /**
     * Changes when the header is invalidated, e.g. with the account (see invalidateCache): an update made before isn't used
     */
    private int mAuthHeadersVersion;
    /**
     * Of the header the stored accounts are being synced with (see syncAccounts), -1 for none: one sync per header at a time
     */
    private int mAccountsSyncVersion = -1;
    /**
     * The header kept by a run before may be taken (see KeptTokens), till one this run had is invalidated: then a new one is made
     */
    private boolean mMayTakeKeptHeader = true;
    /**
     * The account of the requests made on this thread, when it has one of its own (see callAs)
     */
    private final ThreadLocal<CallAccount> mCallAccount = new ThreadLocal<>();
    /**
     * The authorization header of each refresh token the calls used (see callAs)
     */
    private final Map<String, AuthHeader> mCallAuthorizations = new HashMap<>();
    /**
     * Of the headers a request got 401 with, the refresh token each was made from, null for the selected account's: a request made with
     * one later (e.g. by a call that had it already) is retried with the one made instead (see onUnauthorized)
     */
    private final Map<String, String> mRejectedHeaders = new LinkedHashMap<String, String>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_REJECTED_HEADERS;
        }
    };
    /**
     * When a 401 last made a header be made again (see AuthHeader#MIN_UNAUTHORIZED_INTERVAL_MS). Guarded by mRejectedHeaders.
     */
    private long mUnauthorizedTimeMs;
    private final Object mCallAuthorizationsLock = new Object();
    /**
     * Of each VR sign-in's refresh token, the authorization header of the VR clients' requests (see getVrAuthHeaders). Read without a
     * lock by onUnauthorized, which a request of the TV sign-in's waits for while a VR one is made.
     */
    private final Map<String, AuthHeader> mVrAuthorizations = new ConcurrentHashMap<>();
    /**
     * One VR header made at a time: the fetches that need it meanwhile wait for it
     */
    private final Object mVrAuthorizationsLock = new Object();
    /**
     * Why the last VR header couldn't be made, with the host (e.g. "AuthError: invalid_grant (www.youtube.com)"), null after one was
     */
    @Nullable
    private volatile String mVrSignInError;
    /**
     * A VR header is being made ahead of the VR clients' requests (see prefetchVrAuthHeader): one at a time
     */
    private final AtomicBoolean mIsVrPrefetching = new AtomicBoolean();
    /**
     * A VR header made ahead failed this long ago at most: not made ahead again till then (see prefetchVrAuthHeader)
     */
    private static final long VR_PREFETCH_RETRY_MS = 60 * 1_000;
    /**
     * When making a VR header ahead last failed (see prefetchVrAuthHeader), 0 for never
     */
    private volatile long mVrPrefetchFailedMs;

    private static final class CallAccount {
        @Nullable
        private final Account mAccount;

        private CallAccount(@Nullable Account account) {
            mAccount = account;
        }
    }

    private YouTubeSignInService() {
        mAccountManager = YouTubeAccountManager.instance(this);
        RetrofitOkHttpHelper.addUnauthorizedHandler(this::onUnauthorized);

        GlobalPreferences.setOnInit(() -> {
            mAccountManager.init();
            // On a thread of its own, while the TV header is made on this one
            prefetchVrAuthHeader();
            try {
                updateAuthHeadersIfNeeded();
            } catch (Exception e) {
                // Host not found
                e.printStackTrace();
            }
        });
    }

    public static YouTubeSignInService instance() {
        if (sInstance == null) {
            sInstance = new YouTubeSignInService();
        }

        return sInstance;
    }

    @Override
    public Observable<String> signInObserve() {
        return mAccountManager.signInObserve();
    }

    @Override
    public Observable<String> vrSignInObserve(Account account) {
        return mAccountManager.vrSignInObserve(account);
    }

    @Override
    public void removeVrSignIn(Account account) {
        mAccountManager.removeVrSignIn(account);
    }

    /**
     * Its Google Drive sign-in, kept with the account (see GoogleSignInService#signInObserve(Account))
     * @param token null: forgotten
     */
    public void setDriveRefreshToken(Account account, @Nullable String token) {
        mAccountManager.setDriveRefreshToken(account, token);
    }

    /**
     * The Drive sign-in was taken back (e.g. "AuthError: invalid_grant"): forgotten by each account that has it
     */
    public void forgetDriveRefreshToken(String token) {
        mAccountManager.forgetDriveRefreshToken(token);
    }

    @Nullable
    @Override
    public String getVrSignInError() {
        return mVrSignInError;
    }

    /**
     * A VR sign-in replaced or forgotten (see YouTubeAccountManager#vrSignInObserve): the header made with its token isn't used
     * @param oldToken the one it had, null for none
     */
    public void onVrSignInChanged(@Nullable String oldToken) {
        if (oldToken != null) {
            mVrAuthorizations.remove(oldToken);
        }

        mVrSignInError = null;
        // A new sign-in is made ahead at once (see prefetchVrAuthHeader)
        mVrPrefetchFailedMs = 0;
    }

    /**
     * The account of this thread's requests (see callAs) has a VR sign-in: the VR clients send it (see getVrAuthHeaders)
     */
    public boolean isVrSignedIn() {
        YouTubeAccount account = getThreadAccount();

        return account != null && account.getVrRefreshToken() != null;
    }

    /**
     * The headers of the VR clients' requests (see AppClient#isVrClient): the authorization of the VR sign-in of the account of this
     * thread (see callAs), else of the selected one, and its page id, as the TV sign-in's goes with it (see syncWithRetrofit). Made again
     * before it expires: it lasts an hour (3599 s, 2026-12-18), the TV one's 16.
     * @return null without a VR sign-in: the VR clients go without the account
     * @throws RuntimeException when it can't be made, why with the host (e.g. "refused (www.youtube.com)"): the VR client's attempt fails
     * so, as one whose request failed. A sign-in taken back ("AuthError: invalid_grant") is forgotten: they go without the account after it.
     */
    @Nullable
    public Map<String, String> getVrAuthHeaders() {
        YouTubeAccount account = getThreadAccount();
        String vrToken = account != null ? account.getVrRefreshToken() : null;

        if (vrToken == null) {
            return null;
        }

        Map<String, String> headers = new HashMap<>();
        headers.put("Authorization", getVrAuthorizationHeader(vrToken));

        if (account.getPageIdToken() != null) {
            headers.put("X-Goog-Pageid", account.getPageIdToken());
        }

        return headers;
    }

    private String getVrAuthorizationHeader(String vrToken) {
        synchronized (mVrAuthorizationsLock) {
            AuthHeader authorization = mVrAuthorizations.get(vrToken);

            if (isFresh(authorization)) {
                return authorization.header;
            }

            // The one a run before made, while it's fresh
            AuthHeader kept = KeptTokens.loadVrAuthHeader(vrToken);

            if (kept != null) {
                mVrAuthorizations.put(vrToken, kept);
                return kept.header;
            }

            long createdMs = System.currentTimeMillis();
            AuthHeader authHeader;

            try {
                authHeader = AuthHeader.from(getAuthService().updateVrAccessToken(vrToken), createdMs);
            } catch (RuntimeException e) {
                String reason = ConnectionErrors.describe(e);
                mVrSignInError = reason != null ? reason : e.getMessage();

                if (e.getMessage() != null && e.getMessage().startsWith("AuthError: invalid_grant")) {
                    Log.e(TAG, "The VR sign-in was taken back (%s): forgotten", e.getMessage());
                    mVrAuthorizations.remove(vrToken);
                    mAccountManager.forgetVrRefreshToken(vrToken);
                }

                throw e;
            }

            if (authHeader == null) {
                // E.g. "HTTP 500 (www.youtube.com)"
                String reason = RetrofitHelper.takeNoAnswerReason();
                mVrSignInError = reason;
                throw new IllegalStateException(reason);
            }

            mVrAuthorizations.put(vrToken, authHeader);
            KeptTokens.storeVrAuthHeader(vrToken, authHeader);
            mVrSignInError = null;

            return authHeader.header;
        }
    }

    /**
     * The account of this thread's requests: its own (see callAs), else the selected one. Null when signed out.
     */
    @Nullable
    private YouTubeAccount getThreadAccount() {
        CallAccount callAccount = mCallAccount.get();
        Account account = callAccount != null ? callAccount.mAccount : getSelectedAccount();

        return account instanceof YouTubeAccount ? (YouTubeAccount) account : null;
    }

    public void checkAuth() {
        // Started first, on a thread of its own: its request runs alongside the TV header's, not after it
        prefetchVrAuthHeader();
        updateAuthHeadersIfNeeded();
    }

    /**
     * The selected account's VR header made ahead of the VR clients' requests, alongside the TV one (see checkAuth): taken from the run
     * before while it's fresh (see KeptTokens), else made on a thread of its own, so a fetch that gets to a VR client doesn't wait for it
     * (119 ms on Android_TV_4K, 2026-12-18), nor one that doesn't for nothing. Made again a sixth of its hour before it expires (see
     * AuthHeader#isFresh). A VR request meanwhile waits for this one rather than make its own (see getVrAuthorizationHeader).
     */
    public void prefetchVrAuthHeader() {
        Account account = getSelectedAccount();
        String vrToken = account instanceof YouTubeAccount ? ((YouTubeAccount) account).getVrRefreshToken() : null;

        // Failed lately (e.g. the token server answers HTTP 500): checkAuth runs before every content request, and each would ask again
        long sinceFailedMs = System.currentTimeMillis() - mVrPrefetchFailedMs;
        boolean isFailedLately = sinceFailedMs >= 0 && sinceFailedMs < VR_PREFETCH_RETRY_MS;

        if (vrToken == null || isFresh(mVrAuthorizations.get(vrToken)) || isFailedLately || !mIsVrPrefetching.compareAndSet(false, true)) {
            return;
        }

        RxHelper.runAsync(() -> {
            try {
                getVrAuthorizationHeader(vrToken);
                mVrPrefetchFailedMs = 0;
            } catch (RuntimeException e) {
                // Made again by the next VR request, which fails with why (see getVrAuthHeaders)
                Log.e(TAG, "Can't make the VR header ahead: %s", e.getMessage());
                mVrPrefetchFailedMs = System.currentTimeMillis();
            } finally {
                mIsVrPrefetching.set(false);
            }
        });
    }

    /**
     * Of a VR sign-in just made (see YouTubeAccountManager#vrSignInObserve): its first header, without a request
     * @param createdMs when its token was asked for
     */
    public void onVrSignedIn(String vrRefreshToken, AccessToken token, long createdMs) {
        AuthHeader authHeader = AuthHeader.from(token, createdMs);

        if (authHeader != null) {
            mVrAuthorizations.put(vrRefreshToken, authHeader);
            KeptTokens.storeVrAuthHeader(vrRefreshToken, authHeader);
        }
    }

    private static boolean isFresh(@Nullable AuthHeader authHeader) {
        return authHeader != null && authHeader.isFresh();
    }

    private void updateAuthHeadersIfNeeded() {
        synchronized (mAuthHeadersLock) {
            while (!updateAuthHeaders()) {
                Log.d(TAG, "Authorization header invalidated while updated. Updating again...");
            }
        }
    }

    /**
     * The requests are made off this object's lock, what they get is set under it
     * @return false when invalidated meanwhile (e.g. the account changed): it's not set
     */
    private boolean updateAuthHeaders() {
        int version;
        Account account;
        boolean mayTakeKeptHeader;

        synchronized (this) {
            if (mAuthHeader != null && Helpers.equals(mAuthHeader.header, RetrofitOkHttpHelper.getAuthHeaders().get("Authorization"))
                    && mAuthHeader.isFresh()) {
                return true;
            }

            version = mAuthHeadersVersion;
            account = mAccountManager.getSelectedAccount();
            mayTakeKeptHeader = mMayTakeKeptHeader;
        }

        String refreshToken = account != null ? ((YouTubeAccount) account).getRefreshToken() : null;
        // The one a run before made for the account, while it's fresh: the first requests don't wait for a new one
        AuthHeader authHeader = mayTakeKeptHeader ? KeptTokens.loadAuthHeader(refreshToken) : null;

        if (authHeader == null) {
            // get or create authorization on fly
            authHeader = createAuthHeader(refreshToken);
            KeptTokens.storeAuthHeader(refreshToken, authHeader);
        }

        synchronized (this) {
            if (version != mAuthHeadersVersion) {
                return false;
            }

            mAuthHeader = authHeader;
            syncWithRetrofit();
        }

        syncAccounts(version);

        return true;
    }

    /**
     * The avatars, names and emails of the stored accounts, once, fetched with the header just set. On their own thread: what waits for
     * the header (e.g. a video's formats) doesn't need them.
     * Another update sets a header meanwhile only for another account, which changes the version: then they're synced on the next update.
     */
    private void syncAccounts(int version) {
        synchronized (this) {
            if (mAccountsSyncVersion == version || mAccountManager.isStorageSynced()) {
                return;
            }

            mAccountsSyncVersion = version;
        }

        RxHelper.runAsync(() -> {
            try {
                List<AccountInt> accounts = mAccountManager.getAccountsToSync();

                synchronized (this) {
                    if (version == mAuthHeadersVersion) {
                        mAccountManager.syncStorage(accounts);
                    }
                }
            } finally {
                synchronized (this) {
                    if (mAccountsSyncVersion == version) {
                        mAccountsSyncVersion = -1;
                    }
                }
            }
        });
    }

    @Override
    public boolean isSigned() {
        // Condition created for the case when a device in offline mode.
        return mAccountManager.getSelectedAccount() != null;
    }

    @Override
    public List<Account> getAccounts() {
        return mAccountManager.getAccounts();
    }

    @Nullable
    @Override
    public Account getSelectedAccount() {
        return mAccountManager.getSelectedAccount();
    }

    public synchronized void invalidateCache() {
        if (mAuthHeader != null) {
            mMayTakeKeptHeader = false;
        }

        mAuthHeader = null;
        mAuthHeadersVersion++;
    }

    // Fix empty content when quickly switch accounts???
    // An update of the header isn't waited for (see updateAuthHeaders): one made for the account before isn't used.
    @Override
    public synchronized void selectAccount(Account account) {
        mAccountManager.selectAccount(account);
    }

    @Override
    public synchronized void removeAccount(Account account) {
        mAccountManager.removeAccount(account);
    }

    @Override
    public String printDebugInfo() {
        String name = "none";
        String header = "none";
        String token = "none";

        if (mAuthHeader != null) {
            header = "ok";
        }

        Account account = getSelectedAccount();

        if (account instanceof YouTubeAccount) {
            if (account.getName() != null) {
                name = "ok";
            }
            if (((YouTubeAccount) account).getRefreshToken() != null) {
                token = "ok";
            }
        }

        String vr = account != null && account.isVrSignedIn() ? "ok" : "none";

        // For the stats overlay's Account info: joined with ", ", as its other lists
        return String.format("name=%s, header=%s, token=%s, vr=%s", name, header, token, vr);
    }

    /**
     * Authorization should be updated periodically (see expire_in field in response)
     */
    @Nullable
    private AuthHeader createAuthHeader(String refreshToken) {
        Log.d(TAG, "Updating authorization header...");

        long createdMs = System.currentTimeMillis();
        AuthHeader authHeader = AuthHeader.from(obtainAccessToken(refreshToken), createdMs);

        if (authHeader == null) {
            Log.e(TAG, "Access token is null!");
        }

        return authHeader;
    }

    private AccessToken obtainAccessToken(String refreshToken) {
        // We don't have context, so can't create instance here.
        // Let's hope someone already created one for us.
        if (GlobalPreferences.sInstance == null) {
            Log.e(TAG, "GlobalPreferences is null!");
            return null;
        }

        AccessToken token = null;

        if (refreshToken != null) {
            token = getAuthService().updateAccessToken(refreshToken);
        }

        return token;
    }

    private void syncWithRetrofit() {
        if (Helpers.isJUnitTest()) {
            return;
        }

        Map<String, String> headers = RetrofitOkHttpHelper.getAuthHeaders();
        headers.clear();

        Account selectedAccount = getSelectedAccount();

        if (mAuthHeader != null && selectedAccount != null) {
            headers.put("Authorization", mAuthHeader.header);
            String pageIdToken = ((YouTubeAccount) selectedAccount).getPageIdToken();
            if (pageIdToken != null) {
                // Apply branded account rights (restricted videos). Branded refresh token with current account page id.
                headers.put("X-Goog-Pageid", pageIdToken);
            }
        }
    }

    @Override
    public <T> T callAs(@Nullable Account account, Callable<T> callable) throws Exception {
        CallAccount previous = mCallAccount.get();
        mCallAccount.set(new CallAccount(account));

        try {
            return RetrofitOkHttpHelper.callWithAuthHeaders(createCallAuthHeaders(account), callable);
        } finally {
            if (previous != null) {
                mCallAccount.set(previous);
            } else {
                mCallAccount.remove();
            }
        }
    }

    /**
     * The requests made on this thread are the selected account's (see callAs): the data kept on the device for it is theirs too
     */
    public boolean isSelectedAccountCall() {
        CallAccount callAccount = mCallAccount.get();

        if (callAccount == null) {
            return true;
        }

        return Helpers.equals(getProfileName(callAccount.mAccount), getProfileName(getSelectedAccount()));
    }

    @Nullable
    private static String getProfileName(@Nullable Account account) {
        return account != null ? account.getProfileName() : null;
    }

    /**
     * Built like the selected account's (see syncWithRetrofit)
     * @throws IllegalStateException the account can't sign in (e.g. offline): its requests aren't made signed out instead
     */
    private Map<String, String> createCallAuthHeaders(@Nullable Account account) {
        Map<String, String> headers = new HashMap<>();

        if (!(account instanceof YouTubeAccount)) { // signed out
            return headers;
        }

        YouTubeAccount youTubeAccount = (YouTubeAccount) account;
        String authorizationHeader = getCallAuthorizationHeader(youTubeAccount.getRefreshToken());

        if (authorizationHeader == null) {
            throw new IllegalStateException("Can't sign in the account " + account.getName());
        }

        headers.put("Authorization", authorizationHeader);

        if (youTubeAccount.getPageIdToken() != null) {
            // Apply branded account rights (restricted videos). Branded refresh token with current account page id.
            headers.put("X-Goog-Pageid", youTubeAccount.getPageIdToken());
        }

        return headers;
    }

    @Nullable
    private String getCallAuthorizationHeader(@Nullable String refreshToken) {
        if (refreshToken == null) {
            return null;
        }

        // Not the lock of the selected account's: its header isn't held up by these
        synchronized (mCallAuthorizationsLock) {
            AuthHeader authorization = mCallAuthorizations.get(refreshToken);

            if (authorization != null && authorization.isFresh()) {
                return authorization.header;
            }

            AuthHeader authHeader = createAuthHeader(refreshToken);

            if (authHeader != null) {
                mCallAuthorizations.put(refreshToken, authHeader);
            }

            return authHeader != null ? authHeader.header : null;
        }
    }

    /**
     * A request with the header got 401: its token was revoked or expired early (e.g. the password was changed). The header is made
     * again, once for all the requests that had it, and not taken from the kept ones (see KeptTokens).
     * Locks: this object's is never held while waiting for the calls', which waits for their token requests (see
     * getCallAuthorizationHeader); mRejectedHeaders' is taken last and holds nothing up.
     * @return the header to retry with, null when it isn't one of this service's
     */
    @Nullable
    private String onUnauthorized(String header) {
        // A VR one (see getVrAuthHeaders): made again by the next VR request, not retried with the TV sign-in's
        for (Map.Entry<String, AuthHeader> entry : mVrAuthorizations.entrySet()) {
            if (header.equals(entry.getValue().header)) {
                mVrAuthorizations.remove(entry.getKey());
                KeptTokens.clearVrAuthHeader(header);
                return null;
            }
        }

        String refreshToken;
        boolean isRejected;

        synchronized (mCallAuthorizationsLock) {
            synchronized (mRejectedHeaders) {
                isRejected = mRejectedHeaders.containsKey(header);
                refreshToken = isRejected ? mRejectedHeaders.get(header) : findCallRefreshToken(header);

                if (!isRejected && refreshToken != null) {
                    if (!mayRemakeOnUnauthorized()) {
                        return null;
                    }

                    mCallAuthorizations.remove(refreshToken);
                    mRejectedHeaders.put(header, refreshToken);
                    isRejected = true;
                }
            }
        }

        if (!isRejected) {
            synchronized (this) {
                synchronized (mRejectedHeaders) {
                    if (mRejectedHeaders.containsKey(header)) {
                        // By another request meanwhile
                        refreshToken = mRejectedHeaders.get(header);
                    } else if (mAuthHeader != null && header.equals(mAuthHeader.header) && mayRemakeOnUnauthorized()) {
                        mRejectedHeaders.put(header, null);
                        invalidateCache();
                    } else {
                        return null;
                    }
                }
            }

            KeptTokens.clearAuthHeader(header);
        }

        if (refreshToken != null) {
            return getCallAuthorizationHeader(refreshToken);
        }

        updateAuthHeadersIfNeeded();
        AuthHeader authHeader = mAuthHeader;

        return authHeader != null ? authHeader.header : null;
    }

    /**
     * Under mRejectedHeaders' lock
     */
    private boolean mayRemakeOnUnauthorized() {
        long nowMs = System.currentTimeMillis();

        if (nowMs >= mUnauthorizedTimeMs && nowMs - mUnauthorizedTimeMs < AuthHeader.MIN_UNAUTHORIZED_INTERVAL_MS) {
            return false;
        }

        mUnauthorizedTimeMs = nowMs;

        return true;
    }

    /**
     * Of a call's header (see callAs), null for another one
     */
    @Nullable
    private String findCallRefreshToken(String header) {
        for (Map.Entry<String, AuthHeader> entry : mCallAuthorizations.entrySet()) {
            if (header.equals(entry.getValue().header)) {
                return entry.getKey();
            }
        }

        return null;
    }

    @Override
    public void addOnAccountChange(OnAccountChange listener) {
        mAccountManager.addOnAccountChange(listener);
    }

    @NonNull
    private static AuthService getAuthService() {
        return AuthService.instance();
    }
}
