package com.liskovsoft.mediaserviceinterfaces.oauth;

public interface Account {
    int getId();
    String getName();
    String getEmail();
    String getAvatarImageUrl();
    boolean isSelected();
    boolean isEmpty();

    /**
     * The settings of the account are kept under it: unique among the accounts, kept as long as the account is.
     * The first account with a name has the name, each other with the same name the name and a number.
     */
    String getProfileName();

    /**
     * The profile the account shared with the others of its name before each had one of its own: its settings start as a
     * copy of it. Null when it never shared one.
     */
    String getSharedProfileName();

    /**
     * The account has a YouTube channel. Without one YouTube refuses to create a playlist through the TV sign-in.
     */
    boolean hasChannel();

    /**
     * The account is signed in to the YouTube VR app as well (see SignInService#vrSignInObserve)
     */
    default boolean isVrSignedIn() {
        return false;
    }

    /**
     * The account is signed in to Google Drive as well (see GoogleSignInService#signInObserve(Account)): its backups and screenshots go
     * to its own Drive
     */
    default boolean isDriveSignedIn() {
        return false;
    }
}
