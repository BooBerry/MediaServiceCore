package com.liskovsoft.googlecommon.service.oauth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.googlecommon.common.helpers.ServiceHelper;
import com.liskovsoft.googlecommon.common.helpers.YouTubeHelper;

public class YouTubeAccount implements Account {
    /**
     * The profile of the signed out user, and of an account without a name
     */
    public static final String ANONYMOUS_PROFILE_NAME = "anonymous";
    private int mId;
    private String mName;
    private String mEmail;
    private String mImageUrl;
    private boolean mIsSelected;
    private String mRefreshToken;
    private boolean mHasChannel;
    private String mPageIdToken;
    private String mChannelName;
    private String mProfileName;
    private String mSharedProfileName;
    /**
     * Of its sign-in to the YouTube VR app (see SignInService#vrSignInObserve), null for none. This account's only: a brand account of
     * the same TV sign-in has its own.
     */
    @Nullable
    private String mVrRefreshToken;
    /**
     * Of its sign-in to Google Drive (see GoogleSignInService#signInObserve(Account)), null for none. This account's only: another
     * account on the device, of another member of the household, never uploads to its Drive.
     */
    @Nullable
    private String mDriveRefreshToken;

    public static YouTubeAccount from(AccountInt accountInt) {
        YouTubeAccount account = new YouTubeAccount();
        
        account.mName = accountInt.getName();
        account.mEmail = accountInt.getEmail();
        account.mImageUrl = YouTubeHelper.findOptimalResThumbnailUrl(accountInt.getThumbnails());
        account.mIsSelected = accountInt.isSelected();
        account.mHasChannel = accountInt.hasChannel();
        account.mPageIdToken = accountInt.getPageIdToken();
        account.mChannelName = accountInt.getChannelName();

        return account;
    }

    public static YouTubeAccount from(String spec) {
        if (spec == null) {
            return null;
        }

        String[] split = Helpers.splitData(spec);

        YouTubeAccount account = new YouTubeAccount();

        account.mId = Helpers.parseInt(split, 0);
        account.mName = Helpers.parseStr(split, 1);
        account.mImageUrl = Helpers.parseStr(split, 2);
        account.mIsSelected = Helpers.parseBoolean(split, 3);
        account.mRefreshToken = Helpers.parseStr(split, 4);
        account.mEmail = Helpers.parseStr(split, 5);
        account.mHasChannel = Helpers.parseBoolean(split, 6, true);
        account.mPageIdToken = Helpers.parseStr(split, 7);
        account.mChannelName = Helpers.parseStr(split, 8);
        account.mProfileName = Helpers.parseStr(split, 9);
        account.mSharedProfileName = Helpers.parseStr(split, 10);
        account.mVrRefreshToken = Helpers.parseStr(split, 11);
        account.mDriveRefreshToken = Helpers.parseStr(split, 12);

        account.mImageUrl = YouTubeHelper.avatarBlockFix(account.mImageUrl);

        if (account.mRefreshToken == null) { // the account is broken
            return null;
        }

        return account;
    }

    public static YouTubeAccount fromToken(String token) {
        YouTubeAccount account = new YouTubeAccount();

        account.mRefreshToken = token;
        account.mIsSelected = true;

        return account;
    }

    @NonNull
    @Override
    public String toString() {
        return Helpers.mergeData(mId, mName, mImageUrl, mIsSelected, mRefreshToken, mEmail, mHasChannel, mPageIdToken, mChannelName,
                mProfileName, mSharedProfileName, mVrRefreshToken, mDriveRefreshToken);
    }

    @Override
    public int getId() {
        return mId;
    }

    @Override
    public String getName() {
        return mName;
    }

    @Override
    public String getEmail() {
        return mEmail;
    }

    @Override
    public String getAvatarImageUrl() {
        return mImageUrl;
    }

    @Override
    public boolean isSelected() {
        return mIsSelected;
    }

    @Override
    public boolean isEmpty() {
        return getName() == null && getEmail() == null;
    }

    /**
     * Named after the account until it has one of its own (see YouTubeAccountManager)
     */
    @Override
    public String getProfileName() {
        return mProfileName != null ? mProfileName : getNameProfileName();
    }

    @Override
    public String getSharedProfileName() {
        return mSharedProfileName;
    }

    /**
     * The profile named after the account: every account had it before each had one of its own
     */
    public String getNameProfileName() {
        return mName != null ? mName.replace(" ", "_") : ANONYMOUS_PROFILE_NAME;
    }

    public boolean hasProfileName() {
        return mProfileName != null;
    }

    public void setProfileName(String profileName, @Nullable String sharedProfileName) {
        mProfileName = profileName;
        mSharedProfileName = sharedProfileName;
    }

    /**
     * The same sign-in and page, or the same name, email and handle, e.g. signed in again. The texts have direction marks when they were
     * read in a right-to-left language of the app: compared without them, else an account signed in again in another language was stored
     * a second time.
     */
    @Override
    public boolean equals(Object obj) {
        if (obj instanceof YouTubeAccount) {
            YouTubeAccount account = (YouTubeAccount) obj;
            String token = account.getRefreshToken();
            String pageId = account.getPageIdToken();
            String name = account.getName();
            String email = account.getEmail();
            String channel = account.getChannelName();
            boolean tokenEquals = Helpers.equals(token, getRefreshToken());
            boolean pageIdEquals = Helpers.equals(pageId, getPageIdToken());
            boolean nameEquals = equalsText(name, getName());
            boolean emailEquals = email == null || getEmail() == null || equalsText(email, getEmail());
            boolean channelEquals = channel == null || getChannelName() == null || equalsText(channel, getChannelName());
            return (tokenEquals && pageIdEquals) || (nameEquals && emailEquals && channelEquals);
        }

        return super.equals(obj);
    }

    private static boolean equalsText(@Nullable String first, @Nullable String second) {
        return Helpers.equals(ServiceHelper.removeDirectionMarks(first), ServiceHelper.removeDirectionMarks(second));
    }

    public String getChannelName() {
        return mChannelName;
    }

    public String getRefreshToken() {
        return mRefreshToken;
    }

    public void setRefreshToken(String token) {
        mRefreshToken = token;
    }

    public void setSelected(boolean selected) {
        mIsSelected = selected;
    }

    @Nullable
    public String getVrRefreshToken() {
        return mVrRefreshToken;
    }

    /**
     * @param token null: its VR sign-in is forgotten
     */
    public void setVrRefreshToken(@Nullable String token) {
        mVrRefreshToken = token;
    }

    @Override
    public boolean isVrSignedIn() {
        return mVrRefreshToken != null;
    }

    @Nullable
    public String getDriveRefreshToken() {
        return mDriveRefreshToken;
    }

    /**
     * @param token null: its Drive sign-in is forgotten
     */
    public void setDriveRefreshToken(@Nullable String token) {
        mDriveRefreshToken = token;
    }

    @Override
    public boolean isDriveSignedIn() {
        return mDriveRefreshToken != null;
    }

    /**
     * Every YouTube account has a channel<br/>
     * This method could be served as a simple testing<br/>
     * whether the account is belongs to YouTube
     */
    public boolean hasChannel() {
        return mHasChannel;
    }

    /**
     * This token token used along with the access token to support restricted videos
     */
    public String getPageIdToken() {
        return mPageIdToken;
    }

    public void merge(Account account) {
        if (!equals(account)) {
            return;
        }

        YouTubeAccount originAccount = (YouTubeAccount) account;

        if (mRefreshToken == null) {
            mRefreshToken = originAccount.getRefreshToken();
        }
        if (mPageIdToken == null) {
            mPageIdToken = originAccount.getPageIdToken();
        }
        if (mEmail == null) {
            mEmail = originAccount.getEmail();
        }
        if (mProfileName == null) {
            mProfileName = originAccount.mProfileName;
            mSharedProfileName = originAccount.mSharedProfileName;
        }
        // The accounts read again from YouTube on every start have none (see YouTubeAccountManager#syncStorage): it would be lost
        if (mVrRefreshToken == null) {
            mVrRefreshToken = originAccount.mVrRefreshToken;
        }
        if (mDriveRefreshToken == null) {
            mDriveRefreshToken = originAccount.mDriveRefreshToken;
        }
    }
}
